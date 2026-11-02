package app.opengbd.watch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import app.opengbd.OpenGbdApp
import app.opengbd.data.FindPhoneAction
import app.opengbd.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/** Carries out the user's chosen action when the watch's phone finder is pressed. */
class FindPhone(
    private val context: Context,
    private val scope: CoroutineScope,
    private val watch: WatchController,
    private val settings: SettingsStore,
) {
    private var ringtone: Ringtone? = null
    private var timeout: Job? = null

    fun start() {
        scope.launch {
            watch.findPhone.collect { pressed ->
                val action = settings.state.value.findPhoneAction
                Timber.i("Find phone pressed=$pressed action=$action")
                // A failure here must not end the collector, or later presses would be ignored.
                runCatching {
                    when (action) {
                        FindPhoneAction.Ring -> if (pressed) ring() else stopRinging()
                        // Only act on the press; a stop packet would otherwise skip twice.
                        FindPhoneAction.NextTrack -> if (pressed) mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                        FindPhoneAction.PlayPause -> if (pressed) mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                        FindPhoneAction.Nothing -> Unit
                    }
                }.onFailure { Timber.e(it, "Find phone action failed") }
            }
        }
    }

    private fun mediaKey(code: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    /** Rings at alarm volume (audible in silent mode) and vibrates until stopped or 30 s pass. */
    @Synchronized
    fun ring() {
        if (ringtone?.isPlaying == true) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(context, uri)?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
        vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0))
        showNotification()
        timeout?.cancel()
        timeout = scope.launch {
            delay(RING_TIMEOUT_MS)
            stopRinging()
        }
    }

    @Synchronized
    fun stopRinging() {
        timeout?.cancel()
        ringtone?.stop()
        ringtone = null
        vibrator()?.cancel()
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }

    private fun showNotification() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Find my phone", NotificationManager.IMPORTANCE_HIGH),
        )
        val stop = PendingIntent.getBroadcast(
            context, 0, Intent(context, StopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Your watch is looking for this phone")
            .setContentText("Tap to stop ringing")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .addAction(0, "Found it", stop)
            .setOngoing(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    class StopReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            OpenGbdApp.graph.findPhone.stopRinging()
        }
    }

    private companion object {
        const val CHANNEL_ID = "find_phone"
        const val NOTIFICATION_ID = 2
        const val RING_TIMEOUT_MS = 30_000L
    }
}
