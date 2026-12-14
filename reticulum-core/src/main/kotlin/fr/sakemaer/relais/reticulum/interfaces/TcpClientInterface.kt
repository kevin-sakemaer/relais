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
) : RnsInterface {

    override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
    override val bitrateBps: Long = 10_000_000L

    private val ifacCodec: RnsIfacCodec? = RnsIfacCodec.fromCredentials(ifacNetName, ifacPassphrase)

    private val running = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)
    private val txCounter = AtomicLong(0L)
    private val rxCounter = AtomicLong(0L)

    override val isOnline: Boolean get() = connected.get()
    override val txBytes: Long get() = txCounter.get()
    override val rxBytes: Long get() = rxCounter.get()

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
                    s.connect(InetSocketAddress(host, port), 8_000)
                    socket = s
                    outputStream = s.getOutputStream()
                    connected.set(true)
                    backoffMs = baseBackoff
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
                                ifacCodec.unmaskAndVerifyIncoming(frame) ?: continue
                            } else {
                                frame
                            }
                            _incoming.tryEmit(decoded)
                        }
                    }
                } catch (_: Exception) {
                    // Connection lost or unreachable; retry with backoff
                } finally {
                    connected.set(false)
                    runCatching { socket?.close() }
                    socket = null
                    outputStream = null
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
}
