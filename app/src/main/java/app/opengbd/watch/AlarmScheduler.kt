package app.opengbd.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.opengbd.OpenGbdApp
import app.opengbd.data.AlarmSchedule
import app.opengbd.data.AlertMode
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
 * ring. That covers each alarm's days and its alert. All alarm writes go through here, so an edit can't
 * interleave with a scheduled change.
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
        scope.launch { lock.withLock { prepareAlert() } }
    }

    /** Brings the watch in line with the schedules and sets the next wake-up. */
    suspend fun reconcile(refresh: Boolean = true) = lock.withLock {
        val schedules = settings.awaitLoaded().alarmSchedules
        if (watch.isConnected) {
            if (refresh) watch.refreshAlarms()
            if (schedules.isNotEmpty()) watch.state.value.alarms?.let { apply(it, it, schedules) }
        }
        prepareAlert()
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
        prepareAlert()
        arm()
    }

    suspend fun setAlert(index: Int, alert: AlertMode) {
        settings.update { it.copy(alarmAlerts = it.alarmAlerts + (index to alert)) }
        reconcile(refresh = false)
    }

    private suspend fun prepareAlert() {
        val app = settings.awaitLoaded()
        val slot = watch.state.value.alarms?.let { AlarmDays.alarmToPrepareFor(it, app.alarmSchedules, LocalDateTime.now()) }
        watch.setRestingAlert(slot?.let(app::alertForAlarm) ?: app.alarmAlert)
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
     * Exact, because Android can delay an inexact wake-up by about 75% of the time until it, which is
     * hours for one set a day ahead. Alarms can be close together, so that could miss the next ring.
     */
    private suspend fun arm() {
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, Receiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alarms = watch.state.value.alarms
        val now = LocalDateTime.now()
        val app = settings.awaitLoaded()
        val dayCheck = app.alarmSchedules.keys
            .mapNotNull { alarms?.getOrNull(it) }
            .minOfOrNull { AlarmDays.nextCheck(it, now) }
        // Alarms that all alert the same way never need the setting changed.
        val alertCheck = alarms
            ?.takeIf { list -> AlarmDays.ringingSlots(list, app.alarmSchedules).map(app::alertForAlarm).distinct().size > 1 }
            ?.let { AlarmDays.nextAlertCheck(it, app.alarmSchedules, now) }
        val next = listOfNotNull(dayCheck, alertCheck).minOrNull()
        if (next == null) {
            manager.cancel(intent)
        } else {
            val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            }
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
