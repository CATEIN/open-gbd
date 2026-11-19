package app.opengbd.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.data.AppRule
import app.opengbd.watch.AlarmDays

@Composable
fun NotificationsScreen(vm: MainViewModel, onOpenApp: (String) -> Unit) {
    val state by vm.appState.collectAsState()
    val apps by vm.apps.collectAsState()
    val n = state.notifications
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    var showMuted by rememberSaveable { mutableStateOf(false) }
    var editingQuiet by remember { mutableStateOf<Boolean?>(null) } // true = start, false = end

    val filtered = apps.filter { row ->
        (showSystem || !row.app.isSystem || (row.rule?.lastNotified ?: 0L) > 0) &&
            // Searching looks through muted apps too, so one can be found to turn it on.
            (showMuted || query.isNotBlank() || mutedDays(row.rule, n.muteNewApps) != AlarmDays.EVERY_DAY) &&
            (query.isBlank() || row.app.label.contains(query, true) || row.app.packageName.contains(query, true))
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            SectionCard("Forwarding") {
                SwitchRow("Send notifications to the watch", n.forwardingEnabled, { on -> vm.updateNotifications { it.copy(forwardingEnabled = on) } })
                SwitchRow("Mute new apps", n.muteNewApps, { on -> vm.updateNotifications { it.copy(muteNewApps = on) } },
                    "Only apps you turn on will reach the watch")
                SwitchRow("Skip while phone screen is on", n.skipWhenScreenOn, { on -> vm.updateNotifications { it.copy(skipWhenScreenOn = on) } })
                SwitchRow("Skip ongoing notifications", n.skipOngoing, { on -> vm.updateNotifications { it.copy(skipOngoing = on) } },
                    "Music players, downloads, navigation, background status notices…")
                SwitchRow("Show name and message on popup", n.namePreview, { on -> vm.updateNotifications { it.copy(namePreview = on) } },
                    "Who it's from on top and the start of the message below, instead of the app name and who it's from")
                SwitchRow("Clear from watch when dismissed", n.clearOnDismiss, { on -> vm.updateNotifications { it.copy(clearOnDismiss = on) } })
            }
        }
        item {
            SectionCard("Default alert") {
                Text(
                    "For apps set to \"Use default\". Each app can override this.",
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RadioGroup(AlertMode.entries - AlertMode.Default, n.defaultAlert, { it.label }) { m ->
                    vm.updateNotifications { it.copy(defaultAlert = m) }
                }
            }
        }
        item {
            SectionCard("Quiet hours") {
                val q = n.quietHours
                SwitchRow("Enabled", q.enabled, { on -> vm.updateNotifications { it.copy(quietHours = q.copy(enabled = on)) } })
                ClickRow("Start", formatMinutes(q.startMinute)) { editingQuiet = true }
                ClickRow("End", formatMinutes(q.endMinute)) { editingQuiet = false }
                SwitchRow("Send nothing to the watch", q.drop, { on -> vm.updateNotifications { it.copy(quietHours = q.copy(drop = on)) } },
                    if (q.drop) "Notifications stay on the phone during quiet hours"
                    else "Notifications still reach the watch, without beeping or vibrating")
            }
        }
        item {
            Text("Apps", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.size(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("Search apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.size(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = showMuted, onClick = { showMuted = !showMuted }, label = { Text("Show muted apps") })
                FilterChip(selected = showSystem, onClick = { showSystem = !showSystem }, label = { Text("Show system apps") })
            }
        }
        items(filtered, key = { it.app.packageName }) { row ->
            AppRowItem(vm, row, n.defaultAlert, n.muteNewApps) { onOpenApp(row.app.packageName) }
        }
    }

    editingQuiet?.let { isStart ->
        val q = n.quietHours
        TimeDialog(
            initialMinute = if (isStart) q.startMinute else q.endMinute,
            onDismiss = { editingQuiet = null },
            onConfirm = { m ->
                vm.updateNotifications { it.copy(quietHours = if (isStart) q.copy(startMinute = m) else q.copy(endMinute = m)) }
                editingQuiet = null
            },
        )
    }
}

@Composable
private fun AppRowItem(vm: MainViewModel, row: AppRow, defaultAlert: AlertMode, muteNewApps: Boolean, onClick: () -> Unit) {
    val rule = row.rule
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = remember(row.app.packageName) { vm.iconFor(row.app.packageName) }
        Box(Modifier.size(40.dp)) {
            if (icon != null) Image(icon, null, Modifier.size(40.dp))
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.app.label, style = MaterialTheme.typography.bodyLarge)
            Text(statusLine(rule, defaultAlert, muteNewApps), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun mutedDays(rule: AppRule?, muteNewApps: Boolean): Set<Int> =
    rule?.mutedDays ?: if (muteNewApps) AlarmDays.EVERY_DAY else emptySet()

private fun statusLine(rule: AppRule?, defaultAlert: AlertMode, muteNewApps: Boolean): String {
    val muted = mutedDays(rule, muteNewApps)
    if (muted == AlarmDays.EVERY_DAY) return "Muted"
    val alert = rule?.alert?.takeIf { it != AlertMode.Default } ?: defaultAlert
    return listOfNotNull(
        alert.label.substringBefore(" ("),
        "changes by time".takeIf { !rule?.alertWindows.isNullOrEmpty() },
        "${(rule?.cooldownSeconds ?: 0) / 60} min cooldown".takeIf { (rule?.cooldownSeconds ?: 0) > 0 },
        "muted ${formatDays(muted)}".takeIf { muted.isNotEmpty() },
    ).joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val picker = rememberTimePickerState(initialHour = initialMinute / 60, initialMinute = initialMinute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onConfirm(picker.hour * 60 + picker.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        // Typed entry rather than the dial: the 24-hour dial hides 12-23 on an inner ring.
        text = { TimeInput(state = picker) },
    )
}
