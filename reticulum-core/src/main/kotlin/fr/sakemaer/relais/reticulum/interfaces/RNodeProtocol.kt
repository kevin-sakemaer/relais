package fr.sakemaer.relais.reticulum.interfaces

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure-Kotlin RNode LoRa KISS protocol state machine, shared identically by Bluetooth SPP & USB-OTG.
 */
class RNodeProtocol(
    override val id: String,
    override val name: String,
    override val kind: RnsInterface.Kind,
    val config: RadioConfig = RadioConfig(),
    private val rawWriter: suspend (ByteArray) -> Boolean,
) : RnsInterface {

    data class RadioConfig(
        val frequencyHz: Long = 868_000_000L,
        val bandwidthHz: Int = 125_000,
        val txPowerDbm: Int = 14,
        val spreadingFactor: Int = 8,
        val codingRate: Int = 5,
    )

    data class RadioTelemetry(
        val detected: Boolean = false,
        val firmwareVersion: String = "",
        val lastRssiDbm: Int? = null,
        val lastSnrDb: Float? = null,
        val radioOnline: Boolean = false,
    )

    override val bitrateBps: Long
        get() = ((config.spreadingFactor * (4.0 / config.codingRate) /
            ((1 shl config.spreadingFactor) / (config.bandwidthHz / 1000.0))) * 1000.0).toLong().coerceAtLeast(300L)

    private val decoder = KissFramer.StreamDecoder(maxFrameBytes = 1024)
    private val online = AtomicBoolean(false)
    private val txCounter = AtomicLong(0L)
    private val rxCounter = AtomicLong(0L)

    @Volatile
    var telemetry: RadioTelemetry = RadioTelemetry()
        private set

    override val isOnline: Boolean get() = online.get()
    override val txBytes: Long get() = txCounter.get()
    override val rxBytes: Long get() = rxCounter.get()

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 128)
    override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

    override suspend fun start() {
        initializeRadio()
    }

    override suspend fun stop() {
        runCatching { sendCommand(CMD_RADIO_STATE, byteArrayOf(RADIO_STATE_OFF.toByte())) }
        runCatching { sendCommand(CMD_LEAVE, byteArrayOf(0xFF.toByte())) }
        online.set(false)
    }

    suspend fun initializeRadio() {
        sendCommand(CMD_DETECT, byteArrayOf(DETECT_REQ.toByte()))
        sendCommand(CMD_FW_VERSION, byteArrayOf(0x00))
        sendCommand(CMD_FREQUENCY, u32Be(config.frequencyHz))
        sendCommand(CMD_BANDWIDTH, u32Be(config.bandwidthHz.toLong()))
        sendCommand(CMD_TXPOWER, byteArrayOf(config.txPowerDbm.toByte()))
        sendCommand(CMD_SF, byteArrayOf(config.spreadingFactor.toByte()))
        sendCommand(CMD_CR, byteArrayOf(config.codingRate.toByte()))
        sendCommand(CMD_RADIO_STATE, byteArrayOf(RADIO_STATE_ON.toByte()))
        online.set(true)
        telemetry = telemetry.copy(radioOnline = true)
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean {
        if (!online.get() || frame.isEmpty()) return false
        val kiss = KissFramer.encode(CMD_DATA, frame)
        val ok = rawWriter(kiss)
        if (ok) txCounter.addAndGet(frame.size.toLong())
        return ok
    }

    suspend fun feedRawSerialBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        val frames = decoder.feed(bytes, offset, length)
        for (kf in frames) {
            handleKissFrame(kf)
        }
    }

    private suspend fun handleKissFrame(frame: KissFramer.KissFrame) {
        when (frame.command) {
            CMD_DATA -> {
                if (frame.payload.isNotEmpty()) {
                    rxCounter.addAndGet(frame.payload.size.toLong())
                    _incoming.tryEmit(frame.payload)
                }
            }
            CMD_DETECT -> {
                val ok = frame.payload.isNotEmpty() && (frame.payload[0].toInt() and 0xFF) == DETECT_RESP
                telemetry = telemetry.copy(detected = ok)
            }
            CMD_FW_VERSION -> {
                if (frame.payload.size >= 2) {
                    val maj = frame.payload[0].toInt() and 0xFF
                    val min = frame.payload[1].toInt() and 0xFF
                    telemetry = telemetry.copy(firmwareVersion = "$maj.$min")
                }
            }
            CMD_STAT_RSSI -> {
                if (frame.payload.isNotEmpty()) {
                    val rssi = (frame.payload[0].toInt() and 0xFF) - RSSI_OFFSET
                    telemetry = telemetry.copy(lastRssiDbm = rssi)
                }
            }
            CMD_STAT_SNR -> {
                if (frame.payload.isNotEmpty()) {
                    val snr = frame.payload[0].toByte().toInt() * 0.25f
                    telemetry = telemetry.copy(lastSnrDb = snr)
                }
            }
            CMD_RADIO_STATE -> {
                if (frame.payload.isNotEmpty()) {
                    val on = (frame.payload[0].toInt() and 0xFF) == RADIO_STATE_ON
                    online.set(on)
                    telemetry = telemetry.copy(radioOnline = on)
                }
            }
        }
    }

    private suspend fun sendCommand(cmd: Int, payload: ByteArray): Boolean =
        rawWriter(KissFramer.encode(cmd, payload))

    private fun u32Be(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt((value and 0xFFFF_FFFFL).toInt()).array()

    companion object {
        const val CMD_DATA = 0x00
        const val CMD_FREQUENCY = 0x01
        const val CMD_BANDWIDTH = 0x02
        const val CMD_TXPOWER = 0x03
        const val CMD_SF = 0x04
        const val CMD_CR = 0x05
        const val CMD_RADIO_STATE = 0x06
        const val CMD_DETECT = 0x08
        const val CMD_LEAVE = 0x0A
        const val CMD_READY = 0x0F
        const val CMD_STAT_RX = 0x21
        const val CMD_STAT_TX = 0x22
        const val CMD_STAT_RSSI = 0x23
        const val CMD_STAT_SNR = 0x24
        const val CMD_FW_VERSION = 0x50

        const val DETECT_REQ = 0x73
        const val DETECT_RESP = 0x46
        const val RADIO_STATE_OFF = 0x00
        const val RADIO_STATE_ON = 0x01
        const val RSSI_OFFSET = 157
    }
}
