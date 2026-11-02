package app.opengbd.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.opengbd.data.AlertMode
import app.opengbd.data.MuteState
import app.opengbd.data.SettingsStore
import app.opengbd.data.WatchCategory

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppDetailScreen(vm: MainViewModel, packageName: String) {
    val state by vm.appState.collectAsState()
    val rule = state.apps[packageName] ?: SettingsStore.newRule(packageName, state.notifications)
    val context = LocalContext.current
    var keyword by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(packageName, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)

        SectionCard("Mute") {
            RadioGroup(MuteState.entries, rule.muteState, { it.label }) { m -> vm.updateApp(packageName) { it.copy(muteState = m) } }
        }

        SectionCard("On arrival") {
            val defaultLabel = "Use default (" + state.notifications.defaultAlert.label.substringBefore(" (").lowercase() + ")"
            RadioGroup(AlertMode.entries, rule.alert, { if (it == AlertMode.Default) defaultLabel else it.label }) { a ->
                vm.updateApp(packageName) { it.copy(alert = a) }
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
