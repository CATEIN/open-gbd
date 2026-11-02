package app.opengbd.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import app.opengbd.watch.Phase

/** The watch's four alarms. Each change is written to the watch straight away. */
@Composable
fun AlarmsScreen(vm: MainViewModel) {
    val watch by vm.watch.collectAsState()
    val app by vm.appState.collectAsState()
    val alarms = watch.alarms
    val connected = watch.phase == Phase.Connected
    var editing by remember { mutableStateOf<Int?>(null) }
    // Show times the way the watch does.
    val is24h = watch.settings?.is24h ?: DateFormat.is24HourFormat(LocalContext.current)

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionCard("Alarm alert") {
            RadioGroup(
                listOf(AlertMode.Vibrate, AlertMode.Beep, AlertMode.BeepAndVibrate),
                app.alarmAlert,
                { it.label },
            ) { vm.setAlarmAlert(it) }
            Text(
                "Applies to all alarms. Keep the watch's BEEP and VIBRATION notification settings on USER.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when {
            alarms == null && !connected -> Text("Connect the watch to see its alarms.")
            alarms == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Couldn't read alarms from the watch.", Modifier.weight(1f))
                TextButton(onClick = { vm.refreshAlarms() }) { Text("Retry") }
            }
            else -> {
                if (!connected) {
                    Text(
                        "Watch not connected. These are the alarms it had when last connected.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                alarms.forEachIndexed { i, alarm ->
                    AlarmCard(
                        number = i + 1,
                        alarm = alarm,
                        is24h = is24h,
                        enabled = connected,
                        onEditTime = { editing = i },
                        onMode = { vm.setAlarm(i, alarm.copy(mode = it)) },
                    )
                }
            }
        }
    }

    editing?.let { i ->
        val alarm = alarms?.getOrNull(i) ?: return@let
        TimeDialog(
            initialMinute = alarm.hour * 60 + alarm.minute,
            onDismiss = { editing = null },
            onConfirm = { m ->
                // Picking a time for an alarm that's off turns it on, as on most alarm clocks.
                val mode = if (alarm.mode == AlarmMode.Off) AlarmMode.On else alarm.mode
                vm.setAlarm(i, Alarm(m / 60, m % 60, mode))
                editing = null
            },
        )
    }
}

@Composable
private fun AlarmCard(
    number: Int,
    alarm: Alarm,
    is24h: Boolean,
    enabled: Boolean,
    onEditTime: () -> Unit,
    onMode: (AlarmMode) -> Unit,
) {
    SectionCard("Alarm $number") {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                formatAlarmTime(alarm.hour, alarm.minute, is24h),
                style = MaterialTheme.typography.displaySmall,
                fontFamily = FontFamily.Monospace,
                color = if (alarm.mode == AlarmMode.Off) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled, onClick = onEditTime),
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                AlarmMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = alarm.mode == mode,
                        onClick = { onMode(mode) },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(i, AlarmMode.entries.size),
                        label = { Text(mode.label) },
                    )
                }
            }
        }
    }
}

private fun formatAlarmTime(hour: Int, minute: Int, is24h: Boolean): String =
    if (is24h) "%02d:%02d".format(hour, minute)
    else "%d:%02d %s".format(if (hour % 12 == 0) 12 else hour % 12, minute, if (hour < 12) "AM" else "PM")
