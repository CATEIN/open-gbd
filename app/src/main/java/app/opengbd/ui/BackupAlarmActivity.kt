package app.opengbd.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.opengbd.OpenGbdApp
import app.opengbd.ui.theme.OpenGbdTheme
import java.lang.ref.WeakReference
import java.text.DateFormat
import java.util.Date

/** Shown over the lock screen while the backup alarm rings. */
class BackupAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        current = WeakReference(this)
        // No white flash before the content draws.
        window.decorView.setBackgroundColor(android.graphics.Color.BLACK)
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        setContent {
            // Black with dim text and buttons, so it's easy on the eyes in the dark.
            OpenGbdTheme {
                Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Dim) {
                    Column(
                        Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(time, style = MaterialTheme.typography.displayLarge, fontFamily = FontFamily.Monospace)
                        Text("Backup alarm", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(48.dp))
                        Button(
                            onClick = { OpenGbdApp.graph.backupAlarm.stop() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF262626), contentColor = Dim),
                            modifier = Modifier.fillMaxWidth().height(72.dp),
                        ) { Text("Stop", style = MaterialTheme.typography.titleLarge) }
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(
                            onClick = { OpenGbdApp.graph.backupAlarm.snooze() },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Dim),
                            border = BorderStroke(1.dp, Color(0xFF404040)),
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                        ) { Text("Snooze 5 min") }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    companion object {
        private var current: WeakReference<BackupAlarmActivity>? = null
        private val Dim = Color(0xFFB0B0B0)

        fun finishAll() {
            current?.get()?.let { it.runOnUiThread { it.finish() } }
        }
    }
}
