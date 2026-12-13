package fr.sakemaer.relais.reticulum.drivers

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import fr.sakemaer.relais.reticulum.interfaces.BleFragmentationCodec
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * BLE direct mesh GATT Central + Peripheral driver using [BleFragmentationCodec].
 * Handles API 26–30 vs API 31+ Bluetooth runtime permission checks gracefully.
 */
class AndroidBleMeshDriver(
    private val context: Context,
    override val id: String,
    override val name: String,
    private val localIdentityHash16: ByteArray,
) : RnsInterface {

    override val kind: RnsInterface.Kind = RnsInterface.Kind.BLE_MESH
    override val bitrateBps: Long = 125_000L

    private val running = AtomicBoolean(false)
    private val bleStackActive = AtomicBoolean(false)
    private val btReceiverRegistered = AtomicBoolean(false)
    private val seqCounter = AtomicInteger(1)
    private val txCounter = AtomicLong(0L)
    private val rxCounter = AtomicLong(0L)

    private val reassembler = BleFragmentationCodec.Reassembler()
    private val gattClients = ConcurrentHashMap<String, BluetoothGatt>()
    private val peerMtus = ConcurrentHashMap<String, Int>()
    private val centralSubscribers = ConcurrentHashMap<String, BluetoothDevice>()

    @Volatile
    private var gattServer: BluetoothGattServer? = null
    @Volatile
    private var txServerChar: BluetoothGattCharacteristic? = null

    override val isOnline: Boolean
        get() = running.get() && (gattClients.isNotEmpty() || centralSubscribers.isNotEmpty() || gattServer != null)
    override val txBytes: Long get() = txCounter.get()
    override val rxBytes: Long get() = rxCounter.get()

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
    override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!running.get() || !hasScanConnectPermissions(context)) return
            val dev = result.device ?: return
            val addr = dev.address ?: return
            if (gattClients.containsKey(addr) || gattClients.size >= MAX_PEERS) return
            runCatching {
                dev.connectGatt(context, false, createGattClientCallback(addr), BluetoothDevice.TRANSPORT_LE)
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {}

    private val bluetoothStateReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (state) {
                    BluetoothAdapter.STATE_ON -> {
                        if (!running.get()) return
                        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
                        val adapter = bm.adapter ?: return
                        startBleStack(bm, adapter)
                    }
                    BluetoothAdapter.STATE_TURNING_OFF,
                    BluetoothAdapter.STATE_OFF -> teardownBleStack()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = bm.adapter ?: return
        registerBluetoothStateReceiver()
        if (adapter.isEnabled) startBleStack(bm, adapter)
    }

    @SuppressLint("MissingPermission")
    private fun startBleStack(bm: BluetoothManager, adapter: BluetoothAdapter) {
        if (!running.get() || !adapter.isEnabled || !hasScanConnectPermissions(context)) return
        if (!bleStackActive.compareAndSet(false, true)) return
        startGattServer(bm)
        if (hasAdvertisePermission(context)) startAdvertising(adapter)
        startScanning(adapter)
    }

    private fun registerBluetoothStateReceiver() {
        if (!btReceiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                context.applicationContext.registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.applicationContext.registerReceiver(bluetoothStateReceiver, filter)
            }
        }.onFailure { btReceiverRegistered.set(false) }
    }

    private fun unregisterBluetoothStateReceiver() {
        if (btReceiverRegistered.compareAndSet(true, false)) {
            runCatching { context.applicationContext.unregisterReceiver(bluetoothStateReceiver) }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun stop() {
        if (!running.compareAndSet(true, false)) return
        unregisterBluetoothStateReceiver()
        teardownBleStack()
    }

    @SuppressLint("MissingPermission")
    private fun teardownBleStack() {
        bleStackActive.set(false)
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter?.isEnabled == true && hasScanConnectPermissions(context)) {
            runCatching { adapter.bluetoothLeScanner?.stopScan(scanCallback) }
            if (hasAdvertisePermission(context)) {
                runCatching { adapter.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
            }
        }
        for (gatt in gattClients.values) runCatching { gatt.close() }
        gattClients.clear()
        peerMtus.clear()
        centralSubscribers.clear()
        runCatching { gattServer?.close() }
        gattServer = null
        txServerChar = null
    }

    @SuppressLint("MissingPermission")
    override suspend fun sendFrame(frame: ByteArray): Boolean {
        if (!running.get() || frame.isEmpty() || !hasScanConnectPermissions(context)) return false
        val seq = seqCounter.getAndIncrement() and 0xFFFF
        var sentAny = false

        for ((addr, gatt) in gattClients) {
            val svc = gatt.getService(BleFragmentationCodec.SERVICE_UUID) ?: continue
            val rxChar = svc.getCharacteristic(BleFragmentationCodec.RX_CHAR_UUID) ?: continue
            val mtu = peerMtus[addr] ?: 23
            for (frag in BleFragmentationCodec.fragment(frame, mtu, seq)) {
                @Suppress("DEPRECATION")
                rxChar.value = frag
                @Suppress("DEPRECATION")
                rxChar.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                if (runCatching { gatt.writeCharacteristic(rxChar) }.getOrDefault(false)) sentAny = true
            }
        }

        val server = gattServer
        val txChar = txServerChar
        if (server != null && txChar != null && centralSubscribers.isNotEmpty()) {
            for (frag in BleFragmentationCodec.fragment(frame, 185, seq)) {
                @Suppress("DEPRECATION")
                txChar.value = frag
                for (dev in centralSubscribers.values) {
                    @Suppress("DEPRECATION")
                    if (runCatching { server.notifyCharacteristicChanged(dev, txChar, false) }.getOrDefault(false)) {
                        sentAny = true
                    }
                }
            }
        }
        if (sentAny) txCounter.addAndGet(frame.size.toLong())
        return sentAny
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer(bm: BluetoothManager) {
        val server = runCatching {
            bm.openGattServer(context, object : BluetoothGattServerCallback() {
                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_DISCONNECTED) centralSubscribers.remove(device.address)
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray,
                ) {
                    if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    if (characteristic.uuid == BleFragmentationCodec.RX_CHAR_UUID) {
                        handleInboundFragment(device.address, value)
                    }
                }

                override fun onDescriptorWriteRequest(
                    device: BluetoothDevice,
                    requestId: Int,
                    descriptor: BluetoothGattDescriptor,
                    preparedWrite: Boolean,
                    responseNeeded: Boolean,
                    offset: Int,
                    value: ByteArray,
                ) {
                    if (descriptor.uuid == BleFragmentationCodec.CCCD_UUID) centralSubscribers[device.address] = device
                    if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                }
            })
        }.getOrNull() ?: return

        val service = BluetoothGattService(BleFragmentationCodec.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val rxChar = BluetoothGattCharacteristic(
            BleFragmentationCodec.RX_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val txChar = BluetoothGattCharacteristic(
            BleFragmentationCodec.TX_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        val idChar = BluetoothGattCharacteristic(
            BleFragmentationCodec.IDENTITY_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        @Suppress("DEPRECATION")
        idChar.value = localIdentityHash16
        service.addCharacteristic(rxChar)
        service.addCharacteristic(txChar)
        service.addCharacteristic(idChar)
        server.addService(service)
        gattServer = server
        txServerChar = txChar
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(adapter: BluetoothAdapter) {
        val adv = adapter.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(BleFragmentationCodec.SERVICE_UUID))
            .build()
        runCatching { adv.startAdvertising(settings, data, advertiseCallback) }
    }

    @SuppressLint("MissingPermission")
    private fun startScanning(adapter: BluetoothAdapter) {
        val scanner = adapter.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(BleFragmentationCodec.SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        runCatching { scanner.startScan(listOf(filter), settings, scanCallback) }
    }

    @SuppressLint("MissingPermission")
    private fun createGattClientCallback(addr: String): BluetoothGattCallback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gattClients[addr] = gatt
                    gatt.requestMtu(247)
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    gattClients.remove(addr)
                    peerMtus.remove(addr)
                    runCatching { gatt.close() }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                peerMtus[addr] = mtu
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                val svc = gatt.getService(BleFragmentationCodec.SERVICE_UUID) ?: return
                val txChar = svc.getCharacteristic(BleFragmentationCodec.TX_CHAR_UUID) ?: return
                gatt.setCharacteristicNotification(txChar, true)
                val cccd = txChar.getDescriptor(BleFragmentationCodec.CCCD_UUID) ?: return
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                if (characteristic.uuid == BleFragmentationCodec.TX_CHAR_UUID) handleInboundFragment(addr, value)
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (characteristic.uuid == BleFragmentationCodec.TX_CHAR_UUID) handleInboundFragment(addr, value)
            }
        }

    private fun handleInboundFragment(peerAddr: String, value: ByteArray) {
        val reassembled = reassembler.feed(peerAddr, value) ?: return
        rxCounter.addAndGet(reassembled.size.toLong())
        _incoming.tryEmit(reassembled)
    }

    companion object {
        private const val MAX_PEERS = 7

        fun hasScanConnectPermissions(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else {
                context.checkSelfPermission(Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
            }

        fun hasAdvertisePermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
    }
}
