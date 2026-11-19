package app.opengbd.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.opengbd.OpenGbdApp
import app.opengbd.data.AlertMode
import app.opengbd.data.AppRule
import app.opengbd.data.FindPhoneAction
import app.opengbd.data.NotificationSettings
import app.opengbd.data.SavedWatch
import app.opengbd.data.WatchCategory
import app.opengbd.notifications.NotificationRules
import app.opengbd.watch.Gbd200Protocol
import app.opengbd.watch.WatchService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.avmedia.gshockapi.ble.GetSetMode
import org.avmedia.gshockapi.ble.RawTraffic
import java.time.LocalDateTime

data class InstalledApp(val packageName: String, val label: String, val isSystem: Boolean)

data class AppRow(val app: InstalledApp, val rule: AppRule?)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val graph = OpenGbdApp.graph
    private val pm: PackageManager = application.packageManager

    val appState = graph.settings.state
    val watch = graph.watch.state
    val log = graph.log.entries

    private val installed = MutableStateFlow<List<InstalledApp>>(emptyList())

    /** Apps that have notified come first (most recent first), then the rest alphabetically. */
    val apps: StateFlow<List<AppRow>> = combine(installed, appState) { list, state ->
        val known = list.associateBy { it.packageName }
        // Include packages that notified but aren't launchable (e.g. system services).
        val extra = state.apps.keys.filter { it !in known }.map { InstalledApp(it, labelFor(it), true) }
        (list + extra)
            .map { AppRow(it, state.apps[it.packageName]) }
            .sortedWith(compareByDescending<AppRow> { it.rule?.lastNotified ?: 0L }.thenBy { it.app.label.lowercase() })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _traffic = MutableStateFlow<List<RawTraffic.Frame>>(emptyList())
    val traffic: StateFlow<List<RawTraffic.Frame>> = _traffic.asStateFlow()

    private val iconCache = HashMap<String, ImageBitmap?>()

    init {
        viewModelScope.launch { installed.value = withContext(Dispatchers.IO) { loadApps() } }
        viewModelScope.launch {
            RawTraffic.frames.collect { f -> _traffic.value = (listOf(f) + _traffic.value).take(300) }
        }
    }

    private fun loadApps(): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != getApplication<Application>().packageName }
            .map {
                InstalledApp(
                    it.packageName,
                    pm.getApplicationLabel(it).toString(),
                    it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                )
            }
    }

    fun labelFor(pkg: String): String =
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    fun iconFor(pkg: String): ImageBitmap? = iconCache.getOrPut(pkg) {
        runCatching { pm.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }

    // ------------------------------------------------------------ watch

    fun onWatchPaired(address: String, name: String) {
        viewModelScope.launch {
            graph.settings.update { it.copy(watch = SavedWatch(address, name)) }
            WatchService.start(getApplication())
        }
    }

    fun forgetWatch() {
        viewModelScope.launch {
            // Schedules belong to this watch's alarm slots.
            graph.settings.update { it.copy(watch = null, alarmSchedules = emptyMap()) }
            graph.watch.disconnect()
            WatchService.stop(getApplication())
        }
    }

    fun ensureServiceRunning() {
        if (appState.value.watch != null) WatchService.start(getApplication())
    }

    fun syncTime() = viewModelScope.launch { graph.watch.syncTime(appState.value.timeOffsetMs.toLong()) }

    fun setTimeOffset(ms: Int) = viewModelScope.launch {
        graph.settings.update { it.copy(timeOffsetMs = ms.coerceIn(-10_000, 10_000)) }
    }
    fun refreshWatch() = viewModelScope.launch {
        graph.watch.refreshBattery()
        graph.watch.refreshSettings()
    }

    fun setSyncTimeOnConnect(on: Boolean) = viewModelScope.launch {
        graph.settings.update { it.copy(syncTimeOnConnect = on) }
    }

    fun setDailySync(enabled: Boolean, minute: Int = appState.value.dailySyncMinute) = viewModelScope.launch {
        graph.settings.update { it.copy(dailySyncEnabled = enabled, dailySyncMinute = minute.coerceIn(0, 1439)) }
    }

    fun setBackupAlarm(index: Int, minutes: Int) = viewModelScope.launch {
        graph.settings.update {
            it.copy(backupAlarms = if (minutes > 0) it.backupAlarms + (index to minutes) else it.backupAlarms - index)
        }
    }

    fun canShowFullScreenAlarm() = graph.backupAlarm.canShowFullScreen()

    fun setRingWeather(on: Boolean) = viewModelScope.launch {
        graph.settings.update { it.copy(ringWeather = on) }
    }

    fun setRingWeatherAlert(mode: AlertMode) = viewModelScope.launch {
        graph.settings.update { it.copy(ringWeatherAlert = mode) }
    }

    fun showWeather(): Boolean = graph.ringWeather.show()

    fun setFindPhoneAction(action: FindPhoneAction) = viewModelScope.launch {
        graph.settings.update { it.copy(findPhoneAction = action) }
    }

    fun setAlarm(index: Int, alarm: Gbd200Protocol.Alarm, days: Set<Int>) = viewModelScope.launch {
        graph.alarmScheduler.edit(index, alarm, days)
    }

    fun setAlarmAlert(index: Int, mode: AlertMode) = viewModelScope.launch {
        graph.alarmScheduler.setAlert(index, mode)
    }

    fun refreshAlarms() = viewModelScope.launch { graph.watch.refreshAlarms() }

    fun writeWatchSettings(s: Gbd200Protocol.BasicSettings) = viewModelScope.launch { graph.watch.writeSettings(s) }

    // ------------------------------------------------------------ notifications

    fun updateNotifications(transform: (NotificationSettings) -> NotificationSettings) =
        viewModelScope.launch { graph.settings.updateNotifications(transform) }

    fun updateApp(pkg: String, transform: (AppRule) -> AppRule) =
        viewModelScope.launch { graph.settings.updateApp(pkg, transform) }

    /** Returns false if the watch isn't connected. */
    fun sendTest(mode: AlertMode, sender: String = "Open GBD", title: String = "Test notification",
                 text: String = "Test notification", category: WatchCategory = WatchCategory.Message): Boolean {
        val fields = Gbd200Protocol.notificationFields(
            sender, title, "", "$text (${mode.label.lowercase()})", appState.value.notifications.namePreview,
        )
        val packet = Gbd200Protocol.encodeNotification(
            id = (System.currentTimeMillis() and 0x7fffffff).toInt(),
            alert = mode.alerts,
            category = category,
            time = LocalDateTime.now(),
            sender = fields.sender,
            title = fields.title,
            subtitle = fields.subtitle,
            message = fields.message,
        )
        return graph.watch.sendNotification(packet, mode)
    }

    fun sendTestForApp(pkg: String): Boolean {
        val state = appState.value
        val rule = state.apps[pkg]
        val mode = rule?.let { NotificationRules.alertFor(it, state.notifications.defaultAlert, LocalDateTime.now()) }
            ?: state.notifications.defaultAlert
        return sendTest(
            mode = mode,
            sender = labelFor(pkg),
            title = "Test notification",
            text = "Sent from Open GBD",
            category = rule?.category ?: WatchCategory.Other,
        )
    }

    fun clearLog() = graph.log.clear()

    // ------------------------------------------------------------ debug

    fun sendRaw(mode: GetSetMode, hex: String): Boolean {
        val bytes = Gbd200Protocol.parseHex(hex) ?: return false
        graph.watch.writeRaw(mode, bytes)
        return true
    }

    /**
     * Reads every settings packet we know of and logs them under the "OpenGBD-SNAP" tag, so two
     * snapshots taken before and after changing something on the watch can be diffed.
     */
    fun snapshot(label: String = "") = viewModelScope.launch {
        // 0x11 BLE settings, 0x13 basic, 0x15/0x16 alarms, 0x1d DST state, 0x1e DST, 0x1f world cities
        for (cmd in listOf(0x11, 0x13, 0x15, 0x16, 0x1d, 0x1e, 0x1f)) {
            val reply = graph.watch.request(byteArrayOf(cmd.toByte()))
            android.util.Log.i("OpenGBD-SNAP", "$label %02X: ".format(cmd) + (reply?.let(Gbd200Protocol::toHex) ?: "no reply"))
        }
        graph.watch.refreshSettings()
    }

    /** Sends a test notification with a raw value in the alert byte (header byte 5). */
    fun sendAlertProbe(value: Int): Boolean = graph.watch.sendNotification(
        Gbd200Protocol.encodeNotification(
            id = (System.currentTimeMillis() and 0x7fffffff).toInt(),
            alert = true,
            category = WatchCategory.Message,
            time = LocalDateTime.now(),
            sender = "Open GBD",
            title = "Alert byte %02X".format(value),
            subtitle = "",
            message = "Probe value $value",
            alertByte = value,
        ),
    )

    /**
     * Sends a read request for every command byte and logs the replies under "OpenGBD-SCAN", to find
     * settings that no known packet carries. Skips commands that drive the connection or find-phone.
     */
    fun scanAll(label: String) = viewModelScope.launch {
        val skip = setOf(0x0A, 0x39, 0x3A, 0x3B, 0x3D, 0x47, 0x48)
        android.util.Log.i("OpenGBD-SCAN", "=== scan $label start ===")
        for (cmd in 0x00..0x7F) {
            if (cmd in skip) continue
            val reply = graph.watch.request(byteArrayOf(cmd.toByte()), timeoutMs = 800)
            if (reply != null) android.util.Log.i("OpenGBD-SCAN", "$label %02X: ".format(cmd) + Gbd200Protocol.toHex(reply))
        }
        android.util.Log.i("OpenGBD-SCAN", "=== scan $label done ===")
        _scanCount.value++
    }

    private val _scanCount = MutableStateFlow(0)
    val scanCount: StateFlow<Int> = _scanCount.asStateFlow()

    fun clearTraffic() {
        _traffic.value = emptyList()
    }
}
