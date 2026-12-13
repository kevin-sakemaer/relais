package fr.sakemaer.relais.desktop.platform

import java.io.Closeable
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

/**
 * Advisory file lock preventing two Desktop Relais instances from sharing the same SQLite vault
 * and competing over LAN AutoInterface UDP sockets.
 */
class DesktopSingleInstanceLock private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : Closeable {

    override fun close() {
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        private const val LOCK_FILE_NAME = "relais.lock"

        fun tryAcquire(dataDir: File): DesktopSingleInstanceLock? {
            if (!dataDir.exists()) dataDir.mkdirs()
            val lockFile = File(dataDir, LOCK_FILE_NAME)
            val channel = runCatching {
                FileChannel.open(
                    lockFile.toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
            }.getOrNull() ?: return null
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } catch (_: Exception) {
                null
            }
            if (lock == null) {
                runCatching { channel.close() }
                return null
            }
            return DesktopSingleInstanceLock(channel, lock)
        }
    }
}
