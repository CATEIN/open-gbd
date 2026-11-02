package app.opengbd.watch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.opengbd.MainActivity
import app.opengbd.OpenGbdApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Keeps the process alive and the connection loop running while a watch is paired. The ongoing
 * notification is required for a foreground service; it also shows connection status.
 */
class WatchService : LifecycleService() {

    private var loop: Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundCompat(statusText(Phase.Waiting, ""))

        val graph = OpenGbdApp.graph
        lifecycleScope.launch {
            graph.settings.data.map { it.watch?.address }.distinctUntilChanged().collect { address ->
                loop?.cancel()
                if (address == null) {
                    graph.watch.setNoWatch()
                    stopSelf()
                    return@collect
                }
                loop = launch {
                    graph.watch.runConnectionLoop(address) {
                        graph.settings.state.value.let { s -> if (s.syncTimeOnConnect) s.timeOffsetMs.toLong() else null }
                    }
                }
            }
        }
        lifecycleScope.launch {
            graph.watch.state.collect { s ->
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(statusText(s.phase, s.name)))
            }
        }
    }

    override fun onDestroy() {
        OpenGbdApp.graph.watch.disconnect()
        super.onDestroy()
    }

    private fun statusText(phase: Phase, name: String) = when (phase) {
        Phase.Connected -> "Connected to ${name.ifBlank { "watch" }}"
        Phase.Waiting -> "Waiting for watch"
        Phase.NoWatch -> "No watch paired"
        Phase.Error -> "Connection problem"
    }

    private fun startForegroundCompat(text: String) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(text), type)
        } catch (e: Exception) {
            // Missing Bluetooth permission on 14+ makes this throw; the UI asks for it.
            Timber.e(e, "startForeground failed")
            stopSelf()
        }
    }

    private fun buildNotification(text: String) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Open GBD")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Watch connection", NotificationManager.IMPORTANCE_MIN)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "watch_connection"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WatchService::class.java))
        }
    }
}
