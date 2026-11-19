package app.opengbd.watch

import app.opengbd.data.WatchCategory
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Byte-level encoding for the parts of the GBD-200 protocol that the upstream GShockAPI does
 * not cover or gets wrong for this module. Everything here is pure, so it is unit-tested.
 *
 * Sources: GShockAPI (AppNotificationIO, SettingsIO) and Gadgetbridge's CasioGBD200DeviceSupport
 * / gbx100 SetConfigurationOperation, cross-checked against each other.
 */
object Gbd200Protocol {

    const val SETTINGS_BASIC: Byte = 0x13

    // ---------------------------------------------------------------- notifications

    /**
     * Notification packet, written to characteristic 26eb0030 (no response):
     *
     * ```
     * [0..3]  message id, little endian (reusing an id with the delete flag removes it)
     * [4]     0x00 = add, 0x02 = delete
     * [5]     0x01 = alert (vibrate / beep), 0x00 = silent
     * [6]     category (icon on the watch)
     * [7..21] timestamp "yyyyMMdd'T'HHmmss" ASCII
     * then four fields, each u16 LE length + UTF-8 bytes: sender, title, subtitle, message
     * ```
     * The whole packet is then XOR-ed with 0xFF.
     */
    fun encodeNotification(
        id: Int,
        alert: Boolean,
        category: WatchCategory,
        time: LocalDateTime,
        sender: String,
        title: String,
        subtitle: String,
        message: String,
        delete: Boolean = false,
        /** Debug only: overrides header byte 5 to probe for values beyond 0/1. */
        alertByte: Int? = null,
    ): ByteArray {
        val header = ByteArray(22)
        header[0] = id.toByte()
        header[1] = (id shr 8).toByte()
        header[2] = (id shr 16).toByte()
        header[3] = (id shr 24).toByte()
        header[4] = if (delete) 0x02 else 0x00
        header[5] = alertByte?.toByte() ?: if (alert) 0x01 else 0x00
        header[6] = category.code.toByte()
        TIMESTAMP.format(time).encodeToByteArray().copyInto(header, 7)

        val senderBytes = truncateUtf8(sender, MAX_SENDER)
        val titleBytes = truncateUtf8(title, MAX_TITLE)
        val subtitleBytes = truncateUtf8(subtitle, MAX_SUBTITLE)
        // Keep the whole write inside one ATT packet at the MTU the API requests (256).
        val messageBudget = MAX_PACKET - header.size - 4 * 2 -
            senderBytes.size - titleBytes.size - subtitleBytes.size
        val messageBytes = truncateUtf8(message, messageBudget.coerceIn(0, MAX_MESSAGE))

        val out = header + field(senderBytes) + field(titleBytes) + field(subtitleBytes) + field(messageBytes)
        return xor(out)
    }

    /** The text fields of a notification packet. */
    data class Fields(val sender: String, val title: String, val subtitle: String, val message: String)

    /**
     * What to put in each field. The popup shows the sender, then the title, each on a 16-character
     * line; a longer one shows only its first word. The full message shows when it's opened on the watch.
     *
     * With [namePreview], the title (usually a person's name) goes on top and as much of the text as
     * fits goes below, instead of the app name and the title. The app name moves to the subtitle.
     */
    fun notificationFields(appName: String, title: String, subtitle: String, text: String, namePreview: Boolean): Fields =
        if (namePreview && title.isNotBlank() && text.isNotBlank()) {
            Fields(fitLine(title), fitLine(text), subtitle.ifBlank { appName }, text)
        } else {
            Fields(appName, title, subtitle, text)
        }

    /** POPUP_LINE characters or fewer, cut between words where possible. */
    fun fitLine(text: String, width: Int = POPUP_LINE): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        val first = words.first()
        if (first.codePointCount(0, first.length) > width) return first.substring(0, first.offsetByCodePoints(0, width))
        val line = StringBuilder(first)
        for (word in words.drop(1)) {
            if (line.codePointCount(0, line.length) + 1 + word.codePointCount(0, word.length) > width) break
            line.append(' ').append(word)
        }
        return line.toString()
    }

    fun xor(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0xFF).toByte() }

    private fun field(bytes: ByteArray): ByteArray =
        byteArrayOf(bytes.size.toByte(), (bytes.size shr 8).toByte()) + bytes

    /** Truncates to at most [maxBytes] of UTF-8 without splitting a character. */
    fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val full = text.replace('\n', ' ').trim().encodeToByteArray()
        if (full.size <= maxBytes) return full
        var end = maxBytes
        // Step back over continuation bytes (10xxxxxx) so we cut on a character boundary.
        while (end > 0 && (full[end].toInt() and 0xC0) == 0x80) end--
        return full.copyOf(end)
    }

    private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private const val MAX_PACKET = 250
    /** Characters per line on the notification popup, measured on a GBD-200. */
    const val POPUP_LINE = 16
    private const val MAX_SENDER = 32
    private const val MAX_TITLE = 32
    private const val MAX_SUBTITLE = 20
    private const val MAX_MESSAGE = 193

    // ---------------------------------------------------------------- alert style (0x42)

    const val ALERT_CONFIG: Byte = 0x42

    /**
     * The watch's notification alert configuration, found by diffing reads and confirmed by
     * testing on a GBD-200:
     *
     * ```
     * [1]    mode: bits 0-1 BEEP, bits 2-3 VIBRATION (01 = USER, 00 = ALL OFF)
     * [2..3] beep mask, u16 LE, one bit per category (0x1FFF = all 13)
     * [4..5] vibration mask, same layout
     * ```
     * Category bits don't match category numbers (category 4 is bit 1), so instead of mapping
     * them the app sets every bit the same way just before each notification. Both modes are
     * forced to USER, so the masks apply.
     */
    fun encodeAlertConfig(beep: Boolean, vibrate: Boolean): ByteArray {
        val beepMask = if (beep) ALL_CATEGORIES else 0
        val vibMask = if (vibrate) ALL_CATEGORIES else 0
        return byteArrayOf(
            ALERT_CONFIG, 0x05,
            beepMask.toByte(), (beepMask shr 8).toByte(),
            vibMask.toByte(), (vibMask shr 8).toByte(),
        )
    }

    private const val ALL_CATEGORIES = 0x1FFF

    // ---------------------------------------------------------------- current time (0x09)

    const val CURRENT_TIME: Byte = 0x09

    /**
     * `09 [year LE16] [month] [day] [hour] [minute] [second] [day of week, Sunday = 0] [fraction] [reason]`
     *
     * The fraction is in 1/256 s. The watch takes the packet as the time at the moment it arrives, fraction
     * included, so it can be sent at any point in a second (tested by eye on a GBD-200). Reason 1 is a
     * manual sync.
     *
     * GShockAPI's version sends Sunday as 7 and first runs DST and world-city steps that the GBD-200
     * refuses (it answers `FF 81 1E` and the time is never written).
     */
    fun encodeCurrentTime(time: LocalDateTime): ByteArray = byteArrayOf(
        CURRENT_TIME,
        time.year.toByte(), (time.year shr 8).toByte(),
        time.monthValue.toByte(),
        time.dayOfMonth.toByte(),
        time.hour.toByte(),
        time.minute.toByte(),
        time.second.toByte(),
        (time.dayOfWeek.value % 7).toByte(),
        (time.nano.toLong() * 256 / 1_000_000_000).toByte(),
        0x01,
    )

    /** Roughly how long an acknowledgement takes to get back once the watch sends it, on a fast link. */
    private const val ACK_RETURN_MS = 20L

    /**
     * How far after the moment it should be, in ms, the watch ticked, given when it acknowledged a time
     * packet. It acknowledges just after its next tick (measured on a GBD-200), and that tick should fall
     * where the phone's time plus [offsetMs] reaches a whole second.
     */
    fun tickError(ackAtMs: Long, offsetMs: Long): Long {
        val phase = Math.floorMod(ackAtMs + offsetMs - ACK_RETURN_MS, 1_000L)
        return if (phase >= 500) phase - 1_000 else phase
    }

    // ---------------------------------------------------------------- alarms (0x15, 0x16)

    const val ALARM_1: Byte = 0x15
    const val ALARMS_2_TO_4: Byte = 0x16
    const val ALARM_COUNT = 4

    @Serializable
    enum class AlarmMode(val label: String) { Off("Off"), On("On"), Snooze("On + snooze") }

    data class Alarm(val hour: Int, val minute: Int, val mode: AlarmMode)

    /**
     * Each alarm is 4 bytes: `[flags][unknown][hour][minute]`. Flags are 0x00 off, 0x40 on,
     * 0x50 on with snooze (bit 6 = on, bit 4 = snooze), as on the watch's own alarm screen.
     * 0x15 holds alarm 1; 0x16 holds four more slots, of which the GBD-200 uses the first three.
     */
    fun decodeAlarms(raw15: ByteArray, raw16: ByteArray): List<Alarm>? {
        if (raw15.size < 5 || raw15[0] != ALARM_1 || raw16.size < 13 || raw16[0] != ALARMS_2_TO_4) return null
        return (0 until ALARM_COUNT).map { i ->
            val (raw, offset) = alarmSlot(raw15, raw16, i)
            val flags = raw[offset].toInt()
            Alarm(
                hour = raw[offset + 2].toInt() and 0xFF,
                minute = raw[offset + 3].toInt() and 0xFF,
                mode = when {
                    flags and FLAG_ON == 0 -> AlarmMode.Off
                    flags and FLAG_SNOOZE != 0 -> AlarmMode.Snooze
                    else -> AlarmMode.On
                },
            )
        }
    }

    /** Returns updated copies of both packets, keeping every byte the alarms don't own. */
    fun encodeAlarms(alarms: List<Alarm>, raw15: ByteArray, raw16: ByteArray): Pair<ByteArray, ByteArray> {
        require(alarms.size == ALARM_COUNT)
        val out15 = raw15.copyOf()
        val out16 = raw16.copyOf()
        alarms.forEachIndexed { i, a ->
            require(a.hour in 0..23 && a.minute in 0..59)
            val (raw, offset) = alarmSlot(out15, out16, i)
            var flags = raw[offset].toInt() and (FLAG_ON or FLAG_SNOOZE).inv()
            if (a.mode != AlarmMode.Off) flags = flags or FLAG_ON
            if (a.mode == AlarmMode.Snooze) flags = flags or FLAG_SNOOZE
            raw[offset] = flags.toByte()
            raw[offset + 2] = a.hour.toByte()
            raw[offset + 3] = a.minute.toByte()
        }
        return out15 to out16
    }

    private fun alarmSlot(raw15: ByteArray, raw16: ByteArray, index: Int): Pair<ByteArray, Int> =
        if (index == 0) raw15 to 1 else raw16 to 1 + (index - 1) * 4

    private const val FLAG_ON = 0x40
    private const val FLAG_SNOOZE = 0x10

    // ---------------------------------------------------------------- basic settings (0x13)

    /**
     * The settings the app exposes, decoded from the raw 0x13 packet. Writes go back through
     * [applyTo] on the bytes the watch last sent, so bytes we don't understand are kept as-is.
     *
     * ```
     * byte 1  bit0 24h, bit1 operating sound OFF, bit2 auto light OFF, bit4 power saving OFF
     * byte 2  bit0 long backlight
     * byte 10 key vibration (1 on / 0 off)   <- GBD-200 specific
     * ```
     */
    data class BasicSettings(
        val is24h: Boolean,
        val operatingSound: Boolean,
        val autoLight: Boolean,
        val longLight: Boolean,
        val keyVibration: Boolean,
        val powerSaving: Boolean,
    ) {
        fun applyTo(raw: ByteArray): ByteArray {
            require(raw.size > 10 && raw[0] == SETTINGS_BASIC) { "Not a GBD-200 0x13 settings packet" }
            val out = raw.copyOf()
            var b1 = out[1].toInt()
            b1 = b1.setBit(0, is24h)
            b1 = b1.setBit(1, !operatingSound)
            b1 = b1.setBit(2, !autoLight)
            b1 = b1.setBit(4, !powerSaving)
            out[1] = b1.toByte()
            out[2] = out[2].toInt().setBit(0, longLight).toByte()
            out[10] = if (keyVibration) 1 else 0
            return out
        }

        companion object {
            fun decode(raw: ByteArray): BasicSettings? {
                if (raw.size <= 10 || raw[0] != SETTINGS_BASIC) return null
                val b1 = raw[1].toInt()
                return BasicSettings(
                    is24h = b1.bit(0),
                    operatingSound = !b1.bit(1),
                    autoLight = !b1.bit(2),
                    longLight = raw[2].toInt().bit(0),
                    keyVibration = raw[10].toInt() != 0,
                    powerSaving = !b1.bit(4),
                )
            }
        }
    }

    private fun Int.bit(n: Int) = (this shr n) and 1 == 1
    private fun Int.setBit(n: Int, on: Boolean) = if (on) this or (1 shl n) else this and (1 shl n).inv()

    // ---------------------------------------------------------------- helpers

    fun toHex(bytes: ByteArray): String = bytes.joinToString(" ") { "%02X".format(it) }

    /** Parses "13 05 00", "130500" or "0x13 0x05" into bytes. Returns null on bad input. */
    fun parseHex(text: String): ByteArray? {
        val clean = text.replace("0x", "", ignoreCase = true).filter { !it.isWhitespace() && it != ',' }
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return runCatching { ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
            .getOrNull()
    }
}
