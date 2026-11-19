package app.opengbd

import android.app.Application
import app.opengbd.data.SettingsStore
import app.opengbd.notifications.NotificationLog
import app.opengbd.watch.AlarmScheduler
import app.opengbd.watch.BackupAlarm
import app.opengbd.watch.DailySync
import app.opengbd.watch.FindPhone
import app.opengbd.watch.WatchController
import app.opengbd.weather.RingWeather
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import timber.log.Timber

/** Process-wide singletons. Small enough that a DI framework isn't worth it. */
class AppGraph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app, scope)
    val watch = WatchController(app, scope)
    val log = NotificationLog()
    val findPhone = FindPhone(app, scope, watch, settings).also { it.start() }
    val alarmScheduler = AlarmScheduler(app, scope, watch, settings).also { it.start() }
    val dailySync = DailySync(app, scope, watch, settings).also { it.start() }
    val backupAlarm = BackupAlarm(app, scope, watch, settings).also { it.start() }
    val ringWeather = RingWeather(scope, watch, settings).also { it.start() }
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
