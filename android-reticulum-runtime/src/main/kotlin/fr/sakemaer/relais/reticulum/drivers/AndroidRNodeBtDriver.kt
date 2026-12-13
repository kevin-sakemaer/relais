package fr.sakemaer.relais.reticulum.drivers

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import fr.sakemaer.relais.reticulum.interfaces.RNodeProtocol
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth Classic SPP RNode LoRa driver (`00001101-0000-1000-8000-00805F9B34FB`)
 * delegating KISS radio framing & telemetry to [RNodeProtocol].
 */
class AndroidRNodeBtDriver(
    private val context: Context,
    override val id: String,
    override val name: String,
    private val btAddress: String,
    radioConfig: RNodeProtocol.RadioConfig,
    private val scope: CoroutineScope,
) : RnsInterface {

    private val writeLock = Any()
    @Volatile
    private var outputStream: OutputStream? = null
    @Volatile
    private var socket: BluetoothSocket? = null
    private val running = AtomicBoolean(false)
    private var readerJob: Job? = null

    val protocol = RNodeProtocol(
        id = id,
        name = name,
        kind = RnsInterface.Kind.RNODE_BT,
        config = radioConfig,
        rawWriter = { bytes -> writeRaw(bytes) },
    )

    override val kind: RnsInterface.Kind = RnsInterface.Kind.RNODE_BT
    override val bitrateBps: Long get() = protocol.bitrateBps
    override val isOnline: Boolean get() = protocol.isOnline
    override val txBytes: Long get() = protocol.txBytes
    override val rxBytes: Long get() = protocol.rxBytes
    override val incomingFrames: Flow<ByteArray> get() = protocol.incomingFrames

    @SuppressLint("MissingPermission")
    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        readerJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            while (isActive && running.get()) {
                try {
                    if (!AndroidBleMeshDriver.hasScanConnectPermissions(context)) {
                        delay(2_500L)
                        continue
                    }
                    val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                    val targetAddr = resolveTargetAddress(adapter)
                    if (adapter != null && targetAddr != null && adapter.isEnabled) {
                        val device = adapter.getRemoteDevice(targetAddr)
                        val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
                        s.connect()
                        socket = s
                        outputStream = s.outputStream
                        protocol.initializeRadio()
                        backoffMs = 2_000L
                        val input = s.inputStream
                        val buf = ByteArray(1024)
                        while (isActive && running.get()) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            protocol.feedRawSerialBytes(buf, 0, n)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { protocol.stop() }
                    runCatching { socket?.close() }
                    socket = null
                    outputStream = null
                }
                if (running.get()) {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                }
            }
        }
    }

    override suspend fun stop() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
        runCatching { protocol.stop() }
        runCatching { socket?.close() }
        socket = null
        outputStream = null
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean = protocol.sendFrame(frame)

    @SuppressLint("MissingPermission")
    private fun resolveTargetAddress(adapter: BluetoothAdapter?): String? {
        val clean = btAddress.trim().uppercase()
        if (clean.matches(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$"))) return clean
        val paired = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        return paired.firstOrNull { d ->
            val n = runCatching { d.name.orEmpty() }.getOrDefault("")
            n.contains("rnode", ignoreCase = true) || n.contains("lora", ignoreCase = true) || n.contains("lilygo", ignoreCase = true)
        }?.address
    }

    private fun writeRaw(bytes: ByteArray): Boolean {
        val out = outputStream ?: return false
        return try {
            synchronized(writeLock) {
                out.write(bytes)
                out.flush()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        fun findBondedRNodeDevice(context: Context, configuredAddress: String = ""): BluetoothDevice? = runCatching {
            if (!AndroidBleMeshDriver.hasScanConnectPermissions(context)) return@runCatching null
            val adapter = (context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter ?: return@runCatching null
            val bonded = adapter.bondedDevices.orEmpty()
            val clean = configuredAddress.trim().uppercase()
            if (clean.matches(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$"))) {
                return@runCatching bonded.firstOrNull { it.address.equals(clean, ignoreCase = true) }
            }
            bonded.firstOrNull { d ->
                val n = runCatching { d.name.orEmpty() }.getOrDefault("")
                n.contains("rnode", ignoreCase = true) ||
                    n.contains("lora", ignoreCase = true) ||
                    n.contains("lilygo", ignoreCase = true)
            }
        }.getOrNull()

        @SuppressLint("MissingPermission")
        fun detectedDeviceLabel(context: Context, configuredAddress: String = ""): String? {
            val dev = findBondedRNodeDevice(context, configuredAddress) ?: return null
            val name = runCatching { dev.name }.getOrNull()?.trim().orEmpty()
            return if (name.isNotEmpty()) {
                "Paired: $name (${dev.address})"
            } else {
                "Paired: ${dev.address}"
            }
        }
    }
}
