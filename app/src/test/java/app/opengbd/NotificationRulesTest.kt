package app.opengbd

import app.opengbd.data.AlertMode
import app.opengbd.data.AppRule
import app.opengbd.data.MuteState
import app.opengbd.data.NotificationSettings
import app.opengbd.data.QuietHours
import app.opengbd.data.WatchCategory
import app.opengbd.notifications.IncomingNotification
import app.opengbd.notifications.NotificationRules
import app.opengbd.notifications.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class NotificationRulesTest {

    private val msg = IncomingNotification(
        packageName = "com.whatsapp", appName = "WhatsApp", title = "Bob", text = "Lunch?", subText = "",
        androidCategory = null, isOngoing = false, isGroupSummary = false, isLocalOnly = false,
    )
    private val friday = LocalDateTime.of(2026, 10, 30, 12, 0)
    private val saturday = LocalDateTime.of(2026, 10, 31, 12, 0)

    private fun decide(
        rule: AppRule = AppRule(msg.packageName),
        settings: NotificationSettings = NotificationSettings(),
        n: IncomingNotification = msg,
        now: LocalDateTime = friday,
        screenOn: Boolean = false,
        duplicate: Boolean = false,
    ) = NotificationRules.decide(n, settings, rule, now, screenOn, duplicate)

    @Test
    fun defaultSendsWithVibration() {
        val d = decide()
        assertEquals(Reason.Sent, d.reason)
        assertTrue(d.alert)
        assertEquals(WatchCategory.Message, d.category)
    }

    @Test
    fun perAppSilentOverridesDefault() {
        val d = decide(rule = AppRule(msg.packageName, alert = AlertMode.Silent))
        assertEquals(Reason.SentSilently, d.reason)
        assertFalse(d.alert)
    }

    @Test
    fun perAppVibrateOverridesSilentDefault() {
        val d = decide(
            rule = AppRule(msg.packageName, alert = AlertMode.Vibrate),
            settings = NotificationSettings(defaultAlert = AlertMode.Silent),
        )
        assertTrue(d.alert)
    }

    @Test
    fun perAppBeepResolvesToBeep() {
        val d = decide(rule = AppRule(msg.packageName, alert = AlertMode.Beep))
        assertEquals(Reason.Sent, d.reason)
        assertEquals(AlertMode.Beep, d.mode)
    }

    @Test
    fun defaultModeIsUsedWhenRuleSaysDefault() {
        val d = decide(settings = NotificationSettings(defaultAlert = AlertMode.BeepAndVibrate))
        assertEquals(AlertMode.BeepAndVibrate, d.mode)
    }

    @Test
    fun quietHoursSilenceBeepApps() {
        val night = LocalDateTime.of(2026, 10, 30, 23, 30)
        val d = decide(
            rule = AppRule(msg.packageName, alert = AlertMode.Beep),
            settings = NotificationSettings(quietHours = QuietHours(enabled = true)),
            now = night,
        )
        assertEquals(AlertMode.Silent, d.mode)
    }

    @Test
    fun weekdayAndWeekendMutes() {
        val weekdays = AppRule(msg.packageName, muteState = MuteState.Weekdays)
        assertEquals(Reason.AppMuted, decide(rule = weekdays, now = friday).reason)
        assertTrue(decide(rule = weekdays, now = saturday).send)

        val weekends = AppRule(msg.packageName, muteState = MuteState.Weekends)
        assertTrue(decide(rule = weekends, now = friday).send)
        assertEquals(Reason.AppMuted, decide(rule = weekends, now = saturday).reason)
    }

    @Test
    fun blockedKeywordIsCaseInsensitive() {
        val rule = AppRule(msg.packageName, blockedKeywords = listOf("lunch"))
        assertEquals(Reason.KeywordBlocked, decide(rule = rule).reason)
    }

    @Test
    fun quietHoursSilenceOrDrop() {
        val night = LocalDateTime.of(2026, 10, 30, 23, 30)
        val silent = NotificationSettings(quietHours = QuietHours(enabled = true))
        val d = decide(settings = silent, now = night)
        assertEquals(Reason.SentSilently, d.reason)

        val drop = NotificationSettings(quietHours = QuietHours(enabled = true, drop = true))
        assertEquals(Reason.QuietHours, decide(settings = drop, now = night).reason)
        assertEquals(Reason.Sent, decide(settings = drop, now = friday).reason)
    }

    @Test
    fun windowWrapsMidnight() {
        assertTrue(NotificationRules.inWindow(23 * 60, 22 * 60, 7 * 60))
        assertTrue(NotificationRules.inWindow(6 * 60, 22 * 60, 7 * 60))
        assertFalse(NotificationRules.inWindow(7 * 60, 22 * 60, 7 * 60))
        assertTrue(NotificationRules.inWindow(9 * 60, 9 * 60, 17 * 60))
        assertFalse(NotificationRules.inWindow(9 * 60, 9 * 60, 9 * 60))
    }

    @Test
    fun filtersOngoingSummariesAndEmpty() {
        assertEquals(Reason.Ongoing, decide(n = msg.copy(isOngoing = true)).reason)
        assertTrue(decide(n = msg.copy(isOngoing = true), settings = NotificationSettings(skipOngoing = false)).send)
        assertEquals(Reason.GroupSummary, decide(n = msg.copy(isGroupSummary = true)).reason)
        assertEquals(Reason.Empty, decide(n = msg.copy(title = "", text = " ")).reason)
    }

    @Test
    fun screenOnAndDuplicates() {
        assertTrue(decide(screenOn = true).send)
        assertEquals(Reason.ScreenOn, decide(screenOn = true, settings = NotificationSettings(skipWhenScreenOn = true)).reason)
        assertEquals(Reason.Duplicate, decide(duplicate = true).reason)
    }

    @Test
    fun categoryOverride() {
        val d = decide(rule = AppRule(msg.packageName, category = WatchCategory.Business))
        assertEquals(WatchCategory.Business, d.category)
    }
}
