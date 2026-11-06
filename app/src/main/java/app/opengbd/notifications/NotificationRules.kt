package app.opengbd.notifications

import app.opengbd.data.AlertMode
import app.opengbd.data.AlertWindow
import app.opengbd.data.AppRule
import app.opengbd.data.NotificationSettings
import app.opengbd.data.WatchCategory
import java.time.LocalDateTime

/** What the listener extracted from a posted notification. */
data class IncomingNotification(
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val subText: String,
    val androidCategory: String?,
    val isOngoing: Boolean,
    val isGroupSummary: Boolean,
    val isLocalOnly: Boolean,
)

/** Why a notification was or wasn't sent. Shown in the activity log. */
enum class Reason(val label: String) {
    Sent("Sent"),
    SentSilently("Sent silently"),
    Cooldown("Sent silently (cooldown)"),
    ForwardingOff("Forwarding is off"),
    Ongoing("Ongoing / persistent"),
    GroupSummary("Group summary"),
    LocalOnly("Local-only"),
    Empty("No title or text"),
    AppMuted("App muted"),
    KeywordBlocked("Blocked keyword"),
    QuietHours("Quiet hours"),
    ScreenOn("Phone screen on"),
    Duplicate("Duplicate"),
}

data class Decision(
    val reason: Reason,
    /** Resolved alert style, never [AlertMode.Default]. */
    val mode: AlertMode = AlertMode.Silent,
    val category: WatchCategory = WatchCategory.Other,
) {
    val alert: Boolean get() = mode.alerts

    val send: Boolean get() = reason == Reason.Sent || reason == Reason.SentSilently || reason == Reason.Cooldown
}

object NotificationRules {

    fun decide(
        n: IncomingNotification,
        settings: NotificationSettings,
        rule: AppRule,
        now: LocalDateTime,
        screenOn: Boolean,
        isDuplicate: Boolean,
        inCooldown: Boolean = false,
    ): Decision {
        if (!settings.forwardingEnabled) return Decision(Reason.ForwardingOff)
        if (n.isGroupSummary) return Decision(Reason.GroupSummary)
        if (n.isLocalOnly) return Decision(Reason.LocalOnly)
        if (settings.skipOngoing && n.isOngoing) return Decision(Reason.Ongoing)
        if (n.title.isBlank() && n.text.isBlank()) return Decision(Reason.Empty)
        if (now.dayOfWeek.value in rule.mutedDays) return Decision(Reason.AppMuted)
        if (containsBlockedKeyword(n, rule.blockedKeywords)) return Decision(Reason.KeywordBlocked)

        val quiet = settings.quietHours.enabled &&
            inWindow(now.hour * 60 + now.minute, settings.quietHours.startMinute, settings.quietHours.endMinute)
        if (quiet && settings.quietHours.drop) return Decision(Reason.QuietHours)
        if (settings.skipWhenScreenOn && screenOn) return Decision(Reason.ScreenOn)
        if (isDuplicate) return Decision(Reason.Duplicate)

        val chosen = alertFor(rule, settings.defaultAlert, now)
        val mode = if (quiet || chosen == AlertMode.Default) AlertMode.Silent else chosen
        val category = rule.category ?: categorize(n)
        if (mode.alerts && inCooldown) return Decision(Reason.Cooldown, AlertMode.Silent, category)
        return Decision(if (mode.alerts) Reason.Sent else Reason.SentSilently, mode, category)
    }

    /** Whether an app that last alerted at [lastAlertMs] is still cooling down at [nowMs]. */
    fun inCooldown(lastAlertMs: Long?, nowMs: Long, cooldownSeconds: Int): Boolean =
        lastAlertMs != null && nowMs - lastAlertMs in 0 until cooldownSeconds * 1000L

    /** How [rule] alerts at [now], before quiet hours. */
    fun alertFor(rule: AppRule, defaultAlert: AlertMode, now: LocalDateTime): AlertMode {
        val chosen = rule.alertWindows.firstOrNull { inAlertWindow(it, now) }?.alert ?: rule.alert
        return if (chosen == AlertMode.Default) defaultAlert else chosen
    }

    fun inAlertWindow(window: AlertWindow, now: LocalDateTime): Boolean {
        val minute = now.hour * 60 + now.minute
        val today = now.dayOfWeek.value in window.days
        val yesterday = now.dayOfWeek.minus(1).value in window.days
        return when {
            window.startMinute == window.endMinute -> today
            window.startMinute < window.endMinute -> today && minute in window.startMinute until window.endMinute
            else -> (today && minute >= window.startMinute) || (yesterday && minute < window.endMinute)
        }
    }

    /** True if [minute] falls in [start, end), wrapping past midnight when start > end. */
    fun inWindow(minute: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> minute in start until end
        else -> minute >= start || minute < end
    }

    private fun containsBlockedKeyword(n: IncomingNotification, keywords: List<String>): Boolean =
        keywords.any { kw ->
            kw.isNotBlank() && (n.title.contains(kw, ignoreCase = true) || n.text.contains(kw, ignoreCase = true))
        }

    private val knownPackages = mapOf(
        "com.google.android.gm" to WatchCategory.Email,
        "com.microsoft.office.outlook" to WatchCategory.Email,
        "com.google.android.calendar" to WatchCategory.Calendar,
        "com.google.android.apps.messaging" to WatchCategory.Message,
        "com.samsung.android.messaging" to WatchCategory.Message,
        "com.whatsapp" to WatchCategory.Message,
        "org.thoughtcrime.securesms" to WatchCategory.Message,
        "org.telegram.messenger" to WatchCategory.Message,
        "com.discord" to WatchCategory.Message,
        "com.facebook.orca" to WatchCategory.Message,
        "com.google.android.dialer" to WatchCategory.IncomingCall,
        "com.samsung.android.dialer" to WatchCategory.IncomingCall,
    )

    fun categorize(n: IncomingNotification): WatchCategory {
        knownPackages[n.packageName]?.let { return it }
        return when (n.androidCategory) {
            android.app.Notification.CATEGORY_CALL -> WatchCategory.IncomingCall
            android.app.Notification.CATEGORY_MISSED_CALL -> WatchCategory.MissedCall
            android.app.Notification.CATEGORY_EMAIL -> WatchCategory.Email
            android.app.Notification.CATEGORY_MESSAGE, android.app.Notification.CATEGORY_SOCIAL -> WatchCategory.Message
            android.app.Notification.CATEGORY_EVENT, android.app.Notification.CATEGORY_REMINDER,
            android.app.Notification.CATEGORY_ALARM -> WatchCategory.Calendar
            android.app.Notification.CATEGORY_WORKOUT -> WatchCategory.Health
            android.app.Notification.CATEGORY_NAVIGATION -> WatchCategory.Location
            android.app.Notification.CATEGORY_TRANSPORT -> WatchCategory.Entertainment
            else -> WatchCategory.Other
        }
    }
}
