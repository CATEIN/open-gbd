package app.opengbd.weather

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.opengbd.OpenGbdApp
import app.opengbd.data.AlertMode
import app.opengbd.data.SettingsStore
import app.opengbd.data.WatchCategory
import app.opengbd.data.WeatherReport
import app.opengbd.watch.Gbd200Protocol
import app.opengbd.watch.WatchController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import timber.log.Timber
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * Shows the weather on the watch when the Pebble Index 01 ring's button asks for it. The GBD-200 has
 * no weather display, so it arrives as a notification.
 *
 * The weather comes from Breezy Weather's data sharing, which broadcasts it in Gadgetbridge's format
 * on every refresh. The button press comes from the Pebble app's click webhook, pointed at a server
 * here that only listens on the phone's own loopback address.
 */
class RingWeather(
    private val scope: CoroutineScope,
    private val watch: WatchController,
    private val settings: SettingsStore,
) {
    @Volatile
    private var socket: ServerSocket? = null

    fun start() {
        scope.launch {
            settings.data.map { it.ringWeather }.distinctUntilChanged().collect { on ->
                // Closing the socket ends the accept loop.
                socket?.let { runCatching { it.close() } }
                socket = null
                if (on) scope.launch(Dispatchers.IO) { serve() }
            }
        }
    }

    /** Saves weather from a Breezy Weather broadcast. */
    fun onWeather(json: String) {
        val report = parse(json, System.currentTimeMillis())
        if (report == null) {
            Timber.w("Weather broadcast not understood: ${json.take(300)}")
            return
        }
        Timber.i("Weather received: $report")
        scope.launch { settings.update { it.copy(weather = report) } }
    }

    /** Sends the latest weather to the watch. Returns false if the watch isn't connected. */
    fun show(): Boolean {
        val app = settings.state.value
        val (top, second, message) = describe(app.weather, System.currentTimeMillis())
        val mode = app.ringWeatherAlert.takeIf { it != AlertMode.Default } ?: AlertMode.Vibrate
        val packet = Gbd200Protocol.encodeNotification(
            id = WEATHER_ID,
            alert = mode.alerts,
            category = WatchCategory.Other,
            time = LocalDateTime.now(),
            sender = top,
            title = second,
            subtitle = "Weather",
            message = message,
        )
        return watch.sendNotification(packet, mode).also { Timber.i("Weather sent to watch: $it") }
    }

    private fun serve() {
        val server = try {
            // 127.0.0.1 explicitly: Android's getLoopbackAddress() is ::1, which refuses 127.0.0.1.
            ServerSocket(PORT, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        } catch (e: Exception) {
            Timber.e(e, "Ring webhook couldn't listen on port $PORT")
            return
        }
        socket = server
        Timber.i("Ring webhook listening on $URL")
        server.use {
            while (true) {
                val client = try { it.accept() } catch (e: Exception) { break }
                scope.launch(Dispatchers.IO) { handle(client) }
            }
        }
        Timber.i("Ring webhook stopped")
    }

    private fun handle(client: Socket) = client.use {
        it.soTimeout = 5_000
        val request = runCatching { readRequest(BufferedInputStream(it.getInputStream())) }.getOrNull()
        val ok = request != null && request.first == "POST" && request.second.substringBefore('?') == PATH
        val status = if (ok) "200 OK" else "404 Not Found"
        it.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        it.getOutputStream().flush()
        if (!ok) return@use
        val body = request!!.third
        Timber.i("Ring webhook: $body")
        // The Pebble app's "Test" button sends a test event; showing the weather for it confirms the setup.
        show()
    }

    companion object {
        const val PORT = 8765
        const val PATH = "/ring"
        const val URL = "http://127.0.0.1:$PORT$PATH"
        /** Reused, so a new weather notification replaces the last one on the watch. */
        private const val WEATHER_ID = 0x0057_7468

        /** Returns (method, path, body). */
        private fun readRequest(input: BufferedInputStream): Triple<String, String, String>? {
            fun readLine(): String? {
                val sb = StringBuilder()
                while (true) {
                    val c = input.read()
                    if (c == -1) return if (sb.isEmpty()) null else sb.toString()
                    if (c == '\n'.code) return sb.toString().trimEnd('\r')
                    sb.append(c.toChar())
                }
            }
            val start = readLine()?.split(' ') ?: return null
            if (start.size < 2) return null
            var length = 0
            while (true) {
                val line = readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("content-length:", ignoreCase = true)) {
                    length = line.substringAfter(':').trim().toIntOrNull()?.coerceIn(0, 64 * 1024) ?: 0
                }
            }
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n == -1) break
                read += n
            }
            return Triple(start[0], start[1], String(body, 0, read))
        }

        /** Gadgetbridge's weather format: temperatures in kelvin, wind in km/h, timestamp in seconds. */
        fun parse(json: String, nowMs: Long): WeatherReport? = runCatching {
            val o = Json.parseToJsonElement(json).jsonObject
            fun num(key: String) = o[key]?.jsonPrimitive?.doubleOrNull
            fun str(key: String) = o[key]?.jsonPrimitive?.contentOrNull
            val temp = num("currentTemp") ?: return null
            WeatherReport(
                tempC = kelvinToC(temp),
                condition = str("currentCondition").orEmpty(),
                highC = num("todayMaxTemp")?.let(::kelvinToC),
                lowC = num("todayMinTemp")?.let(::kelvinToC),
                humidity = num("currentHumidity")?.roundToInt(),
                windKmh = num("windSpeed")?.roundToInt(),
                location = str("location").orEmpty(),
                observedMs = o["timestamp"]?.jsonPrimitive?.longOrNull?.times(1000) ?: nowMs,
                receivedMs = nowMs,
            )
        }.getOrNull()

        private fun kelvinToC(k: Double) = (k - 273.15).roundToInt()

        /** The popup's two lines and the full message. */
        fun describe(w: WeatherReport?, nowMs: Long): Triple<String, String, String> {
            if (w == null) {
                return Triple("No weather yet", "Check Breezy", "Turn on Breezy Weather's data sharing for Open GBD.")
            }
            val top = Gbd200Protocol.fitLine("${w.tempC}°C ${w.condition}")
            val second = Gbd200Protocol.fitLine(
                when {
                    w.highC != null && w.lowC != null -> "H ${w.highC}° L ${w.lowC}°"
                    else -> w.location
                },
            )
            val ageMin = ((nowMs - w.receivedMs) / 60_000).coerceAtLeast(0)
            val message = listOfNotNull(
                "${w.tempC}°C" + w.condition.takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty() + ".",
                if (w.highC != null && w.lowC != null) "High ${w.highC}°C, low ${w.lowC}°C." else null,
                w.humidity?.let { "Humidity $it%." },
                w.windKmh?.let { "Wind $it km/h." },
                w.location.takeIf { it.isNotBlank() },
                if (ageMin < 1) "Updated just now." else "Updated $ageMin min ago.",
            ).joinToString(" ")
            return Triple(top, second, message)
        }
    }

    /** Receives Breezy Weather's broadcasts. Breezy lists this app under Data sharing because of it. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val json = intent.getStringExtra("WeatherJson") ?: return
            OpenGbdApp.graph.ringWeather.onWeather(json)
        }
    }
}
