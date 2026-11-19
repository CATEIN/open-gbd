package app.opengbd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.opengbd.data.WatchCategory
import app.opengbd.watch.AlarmDays
import app.opengbd.watch.Gbd200Protocol
import kotlinx.coroutines.delay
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
                            sender = intent.getStringExtra("sender") ?: "Open GBD",
                            title = title,
                            subtitle = intent.getStringExtra("subtitle") ?: "",
                            message = intent.getStringExtra("message") ?: "Probe",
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
                    "weather" -> {
                        // --es json '<gadgetbridge json>' saves it as if Breezy sent it; without, shows the latest.
                        if (intent.getBooleanExtra("clear", false)) graph.settings.update { it.copy(weather = null) }
                        intent.getStringExtra("json")?.let { graph.ringWeather.onWeather(it) }
                            ?: log("weather shown=${graph.ringWeather.show()} ${graph.settings.state.value.weather}")
                    }
                    "backup" -> {
                        // Runs a backup alarm as if the watch rang --ei ago seconds ago (default 60).
                        val ago = intent.getIntExtra("ago", 60) * 1000L
                        graph.backupAlarm.onDue(System.currentTimeMillis() - ago, snooze = false)
                        log("backup run, watch rang ${ago / 1000}s ago")
                    }
                    "dailysync" -> {
                        // Runs the daily sync as if its time had come.
                        graph.dailySync.onDue()
                        log("dailysync done, lastTimeSync=${graph.watch.state.value.lastTimeSync}")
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
                    "testrule" -> {
                        // Sets up an app rule so `cmd notification post` can exercise the real listener.
                        val pkg = intent.getStringExtra("pkg") ?: "com.android.shell"
                        val cooldown = intent.getIntExtra("cooldown", 0)
                        val clear = intent.getBooleanExtra("clear", false)
                        graph.settings.update { state ->
                            state.copy(
                                apps = if (clear) state.apps - pkg
                                else state.apps + (pkg to app.opengbd.data.AppRule(pkg, cooldownSeconds = cooldown)),
                                notifications = state.notifications.copy(skipWhenScreenOn = intent.getBooleanExtra("screen", clear)),
                            )
                        }
                        log("testrule $pkg cooldown=$cooldown clear=$clear")
                    }
                    "alarmalert" -> {
                        val mode = app.opengbd.data.AlertMode.valueOf(intent.getStringExtra("mode") ?: "Vibrate")
                        graph.alarmScheduler.setAlert(intent.getIntExtra("index", 0), mode)
                        log("alarm alerts: ${graph.settings.awaitLoaded().alarmAlerts}")
                    }
                    "timetest" -> graph.scope.launch { timeTest(intent.getLongExtra("offset", 0L)) }
                    "offset" -> {
                        val ms = intent.getIntExtra("ms", 0)
                        graph.settings.update { it.copy(timeOffsetMs = ms) }
                        log("offset set to $ms")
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

    /**
     * For checking sync accuracy by eye: runs the real sync at three different points in a second, and
     * after each the phone beeps on its own seconds while someone compares that with the watch's digit.
     * Before each test it gives as many quick beeps as the test's number. --el offset N sets the offset.
     */
    private suspend fun timeTest(offsetMs: Long) {
        val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 100)
        listOf(100L, 400L, 700L).forEachIndexed { i, phase ->
            delay(3_000)
            repeat(i + 1) {
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 120)
                delay(300)
            }
            delay(1_000 + (phase - System.currentTimeMillis() % 1_000 + 1_000) % 1_000)
            OpenGbdApp.graph.watch.syncTime(offsetMs)
            log("test ${i + 1}: synced")
            repeat(15) {
                delay(1_000 - System.currentTimeMillis() % 1_000)
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 60)
                delay(100)
            }
        }
        tone.release()
        log("timetest done")
    }

    private suspend fun logAlarms(graph: AppGraph) {
        log("alarms=${graph.watch.state.value.alarms}")
        log("schedules=${graph.settings.awaitLoaded().alarmSchedules}")
    }

    private fun log(msg: String) = Log.i("OpenGBD-CMD", msg)
}
