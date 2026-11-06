package app.opengbd.watch

import app.opengbd.data.AlarmSchedule
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import java.time.LocalDateTime

/**
 * The rules for alarms that only ring on some days. The GBD-200 has no such setting: an alarm that's
 * on rings every day. So the phone turns the alarm on or off on the watch ahead of each ring,
 * depending on whether that ring falls on a chosen day.
 *
 * Deciding from the next ring, rather than from today's date, means the watch doesn't have to be
 * connected at midnight. Any connection between one ring and the next gets it right.
 */
object AlarmDays {
    /** ISO day numbers, Monday = 1. All seven means an ordinary every-day alarm with no schedule. */
    val EVERY_DAY: Set<Int> = (1..7).toSet()

    /**
     * How long after a ring its alarm is left alone. Turning an alarm off cancels a snooze still in
     * progress, and Casio's snooze repeats every 5 minutes up to 7 times.
     */
    private const val SNOOZE_WINDOW_MINUTES = 40L

    /** How long a ring is treated as still going, so the alert isn't changed as it starts. */
    private const val RING_MINUTES = 1L

    /** The ring the watch's on/off state currently has to be right for. */
    private fun currentRing(alarm: Alarm, now: LocalDateTime): LocalDateTime {
        var ring = now.toLocalDate().minusDays(1).atTime(alarm.hour, alarm.minute)
        while (!ring.plusMinutes(SNOOZE_WINDOW_MINUTES).isAfter(now)) ring = ring.plusDays(1)
        return ring
    }

    fun isDue(alarm: Alarm, days: Set<Int>, now: LocalDateTime): Boolean =
        currentRing(alarm, now).dayOfWeek.value in days

    /** When [isDue] can next change, so when the phone should look at this alarm again. */
    fun nextCheck(alarm: Alarm, now: LocalDateTime): LocalDateTime =
        currentRing(alarm, now).plusMinutes(SNOOZE_WINDOW_MINUTES)

    /** The next time the alarm will actually ring, or null if no days are chosen. */
    fun nextRing(alarm: Alarm, days: Set<Int>, now: LocalDateTime): LocalDateTime? {
        var ring = now.toLocalDate().atTime(alarm.hour, alarm.minute)
        if (!ring.isAfter(now)) ring = ring.plusDays(1)
        repeat(7) {
            if (ring.dayOfWeek.value in days) return ring
            ring = ring.plusDays(1)
        }
        return null
    }

    /** The alarm slots that will ring on some day, going by the user's choice rather than today's mode. */
    fun ringingSlots(alarms: List<Alarm>, schedules: Map<Int, AlarmSchedule>): List<Int> =
        alarms.indices.filter { (schedules[it]?.wanted ?: alarms[it].mode) != AlarmMode.Off }

    private fun lastOrNextRing(alarm: Alarm, schedule: AlarmSchedule?, now: LocalDateTime): LocalDateTime? =
        nextRing(alarm, schedule?.days ?: EVERY_DAY, now.minusMinutes(RING_MINUTES))

    /**
     * Which alarm's alert the watch should be holding, or null if none is set to ring. The watch has one
     * beep/vibrate setting for all its alarms, so it has to be right for whichever rings next. An alarm
     * that may be snoozing keeps it until its snooze ends, unless another alarm is due before then.
     */
    fun alarmToPrepareFor(alarms: List<Alarm>, schedules: Map<Int, AlarmSchedule>, now: LocalDateTime): Int? {
        val slots = ringingSlots(alarms, schedules)
        val next = slots
            .mapNotNull { slot -> lastOrNextRing(alarms[slot], schedules[slot], now)?.let { slot to it } }
            .minByOrNull { it.second } ?: return null
        val snoozing = slots
            .filter { (schedules[it]?.wanted ?: alarms[it].mode) == AlarmMode.Snooze }
            .map { it to currentRing(alarms[it], now) }
            .filter { (slot, ring) ->
                !ring.isAfter(now) && ring.dayOfWeek.value in (schedules[slot]?.days ?: EVERY_DAY)
            }
            .maxByOrNull { it.second }
        return if (snoozing != null && !next.second.isBefore(snoozing.second.plusMinutes(SNOOZE_WINDOW_MINUTES))) {
            snoozing.first
        } else {
            next.first
        }
    }

    /** When [alarmToPrepareFor] can next change. */
    fun nextAlertCheck(alarms: List<Alarm>, schedules: Map<Int, AlarmSchedule>, now: LocalDateTime): LocalDateTime? =
        ringingSlots(alarms, schedules).flatMap { slot ->
            listOfNotNull(
                lastOrNextRing(alarms[slot], schedules[slot], now)?.plusMinutes(RING_MINUTES),
                nextCheck(alarms[slot], now).takeIf {
                    (schedules[slot]?.wanted ?: alarms[slot].mode) == AlarmMode.Snooze
                },
            )
        }.minOrNull()

    data class Plan(val alarms: List<Alarm>, val schedules: Map<Int, AlarmSchedule>)

    /**
     * Works out what the watch should hold, given what it holds now ([alarms]). If an alarm's mode isn't
     * one the app put there, it was changed on the watch itself, and that becomes the new choice.
     */
    fun plan(alarms: List<Alarm>, schedules: Map<Int, AlarmSchedule>, now: LocalDateTime): Plan {
        val outAlarms = alarms.toMutableList()
        val outSchedules = schedules.toMutableMap()
        for ((index, schedule) in schedules) {
            val alarm = alarms.getOrNull(index) ?: continue
            val ours = alarm.mode == schedule.applied || alarm.mode == schedule.pending
            val wanted = if (ours) schedule.wanted else alarm.mode
            val target = if (isDue(alarm, schedule.days, now)) wanted else AlarmMode.Off
            outAlarms[index] = alarm.copy(mode = target)
            outSchedules[index] = schedule.copy(
                wanted = wanted,
                applied = alarm.mode,
                pending = target.takeIf { it != alarm.mode },
            )
        }
        return Plan(outAlarms, outSchedules)
    }
}
