package app.opengbd.watch

import android.bluetooth.BluetoothDevice
import android.content.Context
import app.opengbd.data.AlertMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.avmedia.gshockapi.EventAction
import org.avmedia.gshockapi.GShockAPI
import org.avmedia.gshockapi.ProgressEvents
import org.avmedia.gshockapi.WatchInfo
import org.avmedia.gshockapi.ble.Connection
import org.avmedia.gshockapi.ble.GetSetMode
import org.avmedia.gshockapi.ble.RawTraffic
import org.avmedia.gshockapi.casio.CasioConstants
import timber.log.Timber
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId


enum class Phase { NoWatch, Waiting, Connected, Error }

data class WatchState(
    val phase: Phase = Phase.NoWatch,
    val name: String = "",
    /**
     * Byte 1 of the 0x28 watch-condition reply. GShockAPI maps it to a percentage with limits made
     * for other models, which reads 0% on a GBD-200, so the raw value is kept until its scale is known.
     */
    val batteryRaw: Int? = null,
    /** Byte 2 of 0x28, whole °C. Matches the watch's hidden test menu. */
    val temperature: Int? = null,
    val supportsNotifications: Boolean = false,
    val settings: Gbd200Protocol.BasicSettings? = null,
    val rawSettings: ByteArray? = null,
    val lastTimeSync: Long? = null,
    val alarms: List<Gbd200Protocol.Alarm>? = null,
    val rawAlarms: Pair<ByteArray, ByteArray>? = null,
    val error: String? = null,
)

/**
 * Owns the GShockAPI instance. The API is built around global singletons, so there is exactly
 * one of these per process, and every call into it goes through [apiLock].
 */
class WatchController(private val context: Context, private val scope: CoroutineScope) {

    val api = GShockAPI(context.applicationContext)
    private val apiLock = Mutex()

    private val _state = MutableStateFlow(WatchState())
    val state: StateFlow<WatchState> = _state.asStateFlow()

    private val disconnects = MutableStateFlow(0L)

    private val _findPhone = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)

    /** true when the watch's phone finder is pressed, false when the watch says to stop. */
    val findPhone: SharedFlow<Boolean> = _findPhone.asSharedFlow()

    private val _ready = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Fires once per connection, after the watch's settings and alarms have been read. */
    val ready: SharedFlow<Unit> = _ready.asSharedFlow()

    init {
        ProgressEvents.runEventActions(
            "OpenGBD.WatchController",
            arrayOf(
                EventAction("Disconnect") {
                    Timber.i("Watch disconnected")
                    (ProgressEvents.getPayload("Disconnect") as? BluetoothDevice)?.let { api.teardownConnection(it) }
                    disconnects.update { it + 1 }
                },
            ),
        )
    }

    val isConnected: Boolean get() = _state.value.phase == Phase.Connected

    init {
        // While connected, the watch reports phone-finder presses as 0x0A on the all-features
        // characteristic: 0A 02 = start, anything else = stop.
        scope.launch {
            RawTraffic.frames.collect { f ->
                if (f.direction == RawTraffic.Direction.RX &&
                    f.characteristic == CasioConstants.CASIO_ALL_FEATURES_CHARACTERISTIC_UUID &&
                    f.bytes.firstOrNull() == FIND_PHONE
                ) {
                    Timber.i("Find phone packet: ${f.hex}")
                    _findPhone.tryEmit(f.bytes.getOrNull(1) == 0x02.toByte())
                }
            }
        }
    }

    /**
     * Waits for the watch, sets it up, and waits for it to go away, forever. The GBD-200 starts
     * the connection itself (button press or its scheduled sync), so this mostly sits in
     * [GShockAPI.waitForConnection] with Android auto-connect armed.
     */
    /** [timeSyncOffset] returns the offset to sync with on connect, or null to skip the sync. */
    suspend fun runConnectionLoop(address: String, timeSyncOffset: () -> Long?) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            _state.update { it.copy(phase = Phase.Waiting, error = null) }
            val before = disconnects.value
            try {
                api.waitForConnection(address)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A timeout here is normal while the watch is out of range or asleep.
                Timber.d("waitForConnection: ${e.message}")
                failures++
                delay(if (failures < 3) 2_000 else 10_000)
                continue
            }
            if (!api.isConnected()) {
                delay(2_000)
                continue
            }
            failures = 0
            onConnected(timeSyncOffset())
            disconnects.first { it > before }
            _state.update { it.copy(phase = Phase.Waiting, batteryRaw = null) }
        }
    }

    private suspend fun onConnected(timeSyncOffset: Long?) {
        // The watch's own menu may have changed it while we were apart, so always rewrite it.
        lastAlertConfig = null
        apiLock.withLock { applyAlertConfig(restingAlert) }
        // While disconnected, pressing phone finder makes the watch connect, and that press is
        // reported as the reason for the connection instead of as a 0x0A packet.
        if (runCatching { api.isFindPhoneButtonPressed() }.getOrDefault(false)) {
            Timber.i("Watch connected via phone finder")
            _findPhone.tryEmit(true)
        }
        _state.update {
            it.copy(
                phase = Phase.Connected,
                name = WatchInfo.name.removePrefix("CASIO ").ifBlank { "GBD-200" },
                supportsNotifications = api.supportsAppNotifications(),
                error = null,
            )
        }
        if (timeSyncOffset != null) syncTime(timeSyncOffset)
        refreshBattery()
        refreshSettings()
        refreshAlarms()
        _ready.tryEmit(Unit)
    }

    /**
     * Sets the watch to the phone's time plus [offsetMs], and checks the result. The watch can't be asked
     * for its time, but it acknowledges a time packet just after its next tick, so the acknowledgement
     * shows where its seconds now fall. Each send corrects the error measured from the one before.
     *
     * A GBD-200's link can idle at about 0.4 s per exchange, which would swamp all of this, so it's sped
     * up just for the sync.
     */
    suspend fun syncTime(offsetMs: Long) {
        if (!isConnected) return
        val ok = apiLock.withLock {
            runCatching {
                val fast = CompletableDeferred<Unit>()
                Connection.setFastLink(true) { fast.complete(Unit) }
                try {
                    // If this times out, the delay measured next decides how far to trust the result.
                    withTimeoutOrNull(SYNC_LINK_TIMEOUT_MS) { fast.await() }
                        ?: Timber.w("Time sync: the link didn't speed up")
                    delay(SYNC_LINK_SETTLE_MS)
                    sendTime(offsetMs)
                } finally {
                    Connection.setFastLink(false)
                }
            }.onFailure { Timber.e(it, "Time sync failed") }.getOrDefault(false)
        }
        if (ok) _state.update { it.copy(lastTimeSync = System.currentTimeMillis()) }
    }

    /** Call with [apiLock] held. Returns whether the watch acknowledged a time. */
    private suspend fun sendTime(offsetMs: Long): Boolean {
        val typical = typicalWriteDelay()
        if (typical == null) {
            Timber.w("Time sync skipped: the watch isn't acknowledging writes")
            return false
        }
        // The packet lands somewhere between being sent and being acknowledged, so start from half.
        var lead = typical / 2
        var sent = false
        for (attempt in 1..SYNC_ATTEMPTS) {
            val at = System.currentTimeMillis() + offsetMs + lead
            val time = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault())
            val ackAt = timedWrite(Gbd200Protocol.encodeCurrentTime(time)) ?: continue
            sent = true
            val error = Gbd200Protocol.tickError(ackAt, offsetMs)
            Timber.i("Time sent: attempt $attempt, lead ${lead}ms, tick error ${error}ms, typical ${typical}ms")
            // If the link stayed slow, acknowledgements say little about the tick. One send has to do.
            if (typical > SYNC_MAX_TRUSTED_DELAY_MS) break
            // The first acknowledgement is often late, and so is an occasional later one.
            if (attempt == 1 || kotlin.math.abs(error) > SYNC_MAX_PLAUSIBLE_ERROR_MS) continue
            if (kotlin.math.abs(error) <= SYNC_GOOD_ENOUGH_MS) break
            lead += error
        }
        return sent
    }

    /** Median acknowledgement time, from rewriting the alert config the watch already has. Call with [apiLock] held. */
    private suspend fun typicalWriteDelay(): Long? {
        val config = lastAlertConfig
            ?: Gbd200Protocol.encodeAlertConfig(beep = restingAlert.beep, vibrate = restingAlert.vibrate)
        val samples = List(SYNC_PROBES) {
            delay(SYNC_PROBE_GAP_MS)
            val start = System.currentTimeMillis()
            timedWrite(config)?.minus(start)
        }.filterNotNull().sorted()
        return samples.getOrNull(samples.size / 2)
    }

    /** Writes [bytes] and returns the phone's time when the watch acknowledged it, or null if it didn't. */
    private suspend fun timedWrite(bytes: ByteArray): Long? {
        val acked = CompletableDeferred<Long>()
        Connection.writeAcked(bytes) { acked.complete(System.currentTimeMillis()) }
        return withTimeoutOrNull(SYNC_ACK_TIMEOUT_MS) { acked.await() }
    }

    suspend fun refreshBattery() {
        val reply = request(byteArrayOf(WATCH_CONDITION))
        _state.update {
            it.copy(
                batteryRaw = reply?.getOrNull(1)?.toInt()?.and(0xFF),
                temperature = reply?.getOrNull(2)?.toInt(),
            )
        }
    }

    /** Reads the raw 0x13 packet. We do this ourselves because the API's decoder drops GBD-200 fields. */
    suspend fun refreshSettings() {
        val raw = request(byteArrayOf(Gbd200Protocol.SETTINGS_BASIC)) ?: return
        _state.update { it.copy(rawSettings = raw, settings = Gbd200Protocol.BasicSettings.decode(raw)) }
    }

    /** Returns false if the watch didn't answer, in which case the alarms in [state] are unchanged. */
    suspend fun refreshAlarms(): Boolean {
        val raw15 = request(byteArrayOf(Gbd200Protocol.ALARM_1)) ?: return false
        val raw16 = request(byteArrayOf(Gbd200Protocol.ALARMS_2_TO_4)) ?: return false
        _state.update { it.copy(rawAlarms = raw15 to raw16, alarms = Gbd200Protocol.decodeAlarms(raw15, raw16)) }
        return true
    }

    /**
     * Returns true once the watch has been read back, so [state] then shows what it really holds.
     * Writes succeed quietly even if the connection is going away, so a true doesn't by itself mean
     * the watch took the change; compare the alarms in [state].
     */
    suspend fun writeAlarms(alarms: List<Gbd200Protocol.Alarm>): Boolean {
        if (!isConnected) return false
        val (raw15, raw16) = _state.value.rawAlarms ?: return false
        val (new15, new16) = Gbd200Protocol.encodeAlarms(alarms, raw15, raw16)
        val written = apiLock.withLock {
            runCatching {
                if (!new15.contentEquals(raw15)) Connection.writeInOrder(GetSetMode.SET, new15)
                if (!new16.contentEquals(raw16)) Connection.writeInOrder(GetSetMode.SET, new16)
            }.onFailure { Timber.e(it, "Alarm write failed") }.isSuccess
        }
        if (!written) return false
        // Optimistic update, then confirm against what the watch reports.
        _state.update { it.copy(rawAlarms = new15 to new16, alarms = alarms) }
        delay(300)
        return refreshAlarms()
    }

    suspend fun writeSettings(settings: Gbd200Protocol.BasicSettings) {
        val raw = _state.value.rawSettings ?: return
        val updated = settings.applyTo(raw)
        if (updated.contentEquals(raw)) return
        apiLock.withLock { Connection.write(GetSetMode.SET, updated) }
        // Optimistic update, then confirm against what the watch reports.
        _state.update { it.copy(rawSettings = updated, settings = settings) }
        delay(300)
        refreshSettings()
    }

    /** Sends a GET request and returns the first reply that starts with the same command byte. */
    suspend fun request(cmd: ByteArray, timeoutMs: Long = 4_000): ByteArray? {
        if (!isConnected) return null
        return apiLock.withLock {
            val reply = scope.async {
                withTimeoutOrNull(timeoutMs) {
                    RawTraffic.frames.first {
                        it.direction == RawTraffic.Direction.RX &&
                            it.characteristic == CasioConstants.CASIO_ALL_FEATURES_CHARACTERISTIC_UUID &&
                            it.bytes.firstOrNull() == cmd[0]
                    }.bytes
                }
            }
            delay(20) // let the collector subscribe before the reply can arrive
            Connection.write(GetSetMode.GET, cmd)
            reply.await().also { if (it == null) Timber.w("No reply to ${Gbd200Protocol.toHex(cmd)}") }
        }
    }

    /** The 0x42 alert config we last wrote this connection, so it's only rewritten when it changes. */
    @Volatile
    private var lastAlertConfig: ByteArray? = null

    /**
     * The watch's alarms use the same beep/vibration masks as notifications (confirmed on a
     * GBD-200), so between notifications the masks are kept on the alert of the alarm due next.
     */
    @Volatile
    private var restingAlert: AlertMode = AlertMode.Vibrate
    private var restoreJob: Job? = null

    fun setRestingAlert(mode: AlertMode) {
        restingAlert = mode
        if (isConnected) scope.launch { apiLock.withLock { applyAlertConfig(mode) } }
    }

    /** Writes the 0x42 masks for [mode] unless the watch already has them. Call with [apiLock] held. */
    private suspend fun applyAlertConfig(mode: AlertMode): Boolean {
        val config = Gbd200Protocol.encodeAlertConfig(beep = mode.beep, vibrate = mode.vibrate)
        if (config.contentEquals(lastAlertConfig)) return false
        Connection.writeInOrder(GetSetMode.SET, config)
        lastAlertConfig = config
        return true
    }

    /**
     * Sends a notification. If [mode] is given and alerts, the watch's beep/vibration masks are
     * set to match first, so each notification can beep, vibrate, or both, then put back to the
     * alarm setting shortly after.
     */
    fun sendNotification(packet: ByteArray, mode: AlertMode? = null): Boolean {
        if (!isConnected || !_state.value.supportsNotifications) return false
        scope.launch {
            apiLock.withLock {
                restoreJob?.cancel()
                if (mode != null && mode.alerts && applyAlertConfig(mode)) delay(ALERT_CONFIG_SETTLE_MS)
                Connection.writeInOrder(GetSetMode.NOTIFY, packet)
            }
            restoreJob = scope.launch {
                delay(ALERT_RESTORE_DELAY_MS)
                apiLock.withLock { if (isConnected) applyAlertConfig(restingAlert) }
            }
        }
        return true
    }

    /** For the debug console. */
    fun writeRaw(mode: GetSetMode, bytes: ByteArray) {
        if (bytes.firstOrNull() == Gbd200Protocol.ALERT_CONFIG) lastAlertConfig = null
        if (isConnected) scope.launch { apiLock.withLock { Connection.writeInOrder(mode, bytes) } }
    }

    fun setNoWatch() {
        _state.value = WatchState(phase = Phase.NoWatch)
    }

    fun disconnect() {
        runCatching { api.disconnect() }
    }

    private companion object {
        /** Tested on a GBD-200 with a ~0.6 s gap; 150 ms leaves the watch time to apply it. */
        const val ALERT_CONFIG_SETTLE_MS = 150L
        /** How long a notification's alert style stays before alarms get theirs back. */
        const val ALERT_RESTORE_DELAY_MS = 2_000L
        const val SYNC_LINK_TIMEOUT_MS = 6_000L
        const val SYNC_LINK_SETTLE_MS = 200L
        const val SYNC_PROBES = 5
        const val SYNC_PROBE_GAP_MS = 80L
        const val SYNC_ATTEMPTS = 5
        const val SYNC_GOOD_ENOUGH_MS = 15L
        /** Beyond this, a measurement is a late acknowledgement rather than the watch being that far off. */
        const val SYNC_MAX_PLAUSIBLE_ERROR_MS = 200L
        const val SYNC_MAX_TRUSTED_DELAY_MS = 400L
        const val SYNC_ACK_TIMEOUT_MS = 2_000L
        const val WATCH_CONDITION: Byte = 0x28
        const val FIND_PHONE: Byte = 0x0A
    }
}
