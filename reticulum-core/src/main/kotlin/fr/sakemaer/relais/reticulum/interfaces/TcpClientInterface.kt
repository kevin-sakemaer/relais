package fr.sakemaer.relais.reticulum.interfaces

import fr.sakemaer.relais.reticulum.rns.RnsConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Asynchronous HDLC-framed Reticulum TCP Client Interface.
 */
class TcpClientInterface(
    override val id: String,
    override val name: String,
    val host: String,
    val port: Int,
    val ifacNetName: String = "",
    val ifacPassphrase: String = "",
    private val socketBinder: ((Socket) -> Unit)? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val initialBackoffMs: Long = 1_000L,
    private val readIdleTimeoutMs: Long = 180_000L,
    private val onConnected: ((String) -> Unit)? = null,
    private val onStatusChanged: ((String) -> Unit)? = null,
) : RnsInterface {

    override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
    override val bitrateBps: Long = 10_000_000L

    private val effectiveHost = host.trim()
    private val effectivePort = port.coerceIn(1, 65535)
    private val ifacCodec: RnsIfacCodec? = RnsIfacCodec.fromCredentials(ifacNetName, ifacPassphrase)

    private val running = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)
    private val txCounter = AtomicLong(0L)
    private val rxCounter = AtomicLong(0L)
    private val ifacRejectedFrames = AtomicLong(0L)
    private val ifacAcceptedFrames = AtomicLong(0L)

    @Volatile
    var lastError: String? = null
        private set

    override val isOnline: Boolean get() = connected.get()
    override val txBytes: Long get() = txCounter.get()
    override val rxBytes: Long get() = rxCounter.get()

    fun statusWarning(): String? {
        if (connected.get() && ifacCodec != null && ifacAcceptedFrames.get() == 0L && ifacRejectedFrames.get() >= 2L) {
            return WARNING_IFAC_MISMATCH
        }
        return if (!connected.get()) lastError else null
    }

    private val _incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)
    override val incomingFrames: Flow<ByteArray> = _incoming.asSharedFlow()

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var outputStream: OutputStream? = null

    private var loopJob: Job? = null
    private val writeLock = Any()
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)

    fun nudgeReconnect() {
        if (running.get() && !connected.get()) {
            reconnectSignal.trySend(Unit)
        }
    }

    fun forceReconnect() {
        if (!running.get()) return
        connected.set(false)
        runCatching { socket?.close() }
        reconnectSignal.trySend(Unit)
    }

    override suspend fun start() {
        if (!running.compareAndSet(false, true)) return
        loopJob = scope.launch {
            val baseBackoff = initialBackoffMs.coerceAtLeast(50L)
            var backoffMs = baseBackoff
            while (isActive && running.get()) {
                reconnectSignal.tryReceive()
                try {
                    val s = Socket()
                    socketBinder?.invoke(s)
                    s.tcpNoDelay = true
                    s.keepAlive = true
                    s.soTimeout = readIdleTimeoutMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                    s.connect(InetSocketAddress(effectiveHost, effectivePort), 8_000)
                    socket = s
                    outputStream = s.getOutputStream()
                    lastError = null
                    ifacRejectedFrames.set(0L)
                    ifacAcceptedFrames.set(0L)
                    connected.set(true)
                    backoffMs = baseBackoff
                    runCatching { onStatusChanged?.invoke(id) }
                    runCatching { onConnected?.invoke(id) }

                    val decoder = HdlcFramer.StreamDecoder(
                        maxFrameBytes = RnsConstants.MAX_PACKET_SIZE + (ifacCodec?.ifacSize ?: 0),
                    )
                    val buf = ByteArray(32_768)
                    val input = s.getInputStream()
                    while (isActive && running.get()) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        rxCounter.addAndGet(n.toLong())
                        val frames = decoder.feed(buf, 0, n)
                        for (frame in frames) {
                            val decoded = if (ifacCodec != null) {
                                val unmasked = ifacCodec.unmaskAndVerifyIncoming(frame)
                                if (unmasked == null) {
                                    val dropped = ifacRejectedFrames.incrementAndGet()
                                    if (ifacAcceptedFrames.get() == 0L && dropped == 2L) {
                                        runCatching { onStatusChanged?.invoke(id) }
                                    }
                                    continue
                                }
                                val hadWarning = ifacAcceptedFrames.get() == 0L && ifacRejectedFrames.get() >= 2L
                                ifacAcceptedFrames.incrementAndGet()
                                ifacRejectedFrames.set(0L)
                                if (hadWarning) runCatching { onStatusChanged?.invoke(id) }
                                unmasked
                            } else {
                                frame
                            }
                            _incoming.tryEmit(decoded)
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        lastError = formatError(e)
                    }
                } finally {
                    val wasOnline = connected.getAndSet(false)
                    runCatching { socket?.close() }
                    socket = null
                    outputStream = null
                    if (wasOnline || lastError != null) runCatching { onStatusChanged?.invoke(id) }
                }
                if (running.get()) {
                    val nudged = withTimeoutOrNull(backoffMs) {
                        reconnectSignal.receive()
                        true
                    } == true
                    backoffMs = if (nudged) {
                        baseBackoff
                    } else {
                        (backoffMs * 2L).coerceAtMost(30_000L)
                    }
                }
            }
        }
    }

    override suspend fun stop() {
        running.set(false)
        connected.set(false)
        runCatching { socket?.close() }
        socket = null
        outputStream = null
        loopJob?.cancel()
        loopJob = null
    }

    override suspend fun sendFrame(frame: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val out = outputStream ?: return@withContext false
        if (!connected.get()) return@withContext false
        val wireFrame = ifacCodec?.maskOutgoing(frame) ?: frame
        val framed = HdlcFramer.frame(wireFrame)
        runCatching {
            synchronized(writeLock) {
                out.write(framed)
                out.flush()
            }
            txCounter.addAndGet(framed.size.toLong())
            true
        }.getOrElse {
            connected.set(false)
            runCatching { socket?.close() }
            false
        }
    }

    private fun formatError(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "Unknown host"
        is java.net.SocketTimeoutException -> "Timed out"
        is java.net.ConnectException -> "Connection refused"
        else -> e.message?.take(60)?.ifBlank { e.javaClass.simpleName } ?: e.javaClass.simpleName
    }

    companion object {
        const val WARNING_IFAC_MISMATCH = "IFAC_MISMATCH"
    }
}
