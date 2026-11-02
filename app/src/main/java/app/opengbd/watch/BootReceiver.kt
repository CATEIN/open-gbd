package app.opengbd.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.opengbd.OpenGbdApp
import kotlinx.coroutines.runBlocking
import timber.log.Timber

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The store loads asynchronously; wait briefly for the first real read.
        val watch = runBlocking { OpenGbdApp.graph.settings.awaitLoaded().watch }
        if (watch == null) return
        try {
            WatchService.start(context)
        } catch (e: Exception) {
            Timber.e(e, "Could not start watch service after boot")
        }
    }
}
