package app.opengbd

import android.app.Application
import app.opengbd.data.SettingsStore
import app.opengbd.notifications.NotificationLog
import app.opengbd.watch.AlarmScheduler
import app.opengbd.watch.FindPhone
import app.opengbd.watch.WatchController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/** Process-wide singletons. Small enough that a DI framework isn't worth it. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app, scope)
    val watch = WatchController(app, scope)
    val log = NotificationLog()
    val findPhone = FindPhone(app, scope, watch, settings).also { it.start() }
    val alarmScheduler = AlarmScheduler(app, scope, watch, settings).also { it.start() }

    init {
        scope.launch {
            settings.data.map { it.alarmAlert }.distinctUntilChanged().collect { watch.setRestingAlert(it) }
        }
    }
}

class OpenGbdApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Release builds stay out of logcat: the BLE layer logs raw frames, including notifications.
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        graph = AppGraph(this)
    }

    companion object {
        lateinit var graph: AppGraph
            private set
    }
}
