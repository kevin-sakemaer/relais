package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class DesktopVault(
    internal val dirs: DesktopAppDirs,
    secretStore: DesktopSecretStore,
) {
    private val masterKey: ByteArray by lazy { secretStore.getOrCreateMasterKey() }
    private val legacyMigrated = AtomicBoolean(false)
    private val decryptCache: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 4096
        },
    )

    fun encryptString(plain: String): String {
        if (plain.isEmpty()) return ""
        val enc = RelaisCryptoPrimitives.aesGcmEncrypt(masterKey, plain.toByteArray(Charsets.UTF_8))
        return "v1:${Base64.getEncoder().encodeToString(enc)}"
    }

    fun decryptString(encoded: String): String {
        if (encoded.isEmpty()) return ""
        if (!encoded.startsWith("v1:")) return encoded
        decryptCache[encoded]?.let { return it }
        val plain = runCatching {
            val raw = Base64.getDecoder().decode(encoded.removePrefix("v1:"))
            String(RelaisCryptoPrimitives.aesGcmDecrypt(masterKey, raw), Charsets.UTF_8)
        }.getOrDefault("")
        if (plain.isNotEmpty()) decryptCache[encoded] = plain
        return plain
    }

    fun saveAttachmentBytes(plainBytes: ByteArray): String =
        saveAttachmentStream(ByteArrayInputStream(plainBytes))

    fun saveAttachmentStream(input: InputStream): String {
        val file = File(dirs.vaultDir, "${UUID.randomUUID()}.bin")
        file.outputStream().use { out ->
            RelaisCryptoPrimitives.encryptVaultStream(masterKey, input, out)
        }
        DesktopOsPaths.ensurePrivateFile(file, dirs.os)
        return file.name
    }

    fun hasSufficientSpace(requiredBytes: Long, minHeadroomBytes: Long = 64L * 1024L * 1024L): Boolean =
        dirs.vaultDir.usableSpace >= requiredBytes.coerceAtLeast(0L) + minHeadroomBytes

    fun readAttachmentBytes(vaultName: String): ByteArray? {
        if (vaultName.isBlank()) return null
        val file = File(dirs.vaultDir, File(vaultName).name)
        if (!file.isFile) return null
        return runCatching {
            val out = ByteArrayOutputStream(file.length().toInt().coerceAtLeast(256))
            file.inputStream().use { inp -> RelaisCryptoPrimitives.decryptVaultStream(masterKey, inp, out) }
            out.toByteArray()
        }.getOrNull()
    }

    fun exportAttachmentToFile(vaultName: String, targetFile: File): Boolean {
        if (vaultName.isBlank()) return false
        val src = File(dirs.vaultDir, File(vaultName).name)
        if (!src.isFile) return false
        targetFile.parentFile?.let { DesktopOsPaths.ensurePrivateDir(it, dirs.os) }
        val ok = runCatching {
            src.inputStream().use { inp ->
                targetFile.outputStream().use { out ->
                    RelaisCryptoPrimitives.decryptVaultStream(masterKey, inp, out)
                    out.flush()
                }
            }
            DesktopOsPaths.ensurePrivateFile(targetFile, dirs.os)
            targetFile.isFile && targetFile.length() > 0L
        }.getOrDefault(false)
        if (!ok) runCatching { targetFile.delete() }
        return ok
    }

    fun saveThumbnailBytes(vaultName: String, plainJpegBytes: ByteArray): Boolean {
        if (vaultName.isBlank() || plainJpegBytes.isEmpty()) return false
        val thumbFile = File(dirs.vaultDir, "${File(vaultName).name}.thumb")
        return runCatching {
            thumbFile.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptVaultStream(masterKey, ByteArrayInputStream(plainJpegBytes), out)
            }
            DesktopOsPaths.ensurePrivateFile(thumbFile, dirs.os)
            true
        }.getOrElse {
            runCatching { thumbFile.delete() }
            false
        }
    }

    fun readThumbnailBytes(vaultName: String): ByteArray? {
        if (vaultName.isBlank()) return null
        return readAttachmentBytes("${File(vaultName).name}.thumb")
    }

    fun deleteAttachment(vaultName: String) {
        if (vaultName.isBlank()) return
        val base = File(vaultName).name
        runCatching { File(dirs.vaultDir, base).delete() }
        runCatching { File(dirs.vaultDir, "$base.thumb").delete() }
    }

    fun cloneAttachment(sourceVaultName: String): String? {
        if (sourceVaultName.isBlank()) return null
        val src = File(dirs.vaultDir, File(sourceVaultName).name)
        if (!src.isFile) return null
        val tmpPlain = File(dirs.vaultDir, "${UUID.randomUUID()}.clone.tmp")
        val dest = File(dirs.vaultDir, "${UUID.randomUUID()}.bin")
        return try {
            src.inputStream().use { inp -> tmpPlain.outputStream().use { out -> RelaisCryptoPrimitives.decryptVaultStream(masterKey, inp, out) } }
            tmpPlain.inputStream().use { inp -> dest.outputStream().use { out -> RelaisCryptoPrimitives.encryptVaultStream(masterKey, inp, out) } }
            DesktopOsPaths.ensurePrivateFile(dest, dirs.os)
            readThumbnailBytes(sourceVaultName)?.let { thumb -> saveThumbnailBytes(dest.name, thumb) }
            dest.name
        } catch (_: Exception) {
            runCatching { dest.delete() }
            null
        } finally {
            runCatching { tmpPlain.delete() }
        }
    }

    /**
     * Atomically upgrades legacy `BLKVAULT1` vault files to `RELVAULT1` in-place.
     */
    fun migrateLegacyAttachments(): Int {
        if (!legacyMigrated.compareAndSet(false, true)) return 0
        var migrated = 0
        for (file in dirs.vaultDir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            if (file.name.endsWith(".migrating")) {
                runCatching { file.delete() }
                continue
            }
            val head = ByteArray(9)
            val readLen = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
            if (readLen < head.size || !RelaisCryptoPrimitives.isLegacyBlkVault1Header(head)) continue
            val tmpPlain = File(dirs.vaultDir, "${file.name}.plain.migrating")
            val tmpRelv = File(dirs.vaultDir, "${file.name}.relv.migrating")
            try {
                file.inputStream().use { inp -> tmpPlain.outputStream().use { out -> RelaisCryptoPrimitives.decryptVaultStream(masterKey, inp, out) } }
                tmpPlain.inputStream().use { inp -> tmpRelv.outputStream().use { out -> RelaisCryptoPrimitives.encryptVaultStream(masterKey, inp, out) } }
                DesktopOsPaths.ensurePrivateFile(tmpRelv, dirs.os)
                if (tmpRelv.length() > 9L) {
                    try {
                        Files.move(tmpRelv.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tmpRelv.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                    migrated++
                } else {
                    runCatching { tmpRelv.delete() }
                }
            } catch (_: Exception) {
                runCatching { tmpRelv.delete() }
            } finally {
                runCatching { tmpPlain.delete() }
            }
        }
        return migrated
    }
}
