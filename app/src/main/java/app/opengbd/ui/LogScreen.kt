package app.opengbd.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Date

/** What happened to recent notifications, and why. Useful for tuning the per-app rules. */
@Composable
fun LogScreen(vm: MainViewModel, onOpenApp: (String) -> Unit) {
    val entries by vm.log.collectAsState()
    val timeFormat = DateFormat.getTimeFormat(LocalContext.current)

    if (entries.isEmpty()) {
        Text("No notifications yet. They'll appear here as they arrive.", Modifier.padding(16.dp))
        return
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${entries.size} recent", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = vm::clearLog) { Text("Clear") }
            }
        }
        items(entries) { e ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.appName, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(timeFormat.format(Date(e.time)), style = MaterialTheme.typography.bodySmall)
                }
                if (e.title.isNotBlank()) Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.text.isNotBlank()) {
                    Text(e.text, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                val sent = e.decision.send && !e.notDelivered
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            e.decision.send && e.notDelivered -> "Not delivered: watch not connected"
                            else -> e.decision.reason.label
                        },
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { onOpenApp(e.packageName) }) { Text("App settings") }
                }
            }
            HorizontalDivider()
        }
    }
}
