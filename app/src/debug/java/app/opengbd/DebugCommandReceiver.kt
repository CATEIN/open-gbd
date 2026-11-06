package app.opengbd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.opengbd.data.WatchCategory
import app.opengbd.watch.AlarmDays
import app.opengbd.watch.Gbd200Protocol
import kotlinx.coroutines.launch
import org.avmedia.gshockapi.ble.GetSetMode
import java.time.LocalDateTime

/**
 * Lets protocol experiments be driven from a computer:
 *
 * ```
 * adb shell am broadcast -a app.opengbd.DEBUG_CMD -p app.opengbd --es op read  --es hex 42
 * adb shell am broadcast -a app.opengbd.DEBUG_CMD -p app.opengbd --es op write --es mode SET --es hex "42 05 FF 1F FF 1F"
 * adb shell am broadcast -a app.opengbd.DEBUG_CMD -p app.opengbd --es op probe --ei category 4 --es title "Cat 4"
 * ```
 * Results are logged under the "OpenGBD-CMD" tag.
 */
class DebugCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = OpenGbdApp.graph
        val pending = goAsync()
        graph.scope.launch {
            try {
                when (intent.getStringExtra("op")) {
                    "read" -> {
                        val cmd = Gbd200Protocol.parseHex(intent.getStringExtra("hex").orEmpty())
                        val reply = cmd?.let { graph.watch.request(it) }
                        log("read ${intent.getStringExtra("hex")}: ${reply?.let(Gbd200Protocol::toHex) ?: "no reply"}")
                    }
                    "write" -> {
                        val bytes = Gbd200Protocol.parseHex(intent.getStringExtra("hex").orEmpty())
                        val mode = GetSetMode.valueOf(intent.getStringExtra("mode") ?: "SET")
                        if (bytes == null || !graph.watch.isConnected) {
                            log("write skipped (bad hex or not connected)")
                        } else {
                            graph.watch.writeRaw(mode, bytes)
                            log("write $mode ${Gbd200Protocol.toHex(bytes)}")
                        }
                    }
                    "probe" -> {
                        val cat = intent.getIntExtra("category", 0)
                        val title = intent.getStringExtra("title") ?: "Category $cat"
                        val packet = Gbd200Protocol.encodeNotification(
                            id = (System.currentTimeMillis() and 0x7fffffff).toInt(),
                            alert = true,
                            category = WatchCategory.entries.firstOrNull { it.code == cat } ?: WatchCategory.Other,
                            time = LocalDateTime.now(),
                            sender = "Open GBD",
                            title = title,
                            subtitle = "",
                            message = "Probe",
                        ).let { encoded ->
                            // Patch the category byte directly, so values with no enum entry (12) still work.
                            val plain = Gbd200Protocol.xor(encoded)
                            plain[6] = cat.toByte()
                            Gbd200Protocol.xor(plain)
                        }
                        log("probe category $cat sent=${graph.watch.sendNotification(packet)}")
                    }
                    "notify" -> {
                        // Goes through the same path as real notifications, including the 0x42 write.
                        val mode = app.opengbd.data.AlertMode.valueOf(intent.getStringExtra("mode") ?: "Vibrate")
                        val title = intent.getStringExtra("title") ?: mode.name
                        val packet = Gbd200Protocol.encodeNotification(
                            id = (System.currentTimeMillis() and 0x7fffffff).toInt(),
                            alert = mode.alerts,
                            category = WatchCategory.Message,
                            time = LocalDateTime.now(),
                            sender = "Open GBD",
                            title = title,
                            subtitle = "",
                            message = mode.label,
                        )
                        log("notify $mode sent=${graph.watch.sendNotification(packet, mode)}")
                    }
                    "sync" -> {
                        // Syncs with an explicit offset and logs every frame written meanwhile.
                        val offset = intent.getLongExtra("offset", 0L)
                        val tap = graph.scope.launch {
                            org.avmedia.gshockapi.ble.RawTraffic.frames.collect { f ->
                                if (f.direction == org.avmedia.gshockapi.ble.RawTraffic.Direction.TX) log("  tx ${f.characteristic.toString().substring(4, 8)} ${f.hex}")
                            }
                        }
                        log("sync offset=$offset phone=${java.time.LocalTime.now()}")
                        graph.watch.syncTime(offset)
                        kotlinx.coroutines.delay(1_000)
                        tap.cancel()
                        log("sync done")
                    }
                    "alarm" -> {
                        // --ei index 3 --ei hour 7 --ei minute 0 --es mode On --es days 1,2,3 (or all)
                        val days = intent.getStringExtra("days").orEmpty()
                            .let { if (it == "all") AlarmDays.EVERY_DAY else it.split(",").map(String::toInt).toSet() }
                        graph.alarmScheduler.edit(
                            intent.getIntExtra("index", 0),
                            Gbd200Protocol.Alarm(
                                intent.getIntExtra("hour", 0),
                                intent.getIntExtra("minute", 0),
                                Gbd200Protocol.AlarmMode.valueOf(intent.getStringExtra("mode") ?: "On"),
                            ),
                            days,
                        )
                        logAlarms(graph)
                    }
                    "reconcile" -> {
                        graph.alarmScheduler.reconcile()
                        logAlarms(graph)
                    }
                    "state" -> {
                        log("connected=${graph.watch.isConnected} state=${graph.watch.state.value.phase}")
                        logAlarms(graph)
                    }
                    else -> log("unknown op")
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun logAlarms(graph: AppGraph) {
        log("alarms=${graph.watch.state.value.alarms}")
        log("schedules=${graph.settings.awaitLoaded().alarmSchedules}")
    }

    private fun log(msg: String) = Log.i("OpenGBD-CMD", msg)
}
