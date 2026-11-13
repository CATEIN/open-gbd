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
import app.opengbd.watch.AlarmDays
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import app.opengbd.watch.Phase
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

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
                val ringing = AlarmDays.ringingSlots(alarms, app.alarmSchedules)
                val mixedAlerts = ringing.map(app::alertForAlarm).distinct().size > 1
                if (app.alarmSchedules.isNotEmpty() || mixedAlerts) {
                    Text(
                        "Your watch can't set days or a separate alert for each alarm itself, so Open GBD " +
                            "changes them between rings. If the watch doesn't connect between two rings, " +
                            "an alarm can go off on the wrong day or with the wrong alert.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (app.backupAlarms.isNotEmpty() && !vm.canShowFullScreenAlarm()) {
                    val context = LocalContext.current
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Backup alarms can't show over the lock screen until you allow it.",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = {
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                    android.net.Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }) { Text("Allow") }
                    }
                }
                alarms.forEachIndexed { i, onWatch ->
                    val schedule = app.alarmSchedules[i]
                    // On a skipped day the watch holds Off; show what the user chose instead.
                    val alarm = onWatch.copy(mode = schedule?.wanted ?: onWatch.mode)
                    val days = schedule?.days ?: AlarmDays.EVERY_DAY
                    AlarmCard(
                        number = i + 1,
                        alarm = alarm,
                        days = days,
                        alert = app.alertForAlarm(i),
                        is24h = is24h,
                        enabled = connected,
                        onEditTime = { editing = i },
                        onMode = { vm.setAlarm(i, alarm.copy(mode = it), days) },
                        onDays = { vm.setAlarm(i, alarm, it) },
                        onAlert = { vm.setAlarmAlert(i, it) },
                        backupMinutes = app.backupAlarms[i] ?: 0,
                        onBackup = { vm.setBackupAlarm(i, it) },
                    )
                }
            }
        }
    }

    editing?.let { i ->
        val alarm = alarms?.getOrNull(i) ?: return@let
        val schedule = app.alarmSchedules[i]
        val chosen = schedule?.wanted ?: alarm.mode
        TimeDialog(
            initialMinute = alarm.hour * 60 + alarm.minute,
            onDismiss = { editing = null },
            onConfirm = { m ->
                // Picking a time for an alarm that's off turns it on, as on most alarm clocks.
                val mode = if (chosen == AlarmMode.Off) AlarmMode.On else chosen
                vm.setAlarm(i, Alarm(m / 60, m % 60, mode), schedule?.days ?: AlarmDays.EVERY_DAY)
                editing = null
            },
        )
    }
}

@Composable
private fun AlarmCard(
    number: Int,
    alarm: Alarm,
    days: Set<Int>,
    alert: AlertMode,
    is24h: Boolean,
    enabled: Boolean,
    onEditTime: () -> Unit,
    onMode: (AlarmMode) -> Unit,
    onDays: (Set<Int>) -> Unit,
    onAlert: (AlertMode) -> Unit,
    backupMinutes: Int,
    onBackup: (Int) -> Unit,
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
            if (alarm.mode != AlarmMode.Off) {
                DayPicker(days, enabled, onDays = onDays)
                Text(
                    daysSummary(alarm, days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AlertSegments(listOf(AlertMode.Vibrate, AlertMode.Beep, AlertMode.BeepAndVibrate), alert, enabled, onAlert)
                Text("Phone backup", style = MaterialTheme.typography.labelLarge)
                val options = listOf(0 to "Off", 2 to "2 min", 5 to "5 min", 10 to "10 min", 15 to "15 min")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { i, (minutes, label) ->
                        SegmentedButton(
                            selected = backupMinutes == minutes,
                            onClick = { onBackup(minutes) },
                            shape = SegmentedButtonDefaults.itemShape(i, options.size),
                            icon = {},
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
                if (backupMinutes > 0) {
                    Text(
                        "The phone rings $backupMinutes min after the watch, unless you unlock it first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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

private fun daysSummary(alarm: Alarm, days: Set<Int>): String {
    if (days == AlarmDays.EVERY_DAY) return "Every day"
    val list = formatDays(days)
    if (alarm.mode == AlarmMode.Off) return list
    val next = AlarmDays.nextRing(alarm, days, LocalDateTime.now()) ?: return list
    return "$list · next ${next.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())}"
}

private fun formatAlarmTime(hour: Int, minute: Int, is24h: Boolean): String =
    if (is24h) "%02d:%02d".format(hour, minute)
    else "%d:%02d %s".format(if (hour % 12 == 0) 12 else hour % 12, minute, if (hour < 12) "AM" else "PM")
