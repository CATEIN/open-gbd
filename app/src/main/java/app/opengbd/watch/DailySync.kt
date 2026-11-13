package app.opengbd.watch

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.opengbd.OpenGbdApp
import app.opengbd.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Syncs the watch's time once a day at the user's chosen time. If the watch isn't connected then,
 * the sync happens as soon as it next connects.
 */
class DailySync(
    private val context: Context,
    private val scope: CoroutineScope,
    private val watch: WatchController,
    private val settings: SettingsStore,
) {
    /** When a daily sync came due with the watch away, until a sync happens. */
    @Volatile
    private var pendingSince: Long? = null

    fun start() {
        scope.launch {
            settings.data.map { it.dailySyncEnabled to it.dailySyncMinute }.distinctUntilChanged().collect { arm() }
        }
        scope.launch {
            watch.ready.collect {
                val since = pendingSince ?: return@collect
                // Sync on connect may already have done it.
                if ((watch.state.value.lastTimeSync ?: 0) < since) sync()
                pendingSince = null
            }
        }
    }

    /** Runs at the chosen time. */
    suspend fun onDue() {
        val app = settings.awaitLoaded()
        if (app.dailySyncEnabled) {
            if (watch.isConnected) {
                Timber.i("Daily time sync")
                // Bounded so the next day still gets armed, within the broadcast's time limit.
                withTimeoutOrNull(45_000) { sync() } ?: Timber.w("Daily time sync timed out")
            } else {
                Timber.i("Daily time sync due; waiting for the watch")
                pendingSince = System.currentTimeMillis()
            }
        }
        arm()
    }

    private suspend fun sync() = watch.syncTime(settings.awaitLoaded().timeOffsetMs.toLong())

    /** Exact, so the sync lands at the chosen time and not hours later. */
    suspend fun arm() {
        val app = settings.awaitLoaded()
        val manager = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, 0, Intent(context, Receiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (!app.dailySyncEnabled) {
            manager.cancel(intent)
            pendingSince = null
            return
        }
        val next = nextRun(app.dailySyncMinute, LocalDateTime.now())
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
        Timber.i("Next daily time sync at $next")
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pending = goAsync()
            val graph = OpenGbdApp.graph
            graph.scope.launch {
                try {
                    // The phone's clock or time zone changing only moves the next run.
                    if (intent.action == null) graph.dailySync.onDue()
                    else graph.dailySync.arm()
                } catch (e: Exception) {
                    Timber.e(e, "Daily time sync failed")
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        /** The first [minuteOfDay] strictly after [now]. */
        fun nextRun(minuteOfDay: Int, now: LocalDateTime): LocalDateTime {
            val today = now.toLocalDate().atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60))
            return if (today.isAfter(now)) today else today.plusDays(1)
        }
    }
}
