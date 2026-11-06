package app.opengbd

import app.opengbd.data.AlarmSchedule
import app.opengbd.watch.AlarmDays
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AlarmDaysTest {
    private val weekdays = setOf(1, 2, 3, 4, 5)
    private val seven = Alarm(7, 0, AlarmMode.On)

    // 2026-11-02 is a Monday, so 11-06 is a Friday and 11-08 a Sunday.
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 11, day, hour, minute)

    @Test
    fun alertFollowsWhicheverAlarmRingsNext() {
        val alarms = listOf(Alarm(7, 0, AlarmMode.On), Alarm(19, 0, AlarmMode.On), Alarm(12, 0, AlarmMode.Off))
        assertEquals(0, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 6, 59)))
        assertEquals("still ringing", 0, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 7, 0)))
        assertEquals(1, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 7, 1)))
        assertEquals(0, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 19, 1)))
    }

    @Test
    fun alertIgnoresAlarmsThatAreOffOrNotDue() {
        val alarms = listOf(Alarm(7, 0, AlarmMode.Off), Alarm(19, 0, AlarmMode.Off))
        assertNull(AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 12)))
        // Alarm 0 skips the weekend, so on Friday evening alarm 1's Sunday ring comes first.
        val schedules = mapOf(
            0 to AlarmSchedule(weekdays, wanted = AlarmMode.On, applied = AlarmMode.Off),
            1 to AlarmSchedule(setOf(7), wanted = AlarmMode.On, applied = AlarmMode.Off),
        )
        assertEquals(1, AlarmDays.alarmToPrepareFor(alarms, schedules, at(6, 20)))
        assertEquals(0, AlarmDays.alarmToPrepareFor(alarms, schedules, at(8, 20)))
    }

    @Test
    fun snoozeKeepsItsAlertUnlessAnotherAlarmIsDue() {
        val alarms = listOf(Alarm(7, 0, AlarmMode.Snooze), Alarm(19, 0, AlarmMode.On))
        assertEquals("may be snoozing", 0, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 7, 39)))
        assertEquals("snooze over", 1, AlarmDays.alarmToPrepareFor(alarms, emptyMap(), at(2, 7, 40)))
        val close = listOf(Alarm(7, 0, AlarmMode.Snooze), Alarm(7, 20, AlarmMode.On))
        assertEquals("the next ring matters more", 1, AlarmDays.alarmToPrepareFor(close, emptyMap(), at(2, 7, 5)))
    }

    @Test
    fun alertCheckFollowsEachRing() {
        val alarms = listOf(Alarm(7, 0, AlarmMode.Snooze), Alarm(19, 0, AlarmMode.On))
        assertEquals(at(2, 7, 1), AlarmDays.nextAlertCheck(alarms, emptyMap(), at(2, 6, 0)))
        assertEquals(at(2, 7, 40), AlarmDays.nextAlertCheck(alarms, emptyMap(), at(2, 7, 1)))
        assertEquals(at(2, 19, 1), AlarmDays.nextAlertCheck(alarms, emptyMap(), at(2, 7, 40)))
        assertNull(AlarmDays.nextAlertCheck(listOf(Alarm(7, 0, AlarmMode.Off)), emptyMap(), at(2, 6, 0)))
    }

    @Test
    fun onFromTheLastRingBeforeAChosenDay() {
        assertTrue(AlarmDays.isDue(seven, weekdays, at(2, 6, 59)))
        assertFalse("Sunday morning still points at Sunday's ring", AlarmDays.isDue(seven, weekdays, at(8, 7, 39)))
        assertTrue("after Sunday's ring, the next one is Monday", AlarmDays.isDue(seven, weekdays, at(8, 7, 40)))
    }

    @Test
    fun staysOnThroughTheSnoozeWindowThenTurnsOff() {
        assertTrue(AlarmDays.isDue(seven, weekdays, at(6, 7, 39)))
        assertFalse(AlarmDays.isDue(seven, weekdays, at(6, 7, 40)))
        assertFalse(AlarmDays.isDue(seven, weekdays, at(7, 12)))
    }

    @Test
    fun lateAlarmKeepsItsWindowPastMidnight() {
        val late = Alarm(23, 50, AlarmMode.Snooze)
        val mondayOnly = setOf(1)
        assertTrue("00:10 Tuesday is still Monday's snooze", AlarmDays.isDue(late, mondayOnly, at(3, 0, 10)))
        assertFalse(AlarmDays.isDue(late, mondayOnly, at(3, 0, 30)))
    }

    @Test
    fun nextCheckIsTheEndOfTheCurrentWindow() {
        assertEquals(at(2, 7, 40), AlarmDays.nextCheck(seven, at(2, 6)))
        assertEquals(at(3, 7, 40), AlarmDays.nextCheck(seven, at(2, 7, 40)))
    }

    @Test
    fun nextRingSkipsUnchosenDays() {
        assertEquals(at(2, 7), AlarmDays.nextRing(seven, weekdays, at(2, 6)))
        assertEquals(at(3, 7), AlarmDays.nextRing(seven, weekdays, at(2, 7)))
        assertEquals("Friday after the ring goes to Monday", at(9, 7), AlarmDays.nextRing(seven, weekdays, at(6, 8)))
        assertEquals("a full week away is still found", at(9, 7), AlarmDays.nextRing(seven, setOf(1), at(2, 7)))
        assertNull(AlarmDays.nextRing(seven, emptySet(), at(2, 7)))
    }

    @Test
    fun planTurnsAnAlarmOffForASkippedDayAndRemembersTheChoice() {
        val schedules = mapOf(0 to AlarmSchedule(weekdays, AlarmMode.Snooze, applied = AlarmMode.Snooze))
        val snoozing = listOf(seven.copy(mode = AlarmMode.Snooze))
        val plan = AlarmDays.plan(snoozing, schedules, at(7, 12))
        assertEquals(AlarmMode.Off, plan.alarms[0].mode)
        assertEquals(AlarmMode.Snooze, plan.schedules[0]!!.wanted)
        assertEquals(AlarmMode.Off, plan.schedules[0]!!.pending)
    }

    @Test
    fun planRestoresTheChosenModeOnADueDay() {
        val schedules = mapOf(0 to AlarmSchedule(weekdays, AlarmMode.Snooze, applied = AlarmMode.Off))
        val plan = AlarmDays.plan(listOf(seven.copy(mode = AlarmMode.Off)), schedules, at(8, 8))
        assertEquals(AlarmMode.Snooze, plan.alarms[0].mode)
    }

    @Test
    fun planChangesNothingOnceSettled() {
        val schedules = mapOf(0 to AlarmSchedule(weekdays, AlarmMode.On, applied = AlarmMode.On))
        val plan = AlarmDays.plan(listOf(seven), schedules, at(2, 6))
        assertEquals(listOf(seven), plan.alarms)
        assertEquals(schedules, plan.schedules)
    }

    @Test
    fun turningAnAlarmOffOnTheWatchIsKept() {
        val schedules = mapOf(0 to AlarmSchedule(weekdays, AlarmMode.On, applied = AlarmMode.On))
        val plan = AlarmDays.plan(listOf(seven.copy(mode = AlarmMode.Off)), schedules, at(2, 6))
        assertEquals(AlarmMode.Off, plan.schedules[0]!!.wanted)
        assertEquals(AlarmMode.Off, plan.alarms[0].mode)
    }

    @Test
    fun aChangeOnTheWatchBecomesTheChoiceButDaysStillApply() {
        val schedules = mapOf(0 to AlarmSchedule(weekdays, AlarmMode.Off, applied = AlarmMode.Off))
        val due = AlarmDays.plan(listOf(seven.copy(mode = AlarmMode.Snooze)), schedules, at(2, 6))
        assertEquals(AlarmMode.Snooze, due.schedules[0]!!.wanted)
        assertEquals(AlarmMode.Snooze, due.alarms[0].mode)

        val skipped = AlarmDays.plan(listOf(seven), schedules, at(7, 12))
        assertEquals(AlarmMode.On, skipped.schedules[0]!!.wanted)
        assertEquals(AlarmMode.Off, skipped.alarms[0].mode)
    }

    @Test
    fun anUnconfirmedWriteIsNotMistakenForAChangeOnTheWatch() {
        // The app wrote Snooze and died before confirming it, and the write may or may not have landed.
        val schedule = AlarmSchedule(weekdays, AlarmMode.Snooze, applied = AlarmMode.Off, pending = AlarmMode.Snooze)
        val landed = AlarmDays.plan(listOf(seven.copy(mode = AlarmMode.Snooze)), mapOf(0 to schedule), at(2, 6))
        assertEquals(AlarmSchedule(weekdays, AlarmMode.Snooze, applied = AlarmMode.Snooze), landed.schedules[0])
        val lost = AlarmDays.plan(listOf(seven.copy(mode = AlarmMode.Off)), mapOf(0 to schedule), at(2, 6))
        assertEquals("retries instead of giving up on the alarm", AlarmMode.Snooze, lost.alarms[0].mode)
        assertEquals(AlarmMode.Snooze, lost.schedules[0]!!.wanted)
    }

    @Test
    fun alarmsWithoutASchedulePassThrough() {
        val other = Alarm(9, 30, AlarmMode.On)
        val schedules = mapOf(1 to AlarmSchedule(weekdays, AlarmMode.On, applied = AlarmMode.On))
        val plan = AlarmDays.plan(listOf(other, seven), schedules, at(7, 12))
        assertEquals(other, plan.alarms[0])
        assertEquals(AlarmMode.Off, plan.alarms[1].mode)
    }
}
