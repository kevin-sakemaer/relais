package fr.sakemaer.relais.desktop.platform

import androidx.compose.ui.graphics.toComposeImageBitmap
import fr.sakemaer.relais.desktop.engine.DesktopVideoPlayerState
import fr.sakemaer.relais.shared.ui.theme.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.BufferedInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

internal class DesktopVideoPlayerEngine(
    private val videoFile: File,
    private val fallbackDurationMs: Long = 0L,
) {
    private val _state = MutableStateFlow(DesktopVideoPlayerState(durationMs = fallbackDurationMs.coerceAtLeast(0L)))
    val state: StateFlow<DesktopVideoPlayerState> = _state.asStateFlow()

    private val genCounter = AtomicInteger(0)
    private val stateLock = Any()
    private val pauseLock = Object()

    @Volatile private var closed = false
    @Volatile private var paused = false
    @Volatile private var ended = false
    @Volatile private var muted = false
    @Volatile private var metadata = DesktopVideoMetadata(fallbackDurationMs.coerceAtLeast(0L), hasAudio = true, fps = 30.0)

    @Volatile private var videoProcess: Process? = null
    @Volatile private var audioProcess: Process? = null
    @Volatile private var audioLine: SourceDataLine? = null
    @Volatile private var videoThread: Thread? = null
    @Volatile private var audioThread: Thread? = null
    @Volatile private var baseAudioUs: Long = 0L
    @Volatile private var audioClockReady = false

    fun start() {
        Thread({
            if (closed) return@Thread
            metadata = probeMetadata()
            _state.value = _state.value.copy(durationMs = metadata.durationMs)
            startPlaybackFrom(startMs = 0L, startPaused = false)
        }, "RelaisVideoProbe").apply { isDaemon = true; start() }
    }

    fun togglePlayPause() {
        if (closed) return
        if (ended) {
            startPlaybackFrom(startMs = 0L, startPaused = false)
            return
        }
        synchronized(pauseLock) {
            paused = !paused
            pauseLock.notifyAll()
        }
        _state.value = _state.value.copy(isPlaying = !paused)
    }

    fun seekTo(targetMs: Long) {
        if (closed) return
        val maxDur = maxOf(metadata.durationMs, _state.value.durationMs)
        val clamped = if (maxDur > 0L) targetMs.coerceIn(0L, maxDur) else targetMs.coerceAtLeast(0L)
        val keepPaused = paused && !ended
        startPlaybackFrom(startMs = clamped, startPaused = keepPaused)
    }

    fun toggleMute() {
        muted = !muted
        _state.value = _state.value.copy(isMuted = muted)
    }

    fun close() {
        closed = true
        genCounter.incrementAndGet()
        synchronized(pauseLock) {
            paused = false
            pauseLock.notifyAll()
        }
        stopActiveWorkers()
        runCatching { audioLine?.flush(); audioLine?.stop(); audioLine?.close() }
        audioLine = null
    }

    private fun startPlaybackFrom(startMs: Long, startPaused: Boolean) {
        val gen = genCounter.incrementAndGet()
        stopActiveWorkers()
        if (closed || gen != genCounter.get()) return
        synchronized(pauseLock) {
            paused = startPaused
            ended = false
            pauseLock.notifyAll()
        }
        audioClockReady = false
        _state.value = _state.value.copy(
            isLoading = true,
            isPlaying = !startPaused,
            isEnded = false,
            positionMs = startMs,
            durationMs = metadata.durationMs,
            errorMessage = null,
        )
        if (metadata.hasAudio) {
            startAudioWorker(gen, startMs)
        }
        startVideoWorker(gen, startMs)
    }

    private fun stopActiveWorkers() {
        runCatching { videoProcess?.destroyForcibly() }
        runCatching { audioProcess?.destroyForcibly() }
        videoProcess = null
        audioProcess = null
        videoThread?.interrupt()
        audioThread?.interrupt()
        runCatching { audioLine?.flush() }
    }

    private fun ensureAudioLine(): SourceDataLine? {
        audioLine?.takeIf { it.isOpen }?.let { return it }
        val fmt = AudioFormat(48_000f, 16, 2, true, false)
        val opened = runCatching {
            val info = DataLine.Info(SourceDataLine::class.java, fmt)
            (AudioSystem.getLine(info) as SourceDataLine).apply {
                open(fmt, 38_400)
                start()
            }
        }.getOrNull()
        audioLine = opened
        return opened
    }

    private fun startAudioWorker(gen: Int, startMs: Long) {
        audioThread = Thread({
            val proc = runCatching {
                ProcessBuilder(DesktopVideoMetadataParser.buildAudioDecodeCommand(videoFile.absolutePath, startMs / 1000.0))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.getOrNull() ?: return@Thread
            if (gen != genCounter.get() || closed) {
                proc.destroyForcibly()
                return@Thread
            }
            audioProcess = proc
            val line = ensureAudioLine()
            if (line == null) {
                proc.destroyForcibly()
                return@Thread
            }
            runCatching {
                line.flush()
                if (!paused) line.start() else line.stop()
                baseAudioUs = line.microsecondPosition
            }
            val buf = ByteArray(7_680)
            val silent = ByteArray(buf.size)
            var wroteAny = false
            try {
                val stream = proc.inputStream
                while (!closed && gen == genCounter.get()) {
                    synchronized(pauseLock) {
                        if (paused && !closed && gen == genCounter.get()) {
                            runCatching { line.stop() }
                            while (paused && !closed && gen == genCounter.get()) {
                                pauseLock.wait(50L)
                            }
                            if (!closed && gen == genCounter.get()) runCatching { line.start() }
                        }
                    }
                    if (closed || gen != genCounter.get()) break
                    val n = stream.read(buf, 0, buf.size)
                    if (n <= 0) break
                    if (!wroteAny) {
                        wroteAny = true
                        audioClockReady = true
                    }
                    val src = if (muted) silent else buf
                    line.write(src, 0, n)
                }
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
            } finally {
                audioClockReady = false
                runCatching { proc.destroyForcibly() }
            }
        }, "RelaisVideoAudio-$gen").apply { isDaemon = true; start() }
    }

    private fun startVideoWorker(gen: Int, startMs: Long) {
        videoThread = Thread({
            val meta = metadata
            val proc = runCatching {
                ProcessBuilder(DesktopVideoMetadataParser.buildVideoDecodeCommand(videoFile.absolutePath, startMs / 1000.0, meta.fps))
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            }.getOrNull()
            if (proc == null) {
                if (gen == genCounter.get() && !closed) {
                    _state.value = _state.value.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = "Unable to play this video here.",
                    )
                }
                return@Thread
            }
            if (gen != genCounter.get() || closed) {
                proc.destroyForcibly()
                return@Thread
            }
            videoProcess = proc
            var frameIndex = 0L
            var clockStartedNs = 0L
            var pausedAccumNs = 0L
            try {
                BufferedInputStream(proc.inputStream, 1 shl 18).use { inp ->
                    while (!closed && gen == genCounter.get()) {
                        val pam = PamFrameReader.readNextFrame(inp) ?: break
                        if (closed || gen != genCounter.get()) break
                        val targetGenMs = ((frameIndex * 1000.0) / meta.fps).toLong()
                        if (frameIndex == 0L) {
                            val firstBmp = decodePamToBitmap(pam)
                            if (firstBmp != null) {
                                _state.value = _state.value.copy(
                                    frame = firstBmp,
                                    isLoading = false,
                                    positionMs = startMs,
                                    errorMessage = null,
                                )
                            }
                            pausedAccumNs += awaitResumeNs(gen)
                            clockStartedNs = System.nanoTime()
                            frameIndex++
                            continue
                        }
                        pausedAccumNs += awaitResumeNs(gen)
                        if (closed || gen != genCounter.get()) break
                        while (!closed && gen == genCounter.get()) {
                            pausedAccumNs += awaitResumeNs(gen)
                            val elapsedMs = currentGenElapsedMs(clockStartedNs, pausedAccumNs)
                            val aheadMs = targetGenMs - elapsedMs
                            if (aheadMs <= 8L) break
                            Thread.sleep(minOf(aheadMs, 15L))
                        }
                        if (closed || gen != genCounter.get()) break
                        val lagMs = currentGenElapsedMs(clockStartedNs, pausedAccumNs) - targetGenMs
                        if (lagMs <= 80L || frameIndex % 3L == 0L) {
                            val bmp = decodePamToBitmap(pam)
                            if (bmp != null) {
                                val pos = startMs + targetGenMs
                                val totalDur = maxOf(_state.value.durationMs, pos)
                                _state.value = _state.value.copy(
                                    frame = bmp,
                                    isLoading = false,
                                    positionMs = pos.coerceIn(0L, totalDur),
                                    durationMs = totalDur,
                                )
                            }
                        }
                        frameIndex++
                    }
                }
                if (!closed && gen == genCounter.get()) {
                    if (frameIndex == 0L) {
                        _state.value = _state.value.copy(
                            isLoading = false,
                            isPlaying = false,
                            errorMessage = "Unable to play this video here.",
                        )
                    } else {
                        synchronized(pauseLock) {
                            ended = true
                            paused = true
                        }
                        val finalDur = maxOf(_state.value.durationMs, _state.value.positionMs)
                        _state.value = _state.value.copy(
                            isLoading = false,
                            isPlaying = false,
                            isEnded = true,
                            positionMs = finalDur,
                            durationMs = finalDur,
                        )
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
            } finally {
                runCatching { proc.destroyForcibly() }
            }
        }, "RelaisVideoFrame-$gen").apply { isDaemon = true; start() }
    }

    private fun awaitResumeNs(gen: Int): Long {
        if (!paused) return 0L
        val started = System.nanoTime()
        synchronized(pauseLock) {
            while (paused && !closed && gen == genCounter.get()) {
                pauseLock.wait(50L)
            }
        }
        return System.nanoTime() - started
    }

    private fun currentGenElapsedMs(clockStartedNs: Long, pausedAccumNs: Long): Long {
        val line = audioLine
        if (audioClockReady && line != null && line.isOpen) {
            val audioMs = ((line.microsecondPosition - baseAudioUs) / 1000L).coerceAtLeast(0L)
            if (audioMs > 0L) return audioMs
        }
        return ((System.nanoTime() - clockStartedNs - pausedAccumNs) / 1_000_000L).coerceAtLeast(0L)
    }

    private fun decodePamToBitmap(pam: PamFrame) = runCatching {
        val info = ImageInfo(pam.width, pam.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
        Image.makeRaster(info, pam.rgbaBytes, pam.width * 4).toComposeImageBitmap()
    }.getOrNull()

    private fun probeMetadata(): DesktopVideoMetadata {
        val out = runCatching {
            val proc = ProcessBuilder(DesktopVideoMetadataParser.buildFfprobeCommand(videoFile.absolutePath))
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val finished = proc.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                ""
            } else {
                String(proc.inputStream.readAllBytes(), Charsets.UTF_8)
            }
        }.getOrDefault("")
        return DesktopVideoMetadataParser.parseFfprobeOutput(out, fallbackDurationMs)
    }
}
