package fr.sakemaer.relais.reticulum.drivers

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import fr.sakemaer.relais.reticulum.interfaces.RNodeProtocol
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * USB-OTG CDC/ACM / serial RNode LoRa driver sharing [RNodeProtocol].
 */
class AndroidRNodeUsbDriver(
    private val context: Context,
    override val id: String,
    override val name: String,
    radioConfig: RNodeProtocol.RadioConfig,
    private val scope: CoroutineScope,
) : RnsInterface {

    private val running = AtomicBoolean(false)
    private val writeLock = Any()

    @Volatile
    private var connection: UsbDeviceConnection? = null
    @Volatile
    private var claimedInterface: UsbInterface? = null
    @Volatile
    private var epOut: UsbEndpoint? = null
    @Volatile
    private var epIn: UsbEndpoint? = null
    private var readerJob: Job? = null

    val protocol = RNodeProtocol(
        id = id,
        name = name,
        kind = RnsInterface.Kind.RNODE_USB,
        config = radioConfig,
        rawWriter = { bytes -> writeBulk(bytes) },
    )

    override val kind: RnsInterface.Kind = RnsInterface.Kind.RNODE_USB
    override val bitrateBps: Long get() = protocol.bitrateBps
    override val isOnline: Boolean get() = protocol.isOnline
    override val txBytes: Long get() = protocol.txBytes
    override val rxBytes: Long get() = protocol.rxBytes
    override val incomingFrames: Flow<ByteArray> get() = protocol.incomingFrames

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        readerJob = scope.launch(Dispatchers.IO) {
            while (isActive && running.get()) {
                try {
                    val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
                    val dev = usbManager?.deviceList?.values?.firstOrNull { isCandidateSerial(it) }
                    if (usbManager != null && dev != null && usbManager.hasPermission(dev)) {
                        openAndPump(usbManager, dev)
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { protocol.stop() }
                    closeUsb()
                }
                if (running.get()) delay(2_500L)
            }
        }
    }

    private suspend fun openAndPump(usbManager: UsbManager, dev: UsbDevice) {
        val conn = usbManager.openDevice(dev) ?: return
        var iface: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        for (i in 0 until dev.interfaceCount) {
            val candidate = dev.getInterface(i)
            var foundIn: UsbEndpoint? = null
            var foundOut: UsbEndpoint? = null
            for (e in 0 until candidate.endpointCount) {
                val ep = candidate.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) foundIn = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) foundOut = ep
                }
            }
            if (foundIn != null && foundOut != null) {
                iface = candidate
                inEp = foundIn
                outEp = foundOut
                break
            }
        }
        if (iface == null || !conn.claimInterface(iface, true)) {
            conn.close()
            return
        }
        runCatching {
            val lineCoding = byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0x00, 0x00, 0x08)
            conn.controlTransfer(0x21, 0x20, 0, iface.id, lineCoding, lineCoding.size, 300)
            conn.controlTransfer(0x21, 0x22, 0x03, iface.id, null, 0, 300)
        }
        connection = conn
        claimedInterface = iface
        epIn = inEp
        epOut = outEp
        protocol.initializeRadio()

        val buf = ByteArray(1024)
        while (running.get()) {
            val activeIn = epIn ?: break
            val n = conn.bulkTransfer(activeIn, buf, buf.size, 250)
            if (n > 0) protocol.feedRawSerialBytes(buf, 0, n)
            else if (n < 0) delay(15)
        }
    }

    override suspend fun stop() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
        runCatching { protocol.stop() }
        closeUsb()
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean = protocol.sendFrame(frame)

    private fun writeBulk(bytes: ByteArray): Boolean {
        val conn = connection ?: return false
        val out = epOut ?: return false
        synchronized(writeLock) {
            return conn.bulkTransfer(out, bytes, bytes.size, 1_000) == bytes.size
        }
    }

    private fun closeUsb() {
        runCatching { claimedInterface?.let { connection?.releaseInterface(it) } }
        runCatching { connection?.close() }
        connection = null
        claimedInterface = null
        epIn = null
        epOut = null
    }

    companion object {
        private val SERIAL_VENDORS = setOf(0x303A, 0x10C4, 0x1A86, 0x0403, 0x2341, 0x2E8A)

        fun isCandidateSerial(dev: UsbDevice): Boolean {
            if (dev.vendorId in SERIAL_VENDORS) return true
            for (i in 0 until dev.interfaceCount) {
                val cls = dev.getInterface(i).interfaceClass
                if (cls == UsbConstants.USB_CLASS_CDC_DATA || cls == UsbConstants.USB_CLASS_COMM) return true
            }
            return false
        }

        fun findConnectedCandidateDevice(context: Context): UsbDevice? = runCatching {
            val um = context.applicationContext.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return@runCatching null
            um.deviceList.values.firstOrNull { isCandidateSerial(it) }
        }.getOrNull()

        fun detectedDeviceLabel(context: Context): String? {
            val dev = findConnectedCandidateDevice(context) ?: return null
            val name = runCatching { dev.productName }.getOrNull()?.trim().orEmpty()
            return if (name.isNotEmpty()) {
                "USB detected: $name"
            } else {
                "USB detected (%04X:%04X)".format(dev.vendorId, dev.productId)
            }
        }
    }
}
