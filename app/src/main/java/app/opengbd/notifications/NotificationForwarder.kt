package app.opengbd.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.opengbd.OpenGbdApp
import app.opengbd.data.SettingsStore
import app.opengbd.watch.Gbd200Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDateTime

class NotificationForwarder : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val graph get() = OpenGbdApp.graph

    /** sbn.key -> watch message id, for notifications we put on the watch. */
    private val sentIds = LinkedHashMap<String, Int>()

    /** packageName + text -> post time, for duplicate suppression. */
    private val recent = LinkedHashMap<String, Long>()

    /** packageName -> when it last alerted on the watch, for cooldowns. */
    private val lastAlerts = HashMap<String, Long>()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val incoming = extract(sbn)
        val state = graph.settings.state.value
        val rule = state.apps[sbn.packageName] ?: SettingsStore.newRule(sbn.packageName, state.notifications)

        val now = System.currentTimeMillis()
        val dedupeKey = "${sbn.packageName}|${incoming.title}|${incoming.text}"
        val isDuplicate = synchronized(recent) {
            val last = recent[dedupeKey]
            recent[dedupeKey] = now
            if (recent.size > 100) recent.remove(recent.keys.first())
            last != null && now - last < state.notifications.dedupeSeconds * 1000L
        }

        val decision = NotificationRules.decide(
            n = incoming,
            settings = state.notifications,
            rule = rule,
            now = LocalDateTime.now(),
            screenOn = isScreenOn(),
            isDuplicate = isDuplicate,
            inCooldown = synchronized(lastAlerts) {
                NotificationRules.inCooldown(lastAlerts[sbn.packageName], now, rule.cooldownSeconds)
            },
        )

        var delivered = true
        if (decision.send) {
            val id = sbn.key.hashCode()
            val fields = Gbd200Protocol.notificationFields(
                incoming.appName, incoming.title, incoming.subText, incoming.text, state.notifications.namePreview,
            )
            val packet = Gbd200Protocol.encodeNotification(
                id = id,
                alert = decision.alert,
                category = decision.category,
                time = LocalDateTime.now(),
                sender = fields.sender,
                title = fields.title,
                subtitle = fields.subtitle,
                message = fields.message,
            )
            delivered = graph.watch.sendNotification(packet, decision.mode)
            if (delivered) synchronized(sentIds) {
                sentIds[sbn.key] = id
                if (sentIds.size > 200) sentIds.remove(sentIds.keys.first())
            }
            if (delivered && decision.alert) synchronized(lastAlerts) { lastAlerts[sbn.packageName] = now }
        }

        Timber.d("Notification from ${sbn.packageName}: ${decision.reason} delivered=$delivered")
        graph.log.add(
            LogEntry(now, sbn.packageName, incoming.appName, incoming.title, incoming.text, decision, notDelivered = !delivered),
        )
        // Remember that this app has notified, so it shows up at the top of the app list.
        if (now - rule.lastNotified > 60_000) {
            scope.launch { graph.settings.updateApp(sbn.packageName) { it.copy(lastNotified = now) } }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val id = synchronized(sentIds) { sentIds.remove(sbn.key) } ?: return
        if (!graph.settings.state.value.notifications.clearOnDismiss) return
        val packet = Gbd200Protocol.encodeNotification(
            id = id, alert = false, category = app.opengbd.data.WatchCategory.Other,
            time = LocalDateTime.now(), sender = "", title = "", subtitle = "", message = "", delete = true,
        )
        graph.watch.sendNotification(packet)
    }

    private fun extract(sbn: StatusBarNotification): IncomingNotification {
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        // Prefer the expanded text (full message) over the one-line text.
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        return IncomingNotification(
            packageName = sbn.packageName,
            appName = appLabel(sbn.packageName),
            title = title,
            text = text,
            subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty(),
            androidCategory = n.category,
            // A background service's notice is a status, never a message, even when the app
            // hasn't marked it ongoing (like Messages' "connected to paired device" notice).
            isOngoing = sbn.isOngoing || n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isLocalOnly = n.flags and Notification.FLAG_LOCAL_ONLY != 0,
        )
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun isScreenOn(): Boolean = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    companion object {
        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, NotificationForwarder::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
