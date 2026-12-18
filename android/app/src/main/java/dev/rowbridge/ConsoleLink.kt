package dev.rowbridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler

/**
 * Bluetooth link to the Domyos console, with the phone as the central. Runs QZ's start-up
 * sequence, then polls every 300 ms with at most one write in flight. Everything runs on
 * [handler]'s thread: GATT callbacks are delivered there, scan results are posted there.
 */
@SuppressLint("MissingPermission") // BridgeService only starts once the Bluetooth permissions are granted
class ConsoleLink(
    private val context: Context,
    private val handler: Handler,
    private val listener: Listener,
) {
    interface Listener {
        /** [link] is null for messages that don't change the connection state. */
        fun onConsoleStatus(link: RowerLink?, message: String)
        fun onConsoleConnected()
        fun onConsoleFrame(frame: ByteArray)
    }

    private val adapter: BluetoothAdapter = context.getSystemService(BluetoothManager::class.java).adapter
    private val assembler = FrameAssembler()
    private val pending = ArrayDeque<Command>()
    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var inFlight: Command? = null
    private var writeAcknowledged = false
    private var replyReceived = false
    private var running = false
    private var scanning = false
    private var lastFrameAtMs = 0L
    /** The rower being connected to or last connected to, as it advertises itself. */
    var deviceName: String? = null
        private set
    private var everConnected = false // after the first connection, a lost rower is asleep, not missing

    fun start() {
        running = true
        startScan()
    }

    fun stop() {
        running = false
        stopScan()
        listOf(poll, replyTimeout, rescan).forEach(handler::removeCallbacks)
        gatt?.close()
        gatt = null
    }

    fun startWorkout() = send(DomyosProtocol.START_WORKOUT)

    fun stopWorkout() = send(DomyosProtocol.STOP_WORKOUT)

    fun setResistance(level: Int) = send(DomyosProtocol.setResistance(level))

    /** Queue extra commands, such as the once-a-second display update; they go out between polls. */
    fun send(commands: List<Command>) {
        if (gatt == null || writeCharacteristic == null) return
        pending.addAll(commands)
        sendNext()
    }

    private fun startScan() {
        val scanner = adapter.bluetoothLeScanner // null while Bluetooth is off
        if (scanner == null) {
            listener.onConsoleStatus(RowerLink.SEARCHING, "Bluetooth is off. Turn it on to find the rower.")
            handler.postDelayed(rescan, BLUETOOTH_OFF_RETRY_MS)
            return
        }
        if (everConnected) listener.onConsoleStatus(RowerLink.ASLEEP, "Waiting for the rower to wake up")
        else listener.onConsoleStatus(RowerLink.SEARCHING, "Looking for the rower. Row, and turn the console's Bluetooth on.")
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, scanCallback)
        scanning = true
    }

    private fun stopScan() {
        if (scanning) adapter.bluetoothLeScanner?.stopScan(scanCallback)
        scanning = false
    }

    private fun connect(device: BluetoothDevice, name: String) {
        if (gatt != null || !running) return
        stopScan()
        deviceName = name
        listener.onConsoleStatus(RowerLink.CONNECTING, "Connecting to $name …")
        gatt = device.connectGatt(
            context, false, gattCallback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
    }

    private fun sendNext() {
        if (inFlight != null) return
        val command = pending.removeFirstOrNull() ?: return
        val connection = gatt ?: return
        val characteristic = writeCharacteristic ?: return
        inFlight = command
        writeAcknowledged = false
        replyReceived = false
        val result = connection.writeCharacteristic(
            characteristic, command.bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        )
        if (result != BluetoothStatusCodes.SUCCESS) inFlight = null // the next poll tries again
    }

    private fun completeCommand() {
        inFlight = null
        sendNext()
    }

    private fun onDisconnected(connection: BluetoothGatt) {
        listOf(poll, replyTimeout).forEach(handler::removeCallbacks)
        pending.clear()
        inFlight = null
        connection.close()
        if (gatt == connection) gatt = null
        listener.onConsoleStatus(RowerLink.ASLEEP, "Rower asleep or out of reach. Waiting for it: just start rowing.")
        if (running) handler.postDelayed(rescan, RECONNECT_DELAY_MS)
    }

    /** A link that is still up but no longer answers is dropped, so the normal reconnect takes over. */
    private fun consoleWentSilent(): Boolean {
        if (System.currentTimeMillis() - lastFrameAtMs < SILENCE_LIMIT_MS) return false
        listener.onConsoleStatus(null, "The rower stopped answering. Reconnecting…")
        gatt?.disconnect()
        return true
    }

    private val replyTimeout = Runnable { completeCommand() } // QZ also carries on after a missed reply

    private val rescan = Runnable { if (running) startScan() }

    private val poll: Runnable = object : Runnable {
        override fun run() {
            if (consoleWentSilent()) return
            if (pending.isEmpty() && inFlight == null) {
                pending.add(Command(DomyosProtocol.POLL, waitForReply = true))
                sendNext()
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: result.device.name ?: return
            if (name.uppercase().startsWith(DomyosProtocol.NAME_PREFIX)) handler.post { connect(result.device, name) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post { listener.onConsoleStatus(null, "Bluetooth scan failed (error $errorCode)") }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> connection.requestMtu(DESIRED_MTU) // 26-byte frames in one piece
                BluetoothProfile.STATE_DISCONNECTED -> onDisconnected(connection)
            }
        }

        override fun onMtuChanged(connection: BluetoothGatt, mtu: Int, status: Int) {
            connection.discoverServices()
        }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) {
            val service = connection.getService(DomyosProtocol.SERVICE)
            val notify = service?.getCharacteristic(DomyosProtocol.NOTIFY_CHAR)
            writeCharacteristic = service?.getCharacteristic(DomyosProtocol.WRITE_CHAR)
            if (notify == null || writeCharacteristic == null) {
                listener.onConsoleStatus(null, "This rower does not speak the Domyos protocol")
                connection.disconnect()
                return
            }
            connection.setCharacteristicNotification(notify, true)
            connection.writeDescriptor(
                notify.getDescriptor(Ftms.CLIENT_CONFIG), BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE,
            )
        }

        override fun onDescriptorWrite(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            everConnected = true
            listener.onConsoleStatus(RowerLink.CONNECTED, "Connected to ${deviceName ?: "the rower"}")
            listener.onConsoleConnected()
            lastFrameAtMs = System.currentTimeMillis()
            pending.addAll(DomyosProtocol.INIT_WRITES)
            sendNext()
            handler.postDelayed(poll, POLL_INTERVAL_MS)
        }

        override fun onCharacteristicWrite(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int,
        ) {
            writeAcknowledged = true
            if (inFlight?.waitForReply == true && !replyReceived) {
                handler.postDelayed(replyTimeout, REPLY_TIMEOUT_MS)
            } else {
                completeCommand()
            }
        }

        override fun onCharacteristicChanged(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
        ) {
            assembler.feed(value)?.let { frame ->
                lastFrameAtMs = System.currentTimeMillis()
                listener.onConsoleFrame(frame)
            }
            replyReceived = true
            if (inFlight?.waitForReply == true && writeAcknowledged) {
                handler.removeCallbacks(replyTimeout)
                completeCommand()
            }
        }
    }

    private companion object {
        const val DESIRED_MTU = 247
        const val POLL_INTERVAL_MS = 300L
        const val REPLY_TIMEOUT_MS = 300L
        const val RECONNECT_DELAY_MS = 2_000L
        const val SILENCE_LIMIT_MS = 5_000L
        const val BLUETOOTH_OFF_RETRY_MS = 5_000L
    }
}
