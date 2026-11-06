package app.opengbd.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.opengbd.OpenGbdApp
import app.opengbd.data.AlarmSchedule
import app.opengbd.data.SettingsStore
import app.opengbd.watch.Gbd200Protocol.Alarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Applies [AlarmDays] to the watch: whenever it connects, whenever an alarm is edited, and after each
 * ring. All alarm writes go through here, so an edit can't interleave with a scheduled change.
 */
class AlarmScheduler(
    private val context: Context,
    private val scope: CoroutineScope,
    private val watch: WatchController,
    private val settings: SettingsStore,
) {
    private val lock = Mutex()

    fun start() {
        scope.launch { watch.ready.collect { reconcile(refresh = false) } }
    }

    /** Brings the watch in line with the schedules and sets the next wake-up. */
    suspend fun reconcile(refresh: Boolean = true) = lock.withLock {
        val schedules = settings.awaitLoaded().alarmSchedules
        if (schedules.isNotEmpty() && watch.isConnected) {
            if (refresh) watch.refreshAlarms()
            watch.state.value.alarms?.let { apply(it, it, schedules) }
        }
        arm()
    }

    /** [alarm]'s mode is what the user chose. [days] of [AlarmDays.EVERY_DAY] removes any schedule. */
    suspend fun edit(index: Int, alarm: Alarm, days: Set<Int>) = lock.withLock {
        val current = watch.state.value.alarms ?: return@withLock
        val onWatch = current[index].mode
        val schedules = settings.awaitLoaded().alarmSchedules
        val everyDay = days == AlarmDays.EVERY_DAY
        val updated = if (everyDay) schedules - index
        else schedules + (index to AlarmSchedule(days, wanted = alarm.mode, applied = onWatch))
        val working = current.toMutableList()
        // With a schedule, the plan decides whether this day's mode is the chosen one or off.
        working[index] = if (everyDay) alarm else alarm.copy(mode = onWatch)
        apply(current, working, updated)
        arm()
    }

    private suspend fun apply(current: List<Alarm>, working: List<Alarm>, schedules: Map<Int, AlarmSchedule>) {
        val plan = AlarmDays.plan(working, schedules, LocalDateTime.now())
        // Saved before writing: if the write then lands but the app dies, the next plan knows the
        // watch's new mode came from the app and not from someone changing it on the watch.
        save(plan.schedules)
        if (plan.alarms == current) return
        if (watch.writeAlarms(plan.alarms)) {
            val confirmed = watch.state.value.alarms ?: return
            save(AlarmDays.plan(confirmed, plan.schedules, LocalDateTime.now()).schedules)
        } else {
            Timber.w("Alarm write not confirmed; will retry on the next connection")
        }
    }

    private suspend fun save(schedules: Map<Int, AlarmSchedule>) {
        settings.update { if (it.alarmSchedules == schedules) it else it.copy(alarmSchedules = schedules) }
    }

    /**
     * Inexact on purpose: each change has hours of margin before the next ring, so a delay from Doze
     * doesn't matter and the exact-alarm permission isn't needed.
     */
    private suspend fun arm() {
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, Receiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alarms = watch.state.value.alarms
        val now = LocalDateTime.now()
        val next = settings.awaitLoaded().alarmSchedules.keys
            .mapNotNull { alarms?.getOrNull(it) }
            .minOfOrNull { AlarmDays.nextCheck(it, now) }
        if (next == null) {
            manager.cancel(intent)
        } else {
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent,
            )
        }
    }

    /** Runs after a ring, and when the phone's clock or time zone changes. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            val graph = OpenGbdApp.graph
            graph.scope.launch {
                try {
                    graph.alarmScheduler.reconcile()
                } catch (e: Exception) {
                    Timber.e(e, "Alarm schedule check failed")
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
