package app.opengbd.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.data.AlertWindow
import app.opengbd.data.SettingsStore
import app.opengbd.data.WatchCategory
import app.opengbd.watch.AlarmDays

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppDetailScreen(vm: MainViewModel, packageName: String) {
    val state by vm.appState.collectAsState()
    val rule = state.apps[packageName] ?: SettingsStore.newRule(packageName, state.notifications)
    val context = LocalContext.current
    var keyword by rememberSaveable { mutableStateOf("") }
    var editingWindow by remember { mutableStateOf<Pair<Int, Boolean>?>(null) } // index, isStart

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(packageName, color = MaterialTheme.colorScheme.onSurfaceVariant)

        SectionCard("Mute") {
            SwitchRow("Always muted", rule.mutedDays == AlarmDays.EVERY_DAY, { on ->
                vm.updateApp(packageName) { it.copy(mutedDays = if (on) AlarmDays.EVERY_DAY else emptySet()) }
            })
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Or choose the days it's muted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DayPicker(rule.mutedDays, allowNone = true) { days -> vm.updateApp(packageName) { it.copy(mutedDays = days) } }
            }
        }

        SectionCard(if (rule.alertWindows.isEmpty()) "On arrival" else "On arrival, at other times") {
            val defaultLabel = "Use default (" + state.notifications.defaultAlert.label.substringBefore(" (").lowercase() + ")"
            RadioGroup(AlertMode.entries, rule.alert, { if (it == AlertMode.Default) defaultLabel else it.label }) { a ->
                vm.updateApp(packageName) { it.copy(alert = a) }
            }
        }

        SectionCard("Alert by time") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Alert differently at certain times. If two overlap, the first one is used. " +
                        "The same start and end means all day. Quiet hours still apply.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rule.alertWindows.forEachIndexed { i, window ->
                    if (i > 0) HorizontalDivider()
                    val update = { transform: (AlertWindow) -> AlertWindow ->
                        vm.updateApp(packageName) { r ->
                            r.copy(alertWindows = r.alertWindows.mapIndexed { n, w -> if (n == i) transform(w) else w })
                        }
                        Unit
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { editingWindow = i to true }) { Text(formatMinutes(window.startMinute)) }
                        Text("to")
                        TextButton(onClick = { editingWindow = i to false }) { Text(formatMinutes(window.endMinute)) }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = {
                            vm.updateApp(packageName) { r -> r.copy(alertWindows = r.alertWindows.filterIndexed { n, _ -> n != i }) }
                        }) { Icon(Icons.Default.Close, "Remove this time") }
                    }
                    DayPicker(window.days) { days -> update { it.copy(days = days) } }
                    AlertSegments(
                        listOf(AlertMode.Vibrate, AlertMode.Beep, AlertMode.BeepAndVibrate, AlertMode.Silent),
                        window.alert,
                    ) { alert -> update { it.copy(alert = alert) } }
                }
                TextButton(onClick = { vm.updateApp(packageName) { it.copy(alertWindows = it.alertWindows + AlertWindow()) } }) {
                    Text("Add a time")
                }
            }
        }

        SectionCard("Cooldown") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "After an alert, later notifications from this app still reach the watch, but silently, " +
                        "until the time is up.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val options = listOf(0 to "Off", 60 to "1 min", 300 to "5 min", 900 to "15 min", 1800 to "30 min")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { i, (seconds, label) ->
                        SegmentedButton(
                            selected = rule.cooldownSeconds == seconds,
                            onClick = { vm.updateApp(packageName) { it.copy(cooldownSeconds = seconds) } },
                            shape = SegmentedButtonDefaults.itemShape(i, options.size),
                            icon = {},
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
            }
        }

        SectionCard("Icon on watch") {
            CategoryPicker(rule.category) { c -> vm.updateApp(packageName) { it.copy(category = c) } }
        }

        SectionCard("Blocked words") {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notifications containing any of these in the title or text are not sent.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(keyword, { keyword = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Add a word") })
                    TextButton(
                        onClick = {
                            val kw = keyword.trim()
                            if (kw.isNotEmpty()) vm.updateApp(packageName) { it.copy(blockedKeywords = (it.blockedKeywords + kw).distinct()) }
                            keyword = ""
                        },
                    ) { Text("Add") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rule.blockedKeywords.forEach { kw ->
                        InputChip(
                            selected = false,
                            onClick = { vm.updateApp(packageName) { it.copy(blockedKeywords = it.blockedKeywords - kw) } },
                            label = { Text(kw) },
                            trailingIcon = { Icon(Icons.Default.Close, "Remove") },
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val ok = vm.sendTestForApp(packageName)
                Toast.makeText(context, if (ok) "Sent" else "Watch not connected", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Send test notification") }
    }

    editingWindow?.let { (index, isStart) ->
        val window = rule.alertWindows.getOrNull(index) ?: return@let
        TimeDialog(
            initialMinute = if (isStart) window.startMinute else window.endMinute,
            onDismiss = { editingWindow = null },
            onConfirm = { minute ->
                vm.updateApp(packageName) { r ->
                    r.copy(
                        alertWindows = r.alertWindows.mapIndexed { n, w ->
                            when {
                                n != index -> w
                                isStart -> w.copy(startMinute = minute)
                                else -> w.copy(endMinute = minute)
                            }
                        },
                    )
                }
                editingWindow = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryPicker(selected: WatchCategory?, onSelect: (WatchCategory?) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        OutlinedTextField(
            value = selected?.label ?: "Automatic",
            onValueChange = {},
            readOnly = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text("Automatic") }, onClick = { onSelect(null); expanded = false })
            WatchCategory.entries.forEach { c ->
                DropdownMenuItem(text = { Text(c.label) }, onClick = { onSelect(c); expanded = false })
            }
        }
    }
}
