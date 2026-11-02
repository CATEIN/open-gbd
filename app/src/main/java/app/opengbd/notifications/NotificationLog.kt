package app.opengbd.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LogEntry(
    val time: Long,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val decision: Decision,
    /** Set when the decision was "send" but the watch wasn't connected. */
    val notDelivered: Boolean = false,
)

/** The last notifications the listener saw and what it did with each. In memory only. */
class NotificationLog(private val capacity: Int = 200) {
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun add(entry: LogEntry) = _entries.update { (listOf(entry) + it).take(capacity) }

    fun clear() {
        _entries.value = emptyList()
    }
}
