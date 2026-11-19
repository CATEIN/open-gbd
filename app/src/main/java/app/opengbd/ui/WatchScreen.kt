package app.opengbd.ui

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.data.FindPhoneAction
import app.opengbd.watch.Phase
import app.opengbd.weather.RingWeather
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun WatchScreen(
    vm: MainViewModel,
    onPair: () -> Unit,
    onOpenDebug: () -> Unit,
    listenerEnabled: Boolean,
    onEnableListener: () -> Unit,
) {
    val app by vm.appState.collectAsState()
    val watch by vm.watch.collectAsState()
    var editingOffset by remember { mutableStateOf(false) }
    var editingDailySync by remember { mutableStateOf(false) }

    if (editingDailySync) {
        TimeDialog(
            initialMinute = app.dailySyncMinute,
            onDismiss = { editingDailySync = false },
            onConfirm = { vm.setDailySync(true, it); editingDailySync = false },
        )
    }

    if (editingOffset) {
        OffsetDialog(
            initialMs = app.timeOffsetMs,
            onDismiss = { editingOffset = false },
            onConfirm = { vm.setTimeOffset(it); editingOffset = false },
        )
    }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (app.watch == null) {
            SectionCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Default.Watch, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Pair your GBD-200", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Close the official G-SHOCK app first; the watch only talks to one app at a time. " +
                            "Then put the watch in pairing mode and tap Pair.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onPair) { Text("Pair") }
                }
            }
            return@Column
        }

        StatusCard(
            phase = watch.phase,
            name = watch.name.ifBlank { app.watch?.name?.removePrefix("CASIO ") ?: "" },
            lastSync = watch.lastTimeSync,
            watch24h = watch.settings?.is24h,
            temperature = watch.temperature,
            onSync = vm::syncTime,
        )

        if (!listenerEnabled) {
            SectionCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Notification access is off", style = MaterialTheme.typography.titleMedium)
                    Text("Open GBD needs notification access to forward notifications to the watch.")
                    Button(onClick = onEnableListener) { Text("Grant access") }
                }
            }
        }

        SectionCard("Watch settings") {
            val s = watch.settings
            if (watch.phase != Phase.Connected) {
                Text(
                    "Connect the watch to change its settings.",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else if (s == null) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't read settings from the watch.", Modifier.weight(1f))
                    TextButton(onClick = { vm.refreshWatch() }) { Text("Retry") }
                }
            } else {
                SwitchRow("Key vibration", s.keyVibration, { vm.writeWatchSettings(s.copy(keyVibration = it)) },
                    "Vibrate when a button is pressed")
                SwitchRow("Operation sound", s.operatingSound, { vm.writeWatchSettings(s.copy(operatingSound = it)) },
                    "Beep when a button is pressed")
                SwitchRow("Auto light", s.autoLight, { vm.writeWatchSettings(s.copy(autoLight = it)) },
                    "Light up when you tilt the watch toward you")
                SwitchRow("Long backlight", s.longLight, { vm.writeWatchSettings(s.copy(longLight = it)) })
                SwitchRow("24-hour time", s.is24h, { vm.writeWatchSettings(s.copy(is24h = it)) })
                SwitchRow("Power saving", s.powerSaving, { vm.writeWatchSettings(s.copy(powerSaving = it)) })
            }
        }

        SectionCard("Phone finder button") {
            RadioGroup(FindPhoneAction.entries, app.findPhoneAction, { it.label }) { vm.setFindPhoneAction(it) }
        }

        SectionCard("Weather from Pebble ring") {
            SwitchRow(
                "Show weather on button",
                app.ringWeather,
                { vm.setRingWeather(it) },
                "Sends the weather to the watch when your Index 01 ring calls the webhook below",
            )
            if (app.ringWeather) {
                val context = LocalContext.current
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "1. In Breezy Weather, Settings, Widgets & Live Wallpaper, Data sharing: turn on Gadgetbridge and tick Open GBD.\n" +
                            "2. In the Pebble app's Index 01 Ring Button settings, set a click to Webhook with this address:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(RingWeather.URL, Modifier.weight(1f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = {
                            val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                            clip.setPrimaryClip(android.content.ClipData.newPlainText("Webhook", RingWeather.URL))
                        }) { Text("Copy") }
                    }
                    Text("Alert", style = MaterialTheme.typography.labelLarge)
                    AlertSegments(
                        listOf(AlertMode.Vibrate, AlertMode.Beep, AlertMode.BeepAndVibrate, AlertMode.Silent),
                        app.ringWeatherAlert,
                        onSelect = { vm.setRingWeatherAlert(it) },
                    )
                    val w = app.weather
                    Text(
                        if (w == null) "No weather received from Breezy yet."
                        else "Latest: ${w.tempC}°C ${w.condition}, " +
                            DateUtils.getRelativeTimeSpanString(w.receivedMs).toString().lowercase(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = { vm.showWeather() }, enabled = watch.phase == Phase.Connected) { Text("Send to watch now") }
                }
            }
        }

        SectionCard("App") {
            SwitchRow("Sync time on connect", app.syncTimeOnConnect, { vm.setSyncTimeOnConnect(it) })
            SwitchRow(
                "Daily time sync",
                app.dailySyncEnabled,
                { vm.setDailySync(it) },
                "Once a day, or when the watch next connects if it's away",
            )
            if (app.dailySyncEnabled) {
                ClickRow("Daily sync time", "%02d:%02d".format(app.dailySyncMinute / 60, app.dailySyncMinute % 60)) {
                    editingDailySync = true
                }
            }
            ClickRow("Time sync offset", formatOffset(app.timeOffsetMs) + " (added to the phone's time when syncing)") {
                editingOffset = true
            }
            ClickRow("Debug console", "Raw Bluetooth traffic and manual commands", onOpenDebug)
        }

        OutlinedButton(onClick = vm::forgetWatch, modifier = Modifier.fillMaxWidth()) { Text("Forget watch") }
    }
}

@Composable
private fun StatusCard(
    phase: Phase,
    name: String,
    lastSync: Long?,
    watch24h: Boolean?,
    temperature: Int?,
    onSync: () -> Unit,
) {
    SectionCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (phase == Phase.Connected) Icons.Default.BluetoothConnected else Icons.Default.BluetoothSearching,
                    null,
                    tint = if (phase == Phase.Connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name.ifBlank { "GBD-200" }, style = MaterialTheme.typography.titleLarge)
                    Text(
                        when (phase) {
                            Phase.Connected -> "Connected"
                            Phase.Waiting -> "Waiting for the watch to connect"
                            Phase.NoWatch -> "Not paired"
                            Phase.Error -> "Connection problem"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (phase == Phase.Waiting) {
                Text(
                    "The watch starts the connection. Use its phone-link button, or wait for its next scheduled sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (phase == Phase.Connected) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Time synced " + (lastSync?.let { DateUtils.getRelativeTimeSpanString(it).toString().lowercase() } ?: "never"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = onSync) { Text("Sync now") }
                }
                PhoneClock(watch24h)
                if (temperature != null) {
                    Text("Watch temperature: $temperature °C", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/**
 * The phone's time to the second, for comparing against the watch face. Uses the watch's 12/24-hour
 * setting when known, since that's what it's compared against.
 */
@Composable
private fun PhoneClock(watch24h: Boolean?) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            // Tick on the second boundary so the display flips with the watch.
            delay(1_000 - now % 1_000)
        }
    }
    val is24h = watch24h ?: DateFormat.is24HourFormat(context)
    val pattern = if (is24h) "HH:mm:ss" else "h:mm:ss a"
    Text(
        "Phone time: " + SimpleDateFormat(pattern, Locale.getDefault()).format(Date(now)),
        style = MaterialTheme.typography.titleMedium,
        fontFamily = FontFamily.Monospace,
    )
}

private fun formatOffset(ms: Int): String = when {
    ms == 0 -> "0 ms"
    ms > 0 -> "+$ms ms"
    else -> "$ms ms"
}

/**
 * Sets the time sync offset, -10 s to +10 s in 100 ms steps. If the watch runs behind the phone
 * clock after a sync, increase it.
 */
@Composable
private fun OffsetDialog(initialMs: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var ms by remember { mutableIntStateOf(initialMs) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Time sync offset") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("If the watch is behind the phone after syncing, raise this. If it's ahead, lower it.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { ms = (ms - 100).coerceAtLeast(-10_000) }) { Text("−100") }
                    Text(
                        formatOffset(ms),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                    )
                    TextButton(onClick = { ms = (ms + 100).coerceAtMost(10_000) }) { Text("+100") }
                }
                Slider(
                    value = ms.toFloat(),
                    onValueChange = { ms = (it / 100).roundToInt() * 100 },
                    valueRange = -10_000f..10_000f,
                    steps = 199,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(ms) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = { ms = 0 }) { Text("Reset") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
