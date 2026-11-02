package app.opengbd

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.opengbd.notifications.NotificationForwarder
import app.opengbd.ui.AlarmsScreen
import app.opengbd.ui.AppDetailScreen
import app.opengbd.ui.DebugScreen
import app.opengbd.ui.LogScreen
import app.opengbd.ui.MainViewModel
import app.opengbd.ui.NotificationsScreen
import app.opengbd.ui.Pairing
import app.opengbd.ui.WatchScreen
import app.opengbd.ui.theme.OpenGbdTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    private val pairingLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val device = Pairing.parseResult(result.data)
        if (result.resultCode == RESULT_OK && device != null) {
            vm.onWatchPaired(device.first, device.second)
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.all { it }) vm.ensureServiceRunning()
        else Toast.makeText(this, "Bluetooth permission is needed to talk to the watch", Toast.LENGTH_LONG).show()
    }

    private val runtimePermissions = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun missingPermissions() =
        runtimePermissions.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

    private fun pair() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        Pairing.start(
            this,
            onChooser = { pairingLauncher.launch(IntentSenderRequest.Builder(it).build()) },
            onError = { Toast.makeText(this, it, Toast.LENGTH_LONG).show() },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val missing = missingPermissions()
        if (missing.isEmpty()) vm.ensureServiceRunning() else permissionLauncher.launch(missing.toTypedArray())

        setContent {
            OpenGbdTheme {
                val nav = rememberNavController()
                val entry by nav.currentBackStackEntryAsState()
                val route = entry?.destination?.route ?: "watch"
                val topLevel = route in setOf("watch", "alarms", "notifications", "log")

                var listenerEnabled by androidx.compose.runtime.remember { mutableStateOf(NotificationForwarder.isEnabled(this)) }
                LifecycleResumeEffect(Unit) {
                    listenerEnabled = NotificationForwarder.isEnabled(this@MainActivity)
                    onPauseOrDispose {}
                }

                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    when {
                                        route == "watch" -> "Open GBD"
                                        route == "alarms" -> "Alarms"
                                        route == "notifications" -> "Notifications"
                                        route == "log" -> "Activity"
                                        route == "debug" -> "Debug console"
                                        route.startsWith("app/") -> entry?.arguments?.getString("pkg")?.let(vm::labelFor) ?: ""
                                        else -> ""
                                    },
                                )
                            },
                            navigationIcon = {
                                if (!topLevel) {
                                    IconButton(onClick = { nav.popBackStack() }) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                                    }
                                }
                            },
                        )
                    },
                    bottomBar = {
                        if (topLevel) {
                            NavigationBar {
                                listOf(
                                    Triple("watch", "Watch", Icons.Default.Watch),
                                    Triple("alarms", "Alarms", Icons.Default.Alarm),
                                    Triple("notifications", "Notifications", Icons.Default.Notifications),
                                    Triple("log", "Activity", Icons.AutoMirrored.Filled.List),
                                ).forEach { (dest, label, icon) ->
                                    NavigationBarItem(
                                        selected = route == dest,
                                        onClick = {
                                            nav.navigate(dest) {
                                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        },
                                        icon = { Icon(icon, null) },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }
                    },
                ) { padding ->
                    NavHost(nav, startDestination = "watch", modifier = Modifier.padding(padding)) {
                        composable("watch") {
                            WatchScreen(
                                vm = vm,
                                onPair = ::pair,
                                onOpenDebug = { nav.navigate("debug") },
                                listenerEnabled = listenerEnabled,
                                onEnableListener = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                },
                            )
                        }
                        composable("alarms") { AlarmsScreen(vm) }
                        composable("notifications") { NotificationsScreen(vm) { nav.navigate("app/$it") } }
                        composable("log") { LogScreen(vm) { nav.navigate("app/$it") } }
                        composable("debug") { DebugScreen(vm) }
                        composable("app/{pkg}") { e -> AppDetailScreen(vm, e.arguments?.getString("pkg").orEmpty()) }
                    }
                }
            }
        }
    }
}
