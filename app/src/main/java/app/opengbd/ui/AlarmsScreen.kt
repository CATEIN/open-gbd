package app.opengbd.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.watch.AlarmDays
import app.opengbd.watch.Gbd200Protocol.Alarm
import app.opengbd.watch.Gbd200Protocol.AlarmMode
import app.opengbd.watch.Phase
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.WeekFields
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
                if (app.alarmSchedules.isNotEmpty()) {
                    Text(
                        "Your watch can't choose days itself, so Open GBD turns those alarms on and off " +
                            "for you. If the watch doesn't connect between two rings, an alarm can ring " +
                            "or stay silent on the wrong day.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                        is24h = is24h,
                        enabled = connected,
                        onEditTime = { editing = i },
                        onMode = { vm.setAlarm(i, alarm.copy(mode = it), days) },
                        onDays = { vm.setAlarm(i, alarm, it) },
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
    is24h: Boolean,
    enabled: Boolean,
    onEditTime: () -> Unit,
    onMode: (AlarmMode) -> Unit,
    onDays: (Set<Int>) -> Unit,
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
            DayPicker(days, enabled, onDays)
            Text(
                daysSummary(alarm, days),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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

/** Seven round day toggles, in the order of the phone's week. At least one always stays on. */
@Composable
private fun DayPicker(days: Set<Int>, enabled: Boolean, onDays: (Set<Int>) -> Unit) {
    val locale = Locale.getDefault()
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        weekOrder(locale).forEach { day ->
            val on = day.value in days
            val fullName = day.getDisplayName(TextStyle.FULL, locale)
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (on) colors.primary else colors.surfaceContainerHighest)
                    .toggleable(
                        value = on,
                        enabled = enabled && !(on && days.size == 1),
                        role = Role.Checkbox,
                        onValueChange = { onDays(if (it) days + day.value else days - day.value) },
                    )
                    .semantics { contentDescription = fullName },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    day.getDisplayName(TextStyle.NARROW, locale),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                )
            }
        }
    }
}

private fun weekOrder(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return List(7) { first.plus(it.toLong()) }
}

private fun daysSummary(alarm: Alarm, days: Set<Int>): String {
    if (days == AlarmDays.EVERY_DAY) return "Every day"
    val locale = Locale.getDefault()
    val short = { d: DayOfWeek -> d.getDisplayName(TextStyle.SHORT, locale) }
    val list = weekOrder(locale).filter { it.value in days }.joinToString(", ", transform = short)
    if (alarm.mode == AlarmMode.Off) return list
    val next = AlarmDays.nextRing(alarm, days, LocalDateTime.now()) ?: return list
    return "$list · next ${short(next.dayOfWeek)}"
}

private fun formatAlarmTime(hour: Int, minute: Int, is24h: Boolean): String =
    if (is24h) "%02d:%02d".format(hour, minute)
    else "%d:%02d %s".format(if (hour % 12 == 0) 12 else hour % 12, minute, if (hour < 12) "AM" else "PM")
