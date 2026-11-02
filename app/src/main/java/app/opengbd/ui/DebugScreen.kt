package app.opengbd.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.watch.Phase
import org.avmedia.gshockapi.ble.GetSetMode
import org.avmedia.gshockapi.ble.RawTraffic
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Raw traffic viewer and command sender, for working out the rest of the GBD-200 protocol
 * (for example, comparing against an HCI snoop log of the official app).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DebugScreen(vm: MainViewModel) {
    val frames by vm.traffic.collectAsState()
    val watch by vm.watch.collectAsState()
    val context = LocalContext.current
    var hex by rememberSaveable { mutableStateOf("13") }
    var mode by rememberSaveable { mutableStateOf(GetSetMode.GET) }
    val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Battery raw (0x28 byte 1): " + (watch.batteryRaw?.toString() ?: "not read"),
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        Text("Settings (0x13): " + (watch.rawSettings?.let { app.opengbd.watch.Gbd200Protocol.toHex(it) } ?: "not read"),
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(AlertMode.Vibrate, AlertMode.Beep, AlertMode.BeepAndVibrate, AlertMode.Silent).forEach { m ->
                AssistChip(onClick = { if (!vm.sendTest(m)) toast("Not connected") }, label = { Text("Test: ${m.label.substringBefore(" (")}") })
            }
            AssistChip(onClick = { vm.refreshWatch() }, label = { Text("Re-read settings") })
            AssistChip(onClick = { vm.snapshot() }, label = { Text("Snapshot") })
            val scans by vm.scanCount.collectAsState()
            AssistChip(
                onClick = {
                    toast("Scanning, about 1-2 minutes. Keep the watch connected.")
                    vm.scanAll("#${scans + 1}")
                },
                label = { Text("Scan (${scans} done)") },
            )
            AssistChip(onClick = vm::clearTraffic, label = { Text("Clear") })
            AssistChip(
                onClick = {
                    val text = frames.reversed().joinToString("\n") { "${fmt.format(Date(it.timeMillis))} ${it.direction} ${it.characteristic} ${it.hex}" }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Open GBD traffic", text))
                    toast("Copied ${frames.size} frames")
                },
                label = { Text("Copy log") },
            )
        }

        Text("Alert byte probe: listen for beep / vibrate / both / nothing", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x08, 0x10, 0x20, 0x40, 0x80, 0xFF).forEach { v ->
                AssistChip(onClick = { if (!vm.sendAlertProbe(v)) toast("Not connected") }, label = { Text("%02X".format(v)) })
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(GetSetMode.GET, GetSetMode.SET, GetSetMode.NOTIFY).forEach { m ->
                FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.name) })
            }
        }
        OutlinedTextField(
            value = hex,
            onValueChange = { hex = it },
            label = { Text("Hex bytes") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = {
                androidx.compose.material3.TextButton(onClick = {
                    if (watch.phase != Phase.Connected) toast("Not connected")
                    else if (!vm.sendRaw(mode, hex)) toast("Invalid hex")
                }) { Text("Send") }
            },
        )
        Text(
            "GET writes to 26eb002c, SET to 26eb002d, NOTIFY to 26eb0030. SET can change watch settings; " +
                "only send bytes you've seen the watch use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        LazyColumn(Modifier.weight(1f)) {
            items(frames) { f ->
                Text(
                    "${fmt.format(Date(f.timeMillis))} ${if (f.direction == RawTraffic.Direction.TX) "→" else "←"} " +
                        "${f.characteristic.toString().substring(4, 8)}  ${f.hex}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (f.direction == RawTraffic.Direction.TX) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}
