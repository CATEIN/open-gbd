package app.opengbd.data

import app.opengbd.watch.Gbd200Protocol.AlarmMode
import kotlinx.serialization.Serializable

/** How the watch announces a notification. Silent ones still land in the watch's notification list. */
@Serializable
enum class AlertMode(val label: String, val beep: Boolean, val vibrate: Boolean) {
    /** Use the global default. Only meaningful on a per-app rule. */
    Default("Use default", false, false),
    Vibrate("Vibrate", false, true),
    Beep("Beep", true, false),
    BeepAndVibrate("Beep + vibrate", true, true),
    Silent("Silent (show only)", false, false),
    ;

    val alerts: Boolean get() = beep || vibrate
}

/**
 * The category byte the GBD-200 uses to pick the icon on the watch. The numbering comes from the
 * Casio protocol (Gadgetbridge documents the same values).
 */
@Serializable
enum class WatchCategory(val code: Int, val label: String) {
    Other(0, "Other"),
    IncomingCall(1, "Incoming call"),
    MissedCall(2, "Missed call"),
    Voicemail(3, "Voicemail"),
    Message(4, "Message / social"),
    Calendar(5, "Calendar / alarm"),
    Email(6, "Email"),
    News(7, "News"),
    Health(8, "Health & fitness"),
    Business(9, "Business"),
    Location(10, "Location"),
    Entertainment(11, "Entertainment"),
}

/**
 * A time when an app alerts differently. [days] are the days the window starts on, so 22:00 to 02:00 on
 * Friday includes early Saturday. The same start and end means all day.
 */
@Serializable
data class AlertWindow(
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 17 * 60,
    val alert: AlertMode = AlertMode.BeepAndVibrate,
)

@Serializable
data class AppRule(
    val packageName: String,
    /** ISO days the app is muted, Monday = 1. All seven means always. */
    val mutedDays: Set<Int> = emptySet(),
    val alert: AlertMode = AlertMode.Default,
    /** Times that use a different alert from [alert]. The first that matches wins. */
    val alertWindows: List<AlertWindow> = emptyList(),
    /** After an alert, later notifications are sent silently for this long. 0 means no cooldown. */
    val cooldownSeconds: Int = 0,
    /** Null means pick the category from the notification itself. */
    val category: WatchCategory? = null,
    /** Notifications whose title or text contain any of these (case-insensitive) are dropped. */
    val blockedKeywords: List<String> = emptyList(),
    val lastNotified: Long = 0,
)

@Serializable
data class QuietHours(
    val enabled: Boolean = false,
    /** Minutes after midnight. Wraps past midnight when start > end. */
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
    /** True drops notifications entirely during quiet hours; false delivers them silently. */
    val drop: Boolean = false,
)

@Serializable
data class NotificationSettings(
    val forwardingEnabled: Boolean = true,
    val defaultAlert: AlertMode = AlertMode.Vibrate,
    /** New apps start muted, so only apps you opt in reach the watch. */
    val muteNewApps: Boolean = false,
    val skipWhenScreenOn: Boolean = false,
    val skipOngoing: Boolean = true,
    /** Drop a notification if the same app posted identical text within this many seconds. */
    val dedupeSeconds: Int = 10,
    /** Remove a notification from the watch when it is dismissed on the phone. */
    val clearOnDismiss: Boolean = true,
    val quietHours: QuietHours = QuietHours(),
    /** Popup shows the title and the start of the text, instead of the app name and the title. */
    val namePreview: Boolean = true,
)

/** What pressing the watch's phone finder does. */
@Serializable
enum class FindPhoneAction(val label: String) {
    Ring("Ring the phone"),
    NextTrack("Next track"),
    PlayPause("Play / pause"),
    Nothing("Nothing"),
}

@Serializable
data class SavedWatch(val address: String, val name: String)

/** An alarm that only rings on some days. See [app.opengbd.watch.AlarmDays]. */
@Serializable
data class AlarmSchedule(
    /** ISO day numbers, Monday = 1. Never empty, and never all seven. */
    val days: Set<Int>,
    /** The mode the user chose. The watch holds this on days the alarm rings, and Off otherwise. */
    val wanted: AlarmMode,
    /** The mode last seen on the watch, to notice when it's changed on the watch itself. */
    val applied: AlarmMode,
    /** The mode being written, until it's confirmed. */
    val pending: AlarmMode? = null,
)

@Serializable
data class AppState(
    val notifications: NotificationSettings = NotificationSettings(),
    val apps: Map<String, AppRule> = emptyMap(),
    val watch: SavedWatch? = null,
    val syncTimeOnConnect: Boolean = true,
    /** Added to the phone's time when syncing, on top of the measured Bluetooth delay. Like SmartSync's "Fine Adjustment". */
    val timeOffsetMs: Int = 0,
    /** Sync the time once a day at [dailySyncMinute]. See [app.opengbd.watch.DailySync]. */
    val dailySyncEnabled: Boolean = false,
    /** Minutes after midnight, 0-1439. Kept while the daily sync is off. */
    val dailySyncMinute: Int = 180,
    val findPhoneAction: FindPhoneAction = FindPhoneAction.Ring,
    /** How an alarm alerts if it has no entry in [alarmAlerts], and what the watch rests on with none set. */
    val alarmAlert: AlertMode = AlertMode.Vibrate,
    /** By alarm slot, 0-3. Never Default or Silent. See [app.opengbd.watch.AlarmDays.alarmToPrepareFor]. */
    val alarmAlerts: Map<Int, AlertMode> = emptyMap(),
    /** By alarm slot, 0-3. Alarms that ring every day have no entry. */
    val alarmSchedules: Map<Int, AlarmSchedule> = emptyMap(),
    /** By alarm slot, 0-3: minutes after the watch alarm to ring the phone. See [app.opengbd.watch.BackupAlarm]. */
    val backupAlarms: Map<Int, Int> = emptyMap(),
    /** Listen for the Pebble ring's click webhook and show the weather. See [app.opengbd.weather.RingWeather]. */
    val ringWeather: Boolean = false,
    /** How the ring's weather notification alerts. Never Default. */
    val ringWeatherAlert: AlertMode = AlertMode.Vibrate,
    /** The latest weather from Breezy Weather's data sharing. */
    val weather: WeatherReport? = null,
) {
    fun alertForAlarm(index: Int): AlertMode = alarmAlerts[index] ?: alarmAlert
}

/** Current weather, in the units shown on the watch. */
@Serializable
data class WeatherReport(
    val tempC: Int,
    val condition: String,
    val highC: Int? = null,
    val lowC: Int? = null,
    val humidity: Int? = null,
    val windKmh: Int? = null,
    val location: String = "",
    /** When the weather source observed it. */
    val observedMs: Long,
    /** When it reached this app. */
    val receivedMs: Long,
)
