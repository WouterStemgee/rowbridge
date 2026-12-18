package dev.rowbridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.ParcelUuid

/**
 * Reads a standard Bluetooth heart rate strap (service 0x180D). Straps such as the Wahoo TICKR
 * accept several connections, so MyWhoosh can stay connected to it as well. Runs on [handler].
 */
@SuppressLint("MissingPermission") // BridgeService only starts once the Bluetooth permissions are granted
class HeartRateLink(
    private val context: Context,
    private val handler: Handler,
    /** [link] is null for messages that don't change the connection state. */
    private val onStatus: (link: StrapLink?, name: String?, message: String) -> Unit,
    private val onHeartRate: (Int) -> Unit,
    private val onDebug: (String) -> Unit = {},
) {
    private val seenNames = mutableSetOf<String>()
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var gatt: BluetoothGatt? = null
    private var running = false
    private var scanning = false

    fun start() {
        running = true
        startScan()
    }

    fun stop() {
        running = false
        stopScan()
        listOf(rescan, notFound).forEach(handler::removeCallbacks)
        gatt?.close()
        gatt = null
    }

    private fun startScan() {
        val scanner = adapter.bluetoothLeScanner // null while Bluetooth is off
        if (scanner == null) {
            onStatus(StrapLink.SEARCHING, null, "Bluetooth is off. Turn it on to find the heart rate strap.")
            handler.postDelayed(rescan, RECONNECT_DELAY_MS)
            return
        }
        onStatus(StrapLink.SEARCHING, null, "Looking for the heart rate strap. Wear it (moist contacts) so it wakes up.")
        // No service filter: while a strap is connected elsewhere it may leave the heart rate service
        // out of its advertisement, so it is also recognised by name.
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)
        scanning = true
        handler.postDelayed(notFound, NOT_FOUND_AFTER_MS)
    }

    private fun stopScan() {
        if (scanning) adapter.bluetoothLeScanner?.stopScan(scanCallback)
        scanning = false
        handler.removeCallbacks(notFound)
    }

    private fun connect(device: BluetoothDevice, name: String) {
        if (gatt != null || !running) return
        stopScan()
        onStatus(StrapLink.CONNECTING, name, "Connecting to $name …")
        gatt = device.connectGatt(
            context, false, gattCallback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
    }

    private val notFound = Runnable {
        onStatus(null, null, "No heart rate strap found yet. Check it is worn; if it still doesn't show, disconnect it in MyWhoosh for the calibration.")
    }

    private val rescan = Runnable { if (running) startScan() }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name
            val advertisesHeartRate = result.scanRecord?.serviceUuids?.contains(ParcelUuid(SERVICE)) == true
            if (name != null && seenNames.add(name)) handler.post { onDebug("nearby: $name (heart rate service: $advertisesHeartRate)") }
            if (advertisesHeartRate || looksLikeAStrap(name)) handler.post { connect(result.device, name ?: "heart rate strap") }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post { onStatus(null, null, "Heart rate scan failed (error $errorCode)") }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> connection.discoverServices()
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connection.close()
                    if (gatt == connection) gatt = null
                    if (running) {
                        onStatus(StrapLink.SEARCHING, null, "Heart rate strap lost. Looking for it again…")
                        handler.postDelayed(rescan, RECONNECT_DELAY_MS)
                    }
                }
            }
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            val measurement = connection.getService(SERVICE)?.getCharacteristic(MEASUREMENT)
            if (measurement == null) {
                connection.disconnect()
                return
            }
            connection.setCharacteristicNotification(measurement, true)
            connection.writeDescriptor(
                measurement.getDescriptor(Ftms.CLIENT_CONFIG), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
            )
        }

        override fun onDescriptorWrite(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            onStatus(StrapLink.CONNECTED, connection.device.name, "Heart rate strap connected (${connection.device.name ?: "strap"})")
        }

        override fun onCharacteristicChanged(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
        ) {
            parseMeasurement(value)?.takeIf { it > 0 }?.let(onHeartRate)
        }
    }

    companion object {
        val SERVICE = Ftms.sigUuid(0x180D)
        val MEASUREMENT = Ftms.sigUuid(0x2A37)
        private const val RECONNECT_DELAY_MS = 2_000L
        private const val NOT_FOUND_AFTER_MS = 30_000L

        private val STRAP_NAMES = Regex("TICKR|HRM|POLAR H|H10|H9|HEART|COOSPO|MAGENE", RegexOption.IGNORE_CASE)

        fun looksLikeAStrap(name: String?): Boolean = name != null && STRAP_NAMES.containsMatchIn(name)

        /** Heart Rate Measurement: flags bit 0 says whether the rate is one byte or two (little endian). */
        fun parseMeasurement(value: ByteArray): Int? {
            if (value.size < 2) return null
            val twoBytes = value[0].toInt() and 0x01 != 0
            return when {
                !twoBytes -> value[1].toInt() and 0xFF
                value.size >= 3 -> (value[1].toInt() and 0xFF) or ((value[2].toInt() and 0xFF) shl 8)
                else -> null
            }
        }
    }
}
