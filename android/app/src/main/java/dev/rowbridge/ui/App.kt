package dev.rowbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Rowing
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.rowbridge.BridgeStatus
import dev.rowbridge.PowerFactor

/** What the screens can ask the app to do. */
interface AppActions {
    fun startBridge()
    fun stopBridge()
    fun newSession()
    fun startCalibration()
    fun stopCalibration()
    fun startConsoleWorkout()
    fun stopConsoleWorkout()
    fun setResistance(level: Int)
    fun allowBluetooth()
    fun openAppSettings()
    fun openUrl(url: String)
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Row("Row", Icons.Outlined.Rowing),
    Power("Power", Icons.Outlined.Bolt),
    Help("Help", Icons.AutoMirrored.Outlined.HelpOutline),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RowBridgeApp(bluetoothAllowed: Boolean, bluetoothDenied: Boolean, versionName: String, actions: AppActions) {
    if (!bluetoothAllowed) {
        BluetoothPermission(bluetoothDenied, actions)
        return
    }
    val state by BridgeStatus.state.collectAsStateWithLifecycle()
    val factors by PowerFactor.settings.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("RowBridge") },
                actions = {
                    Text(
                        if (state.running) "On" else "Off",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.running,
                        onCheckedChange = { on -> if (on) actions.startBridge() else actions.stopBridge() },
                    )
                    Spacer(Modifier.width(12.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry.ordinal,
                        onClick = { tab = entry.ordinal },
                        icon = { Icon(entry.icon, contentDescription = null) },
                        label = { Text(entry.label) },
                    )
                }
            }
        },
    ) { padding ->
        when (Tab.entries[tab]) {
            Tab.Row -> RowScreen(state, padding, actions)
            Tab.Power -> PowerScreen(state, factors, padding, actions)
            Tab.Help -> HelpScreen(state, versionName, padding, actions)
        }
    }
}

@Composable
private fun BluetoothPermission(denied: Boolean, actions: AppActions) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Bluetooth, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text("Welcome to RowBridge", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                "RowBridge reads your Domyos rower over Bluetooth and passes its data on to MyWhoosh or another " +
                    "training app. It needs permission to find, connect to and be found by nearby devices. " +
                    "It does not use your location.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            if (denied) {
                Text(
                    "Bluetooth permission was turned down. Allow \"Nearby devices\" in the app's settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = actions::openAppSettings, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("Open settings")
                }
                TextButton(onClick = actions::allowBluetooth) { Text("Ask again") }
            } else {
                Button(onClick = actions::allowBluetooth, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("Allow Bluetooth")
                }
            }
        }
    }
}
