package dev.rowbridge

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.rowbridge.ui.AppActions
import dev.rowbridge.ui.RowBridgeApp
import dev.rowbridge.ui.RowBridgeTheme

/** The screen. The work happens in BridgeService, so the bridge keeps running in the background. */
class MainActivity : ComponentActivity(), AppActions {
    private val bluetoothPermissions = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,
    )
    private var bluetoothAllowed by mutableStateOf(false)
    private var bluetoothDenied by mutableStateOf(false)

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothAllowed = hasBluetooth()
        bluetoothDenied = !bluetoothAllowed
        if (bluetoothAllowed) startBridge()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) // the screen is the rowing display
        PowerFactor.load(this)
        bluetoothAllowed = hasBluetooth()
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        setContent {
            RowBridgeTheme {
                RowBridgeApp(bluetoothAllowed, bluetoothDenied, versionName, actions = this)
            }
        }
        // Opening the app is the start signal; the switch at the top ends the session.
        if (bluetoothAllowed && savedInstanceState == null) startBridge()
    }

    override fun onResume() {
        super.onResume()
        bluetoothAllowed = hasBluetooth() // the rider may have allowed it in Settings meanwhile
    }

    private fun hasBluetooth() = bluetoothPermissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun startBridge() {
        if (!BridgeStatus.current.running) BridgeService.start(this)
    }

    override fun stopBridge() {
        BridgeService.stop(this)
    }

    override fun newSession() = BridgeService.send(this, BridgeService.ACTION_NEW_SESSION)
    override fun startCalibration() = BridgeService.send(this, BridgeService.ACTION_CALIBRATE_START)
    override fun stopCalibration() = BridgeService.send(this, BridgeService.ACTION_CALIBRATE_STOP)
    override fun startConsoleWorkout() = BridgeService.send(this, BridgeService.ACTION_START_WORKOUT)
    override fun stopConsoleWorkout() = BridgeService.send(this, BridgeService.ACTION_STOP_WORKOUT)
    override fun setResistance(level: Int) = BridgeService.send(this, BridgeService.ACTION_SET_RESISTANCE, level)

    override fun allowBluetooth() = askPermissions.launch(bluetoothPermissions + Manifest.permission.POST_NOTIFICATIONS)

    override fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    override fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}
