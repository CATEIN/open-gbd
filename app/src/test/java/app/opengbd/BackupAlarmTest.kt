package app.opengbd

import app.opengbd.data.AlarmSchedule
import app.opengbd.watch.BackupAlarm
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class BackupAlarmTest {
    // Thursday 12 November 2026.
    private val evening = LocalDateTime.of(2026, 11, 12, 22, 0)
    private val alarms = listOf(
        Alarm(5, 55, AlarmMode.On),
        Alarm(20, 40, AlarmMode.Off),
        Alarm(7, 0, AlarmMode.Snooze),
        Alarm(0, 0, AlarmMode.Off),
    )

    private fun at(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2026, 11, day, hour, minute)

    @Test
    fun noneSet() = assertNull(BackupAlarm.next(alarms, emptyMap(), emptyMap(), evening))

    @Test
    fun ringsAfterTheWatch() =
        assertEquals(at(13, 5, 55) to at(13, 6, 0), BackupAlarm.next(alarms, mapOf(0 to 5), emptyMap(), evening))

    @Test
    fun earliestBackupWins() =
        assertEquals(
            at(13, 7, 0) to at(13, 7, 2),
            BackupAlarm.next(alarms, mapOf(0 to 15, 2 to 2), emptyMap(), at(13, 6, 30)),
        )

    @Test
    fun stillDueJustAfterTheWatchRang() =
        assertEquals(at(13, 5, 55) to at(13, 6, 5), BackupAlarm.next(alarms, mapOf(0 to 10), emptyMap(), at(13, 6, 0)))

    @Test
    fun offAlarmsHaveNoBackup() = assertNull(BackupAlarm.next(alarms, mapOf(1 to 5), emptyMap(), evening))

    @Test
    fun followsAlarmDays() {
        // Friday 13 isn't chosen, so the next ring is Monday 16.
        val schedules = mapOf(0 to AlarmSchedule(setOf(1, 2), wanted = AlarmMode.On, applied = AlarmMode.Off))
        val offToday = alarms.toMutableList().also { it[0] = it[0].copy(mode = AlarmMode.Off) }
        assertEquals(at(16, 5, 55) to at(16, 6, 0), BackupAlarm.next(offToday, mapOf(0 to 5), schedules, evening))
    }
}
