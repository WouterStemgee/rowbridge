package dev.rowbridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattCharacteristic.PERMISSION_READ
import android.bluetooth.BluetoothGattCharacteristic.PERMISSION_WRITE
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_INDICATE
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_NOTIFY
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_READ
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Handler
import android.os.ParcelUuid
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The phone as a standard FTMS rower (the phone acts as the peripheral). Apps such as MyWhoosh
 * pair with it, subscribe to Rower Data and get one notification per console frame.
 * GATT server callbacks arrive on a binder thread; subscriber bookkeeping is thread-safe.
 */
@SuppressLint("MissingPermission") // BridgeService only starts once the Bluetooth permissions are granted
class VirtualRower(
    private val context: Context,
    private val handler: Handler,
    private val onStatus: (String) -> Unit,
    /** Every Control Point write from an app, after it has been answered. */
    private val onControl: (request: ByteArray) -> Unit,
) {
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val feature = BluetoothGattCharacteristic(Ftms.FEATURE, PROPERTY_READ, PERMISSION_READ)
    private val rowerData = subscribable(Ftms.ROWER_DATA, PROPERTY_NOTIFY, permissions = 0)
    private val controlPoint = subscribable(Ftms.CONTROL_POINT, PROPERTY_WRITE or PROPERTY_INDICATE, PERMISSION_WRITE)
    private val machineStatus = subscribable(Ftms.STATUS, PROPERTY_NOTIFY, permissions = 0)
    private val resistanceRange = BluetoothGattCharacteristic(Ftms.RESISTANCE_RANGE, PROPERTY_READ, PERMISSION_READ)
    private val powerRange = BluetoothGattCharacteristic(Ftms.POWER_RANGE, PROPERTY_READ, PERMISSION_READ)
    private val rowerDataSubscribers = CopyOnWriteArraySet<BluetoothDevice>()
    private var server: BluetoothGattServer? = null

    val subscriberCount: Int get() = rowerDataSubscribers.size
    val phoneName: String get() = manager.adapter.name ?: "this phone"
    @Volatile var advertising = false
        private set
    @Volatile var advertisingProblem: String? = null
        private set

    /**
     * Bluetooth expects a peripheral to remember a bonded tablet's subscription across connections:
     * iPadOS reconnects by itself and does not subscribe again. Kept on the phone so it also
     * survives restarts of the bridge.
     */
    private val prefs = context.getSharedPreferences("rowbridge", Context.MODE_PRIVATE)
    private var rememberedSubscribers: Set<String>
        get() = prefs.getStringSet("rower_data_subscribers", emptySet()) ?: emptySet()
        set(value) { prefs.edit().putStringSet("rower_data_subscribers", value).apply() }

    fun start() {
        val ftmsService = BluetoothGattService(Ftms.SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        // New characteristics go last: tablets cache this layout, and the earlier ones keep their handles.
        listOf(feature, rowerData, controlPoint, machineStatus, resistanceRange, powerRange)
            .forEach(ftmsService::addCharacteristic)
        server = manager.openGattServer(context, serverCallback).also { it.addService(ftmsService) }
    }

    fun stop() {
        advertising = false
        manager.adapter.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        server?.close()
        server = null
        rowerDataSubscribers.clear()
    }

    fun publish(rowerDataValue: ByteArray) {
        val gattServer = server ?: return
        rowerDataSubscribers.forEach { gattServer.notifyCharacteristicChanged(it, rowerData, false, rowerDataValue) }
    }

    private fun startAdvertising() {
        val advertiser = manager.adapter.bluetoothLeAdvertiser
            ?: return run {
                advertisingProblem = "This phone can't advertise over Bluetooth"
                onStatus(advertisingProblem!!)
            }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()
        val ftms = ParcelUuid(Ftms.SERVICE)
        val data = AdvertiseData.Builder()
            .addServiceUuid(ftms)
            .addServiceData(ftms, Ftms.ADVERTISED_SERVICE_DATA)
            .build()
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback)
    }

    private fun onSubscriptionChanged(device: BluetoothDevice, characteristic: UUID, enabled: Boolean) {
        if (characteristic != Ftms.ROWER_DATA) return
        if (enabled) rowerDataSubscribers.add(device) else rowerDataSubscribers.remove(device)
        rememberedSubscribers = if (enabled) rememberedSubscribers + device.address else rememberedSubscribers - device.address
        onStatus(if (enabled) "MyWhoosh is receiving rower data" else "App stopped receiving rower data")
        if (enabled) bondForReconnects(device)
    }

    /**
     * Android advertises under a new random address after every restart, so the tablet would see a new
     * device and MyWhoosh would not reconnect. Once bonded, the tablet recognises the phone under any
     * address. Asked once; the user accepts a pairing prompt on the tablet.
     */
    private fun bondForReconnects(device: BluetoothDevice) {
        if (device.bondState != BluetoothDevice.BOND_NONE) return
        val asked = device.createBond()
        onStatus(
            if (asked) "MyWhoosh is receiving rower data. Accept \"Pair\" on the tablet so it reconnects after restarts."
            else "MyWhoosh is receiving rower data (could not ask the tablet to pair)",
        )
    }

    private fun answerControlPoint(device: BluetoothDevice, request: ByteArray) {
        val response = Ftms.controlPointResponse(request) ?: return
        // Indicate after the write has been acknowledged, from our own thread.
        handler.post {
            server?.notifyCharacteristicChanged(device, controlPoint, true, response)
            onControl(request)
        }
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            handler.post { startAdvertising() }
        }

        // Android reports every Bluetooth link here, the phone's own link to the rower included,
        // so only apps that subscribed to rower data are reported.
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && device.address in rememberedSubscribers) {
                rowerDataSubscribers.add(device)
                onStatus("MyWhoosh reconnected and is receiving rower data")
                return
            }
            val wasSubscribed = newState == BluetoothProfile.STATE_DISCONNECTED && rowerDataSubscribers.remove(device)
            if (wasSubscribed) onStatus("MyWhoosh disconnected. It should reconnect by itself; if not, pair \"${manager.adapter.name}\" again.")
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            val value = when (characteristic.uuid) {
                Ftms.FEATURE -> Ftms.FEATURE_VALUE
                Ftms.RESISTANCE_RANGE -> Ftms.RESISTANCE_RANGE_VALUE
                Ftms.POWER_RANGE -> Ftms.POWER_RANGE_VALUE
                else -> ByteArray(0)
            }
            val chunk = value.copyOfRange(minOf(offset, value.size), value.size)
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, chunk)
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
        ) {
            val subscribed = descriptor.characteristic.uuid == Ftms.ROWER_DATA && device in rowerDataSubscribers
            val value = if (subscribed) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val enabled = !value.contentEquals(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
            onSubscriptionChanged(device, descriptor.characteristic.uuid, enabled)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (characteristic.uuid == Ftms.CONTROL_POINT) answerControlPoint(device, value)
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            advertising = true
            advertisingProblem = null
            // A remembered tablet may already be back; don't replace that news with pairing advice.
            if (rowerDataSubscribers.isEmpty()) onStatus("Advertising as \"${manager.adapter.name}\". Pair that name in MyWhoosh.")
        }

        override fun onStartFailure(errorCode: Int) {
            advertisingProblem = "Bluetooth advertising failed (error $errorCode)"
            onStatus(advertisingProblem!!)
        }
    }
}

/** A characteristic apps can subscribe to: it needs a Client Characteristic Configuration descriptor. */
private fun subscribable(uuid: UUID, properties: Int, permissions: Int) =
    BluetoothGattCharacteristic(uuid, properties, permissions).apply {
        addDescriptor(
            BluetoothGattDescriptor(
                Ftms.CLIENT_CONFIG,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            ),
        )
    }
