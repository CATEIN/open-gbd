package app.opengbd

import app.opengbd.data.AlertMode
import app.opengbd.data.AlertWindow
import app.opengbd.data.AppState
import app.opengbd.data.AppStateJson
import app.opengbd.data.AppRule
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
        inCooldown: Boolean = false,
    ) = NotificationRules.decide(n, settings, rule, now, screenOn, duplicate, inCooldown)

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
    fun mutedOnChosenDays() {
        val fridays = AppRule(msg.packageName, mutedDays = setOf(5))
        assertEquals(Reason.AppMuted, decide(rule = fridays, now = friday).reason)
        assertTrue(decide(rule = fridays, now = saturday).send)
    }

    @Test
    fun alertChangesByTime() {
        val rule = AppRule(
            msg.packageName,
            alert = AlertMode.Vibrate,
            alertWindows = listOf(AlertWindow(days = setOf(1, 2, 3, 4, 5), startMinute = 9 * 60, endMinute = 17 * 60, alert = AlertMode.BeepAndVibrate)),
        )
        assertEquals("in the window", AlertMode.BeepAndVibrate, decide(rule = rule, now = friday).mode)
        assertEquals("start included", AlertMode.BeepAndVibrate, decide(rule = rule, now = friday.withHour(9)).mode)
        assertEquals("end excluded", AlertMode.Vibrate, decide(rule = rule, now = friday.withHour(17)).mode)
        assertEquals("another day", AlertMode.Vibrate, decide(rule = rule, now = saturday).mode)
    }

    @Test
    fun firstMatchingWindowWinsAndDefaultStillApplies() {
        val rule = AppRule(
            msg.packageName,
            alertWindows = listOf(
                AlertWindow(days = setOf(5), startMinute = 0, endMinute = 0, alert = AlertMode.Beep),
                AlertWindow(days = setOf(5), startMinute = 0, endMinute = 0, alert = AlertMode.Silent),
                AlertWindow(days = setOf(6), startMinute = 0, endMinute = 0, alert = AlertMode.Default),
            ),
        )
        assertEquals(AlertMode.Beep, decide(rule = rule, now = friday).mode)
        assertEquals(AlertMode.Vibrate, decide(rule = rule, now = saturday).mode)
    }

    @Test
    fun overnightWindowBelongsToTheDayItStarts() {
        val window = AlertWindow(days = setOf(5), startMinute = 22 * 60, endMinute = 2 * 60)
        assertTrue("Friday night", NotificationRules.inAlertWindow(window, LocalDateTime.of(2026, 10, 30, 23, 0)))
        assertTrue("early Saturday", NotificationRules.inAlertWindow(window, LocalDateTime.of(2026, 10, 31, 1, 0)))
        assertFalse("early Friday", NotificationRules.inAlertWindow(window, LocalDateTime.of(2026, 10, 30, 1, 0)))
        assertFalse("Saturday night", NotificationRules.inAlertWindow(window, LocalDateTime.of(2026, 10, 31, 23, 0)))
    }

    @Test
    fun quietHoursOverrideAlertWindows() {
        val night = LocalDateTime.of(2026, 10, 30, 23, 30)
        val rule = AppRule(msg.packageName, alertWindows = listOf(AlertWindow(days = setOf(5), startMinute = 0, endMinute = 0, alert = AlertMode.Beep)))
        val d = decide(rule = rule, settings = NotificationSettings(quietHours = QuietHours(enabled = true)), now = night)
        assertEquals(AlertMode.Silent, d.mode)
    }

    @Test
    fun cooldownSendsSilently() {
        val d = decide(inCooldown = true)
        assertEquals(Reason.Cooldown, d.reason)
        assertEquals(AlertMode.Silent, d.mode)
        assertFalse(d.alert)
        assertTrue(d.send)
        assertEquals("the icon is kept", WatchCategory.Message, d.category)
    }

    @Test
    fun cooldownOnlyAppliesToNotificationsThatWouldAlert() {
        val silent = decide(rule = AppRule(msg.packageName, alert = AlertMode.Silent), inCooldown = true)
        assertEquals(Reason.SentSilently, silent.reason)
        val muted = decide(rule = AppRule(msg.packageName, mutedDays = setOf(5)), inCooldown = true)
        assertEquals(Reason.AppMuted, muted.reason)
    }

    @Test
    fun cooldownTiming() {
        assertFalse("never alerted", NotificationRules.inCooldown(null, 100_000, 60))
        assertFalse("no cooldown set", NotificationRules.inCooldown(100_000, 100_000, 0))
        assertTrue(NotificationRules.inCooldown(100_000, 100_000, 60))
        assertTrue(NotificationRules.inCooldown(100_000, 159_999, 60))
        assertFalse("time's up", NotificationRules.inCooldown(100_000, 160_000, 60))
        assertFalse("the clock went back", NotificationRules.inCooldown(100_000, 99_000, 60))
    }

    @Test
    fun oldMuteSettingsCarryOver() {
        val state = AppStateJson.decode(
            """{"apps":{
                "a":{"packageName":"a","muteState":"Always"},
                "b":{"packageName":"b","muteState":"Weekdays"},
                "c":{"packageName":"c","muteState":"Weekends"},
                "d":{"packageName":"d","muteState":"Never"},
                "e":{"packageName":"e","muteState":"Always","mutedDays":[3]}
            }}""",
        )
        assertEquals((1..7).toSet(), state.apps.getValue("a").mutedDays)
        assertEquals((1..5).toSet(), state.apps.getValue("b").mutedDays)
        assertEquals(setOf(6, 7), state.apps.getValue("c").mutedDays)
        assertEquals(emptySet<Int>(), state.apps.getValue("d").mutedDays)
        assertEquals("already migrated", setOf(3), state.apps.getValue("e").mutedDays)
        assertEquals(state, AppStateJson.decode(AppStateJson.encode(state)))
        assertEquals(AppState(), AppStateJson.decode("{}"))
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
