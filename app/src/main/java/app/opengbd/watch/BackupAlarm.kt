package app.opengbd.watch

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.opengbd.OpenGbdApp
import app.opengbd.data.AlarmSchedule
import app.opengbd.data.SettingsStore
import app.opengbd.ui.BackupAlarmActivity
import app.opengbd.watch.Gbd200Protocol.Alarm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Rings the phone a set time after a watch alarm, in case the watch didn't wake you. The watch doesn't
 * say when an alarm is stopped, so unlocking the phone after the watch rings is taken to mean you're up.
 */
class BackupAlarm(
    private val context: Context,
    private val scope: CoroutineScope,
    private val watch: WatchController,
    private val settings: SettingsStore,
) {
    /** When the phone was last unlocked. Only kept in memory: the service keeps the process alive. */
    @Volatile
    private var lastUnlock = 0L

    private var ringtone: Ringtone? = null
    private var timeout: Job? = null

    fun start() {
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    lastUnlock = System.currentTimeMillis()
                    Timber.d("Phone unlocked")
                }
            },
            IntentFilter(Intent.ACTION_USER_PRESENT),
            // Exported: System UI sends this, and it isn't the system uid. Only the system may send this
            // protected broadcast, so no other app can fake an unlock.
            ContextCompat.RECEIVER_EXPORTED,
        )
        scope.launch {
            // The alarms are only known once the watch has connected. Until then, keep what's armed.
            combine(
                watch.state.map { it.alarms }.filterNotNull(),
                settings.data.map { it.backupAlarms to it.alarmSchedules },
            ) { alarms, (backups, schedules) -> Triple(alarms, backups, schedules) }
                .distinctUntilChanged()
                .collect { (alarms, backups, schedules) -> arm(alarms, backups, schedules) }
        }
    }

    private fun alarmIntent(watchRing: Long = 0L, snooze: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, Receiver::class.java).putExtra(EXTRA_WATCH_RING, watchRing).putExtra(EXTRA_SNOOZE, snooze),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun arm(alarms: List<Alarm>, backups: Map<Int, Int>, schedules: Map<Int, AlarmSchedule>) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val next = next(alarms, backups, schedules, LocalDateTime.now())
        if (next == null) {
            manager.cancel(alarmIntent())
            Timber.i("No backup alarm set")
            return
        }
        val (watchRing, backup) = next
        setAlarmClock(epochMs(backup), alarmIntent(epochMs(watchRing)))
        Timber.i("Backup alarm at $backup for the watch alarm at $watchRing")
    }

    /** An alarm clock, so it's shown as the phone's next alarm and Android wakes up ahead of it. */
    private fun setAlarmClock(at: Long, intent: PendingIntent) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(
            context, 0, Intent(context, app.opengbd.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), intent)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    /** Runs when a backup is due. [watchRing] is when the watch alarm rang. */
    fun onDue(watchRing: Long, snooze: Boolean) {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val inUse = power.isInteractive && !keyguard.isKeyguardLocked
        when {
            snooze -> ring()
            lastUnlock >= watchRing -> Timber.i("Backup alarm skipped: phone unlocked since the watch alarm")
            inUse -> Timber.i("Backup alarm skipped: phone in use")
            else -> ring()
        }
        // The next one, now this ring is in the past.
        scope.launch {
            val alarms = watch.state.value.alarms ?: return@launch
            val app = settings.awaitLoaded()
            if (!snooze) arm(alarms, app.backupAlarms, app.alarmSchedules)
        }
    }

    @Synchronized
    fun ring() {
        Timber.i("Backup alarm ringing")
        if (ringtone?.isPlaying != true) {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(context, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
            vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        }
        showNotification()
        timeout?.cancel()
        timeout = scope.launch {
            delay(RING_TIMEOUT_MS)
            stop()
        }
    }

    @Synchronized
    fun stop() {
        timeout?.cancel()
        ringtone?.stop()
        ringtone = null
        vibrator()?.cancel()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        BackupAlarmActivity.finishAll()
    }

    fun snooze() {
        stop()
        val at = System.currentTimeMillis() + SNOOZE_MS
        // A different request code, so the next day's backup stays armed alongside it.
        val intent = PendingIntent.getBroadcast(
            context, 1, Intent(context, Receiver::class.java).putExtra(EXTRA_SNOOZE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        setAlarmClock(at, intent)
        Timber.i("Backup alarm snoozed")
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }

    private fun showNotification() {
        val nm = context.getSystemService(NotificationManager::class.java)
        // Silent channel: the ringtone and vibration are played directly, so they can loop and stop together.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Backup alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        val full = PendingIntent.getActivity(
            context, 0,
            Intent(context, BackupAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(name: String, code: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, ActionReceiver::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Backup alarm")
            .setContentText("Your watch alarm went off a few minutes ago")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setDeleteIntent(action(ACTION_STOP, 2))
            .addAction(0, "Snooze", action(ACTION_SNOOZE, 3))
            .addAction(0, "Stop", action(ACTION_STOP, 2))
            .setOngoing(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    /** Whether Android will show the alarm full screen over the lock screen. */
    fun canShowFullScreen(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            OpenGbdApp.graph.backupAlarm.onDue(
                intent.getLongExtra(EXTRA_WATCH_RING, 0L),
                intent.getBooleanExtra(EXTRA_SNOOZE, false),
            )
        }
    }

    class ActionReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val alarm = OpenGbdApp.graph.backupAlarm
            if (intent.action == ACTION_SNOOZE) alarm.snooze() else alarm.stop()
        }
    }

    companion object {
        private const val CHANNEL_ID = "backup_alarm"
        private const val NOTIFICATION_ID = 3
        private const val RING_TIMEOUT_MS = 10 * 60_000L
        private const val SNOOZE_MS = 5 * 60_000L
        private const val EXTRA_WATCH_RING = "watchRing"
        private const val EXTRA_SNOOZE = "snooze"
        private const val ACTION_STOP = "app.opengbd.BACKUP_STOP"
        private const val ACTION_SNOOZE = "app.opengbd.BACKUP_SNOOZE"

        private fun epochMs(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        /**
         * The next backup to ring, as (watch ring, backup ring), or null if none is set. [backups] maps an
         * alarm slot to minutes after the watch.
         */
        fun next(
            alarms: List<Alarm>,
            backups: Map<Int, Int>,
            schedules: Map<Int, AlarmSchedule>,
            now: LocalDateTime,
        ): Pair<LocalDateTime, LocalDateTime>? {
            val ringing = AlarmDays.ringingSlots(alarms, schedules)
            return backups.filter { (slot, minutes) -> minutes > 0 && slot in ringing }
                .mapNotNull { (slot, minutes) ->
                    val days = schedules[slot]?.days ?: AlarmDays.EVERY_DAY
                    // Looking back by the delay finds a watch ring whose backup is still to come.
                    AlarmDays.nextRing(alarms[slot], days, now.minusMinutes(minutes.toLong()))
                        ?.let { it to it.plusMinutes(minutes.toLong()) }
                }
                .minByOrNull { it.second }
        }
    }
}
