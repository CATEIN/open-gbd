package app.opengbd.data

import app.opengbd.watch.Gbd200Protocol.AlarmMode
import kotlinx.serialization.Serializable

/** When an app's notifications are blocked. Mirrors the Pebble app's per-app mute options. */
@Serializable
enum class MuteState(val label: String) {
    Never("Never muted"),
    Always("Always muted"),
    Weekdays("Muted on weekdays"),
    Weekends("Muted on weekends"),
}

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

@Serializable
data class AppRule(
    val packageName: String,
    val muteState: MuteState = MuteState.Never,
    val alert: AlertMode = AlertMode.Default,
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
    val findPhoneAction: FindPhoneAction = FindPhoneAction.Ring,
    /** How the watch's alarms alert. Never Default or Silent. */
    val alarmAlert: AlertMode = AlertMode.Vibrate,
    /** By alarm slot, 0-3. Alarms that ring every day have no entry. */
    val alarmSchedules: Map<Int, AlarmSchedule> = emptyMap(),
)
