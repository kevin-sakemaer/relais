package fr.sakemaer.relais.reticulum.security

import android.content.Context
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Encrypted attachment vault (`RELVAULT1` stream encryption wrapped with [AndroidKeystoreVault],
 * backward-compatible with legacy `BLKVAULT1` files).
 */
class EncryptedAttachmentVault(
    context: Context,
    private val vault: AndroidKeystoreVault,
    dirName: String,
    prefsName: String,
) {
    private val appContext = context.applicationContext
    private val vaultDir = File(appContext.filesDir, dirName).apply { mkdirs() }
    private val prefs = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val legacyMigrated = AtomicBoolean(false)
    private val keyLock = Any()

    @Volatile
    private var cachedMasterKey: ByteArray? = null

    fun clearCachedKey() {
        synchronized(keyLock) {
            cachedMasterKey?.let { RelaisCryptoPrimitives.wipeBytes(it) }
            cachedMasterKey = null
        }
    }

    private fun getOrCreateMasterKey32(): ByteArray? {
        if (!vault.isVaultUnlocked(appContext)) {
            clearCachedKey()
            return null
        }
        synchronized(keyLock) {
            cachedMasterKey?.let { return it.copyOf() }
            val wrapped = prefs.getString("wrapped_master_key", null)
            if (!wrapped.isNullOrBlank()) {
                val unwrapped = vault.decryptBytes(appContext, wrapped) ?: return null
                if (unwrapped.size == 32) {
                    cachedMasterKey = unwrapped
                    return unwrapped.copyOf()
                }
                RelaisCryptoPrimitives.wipeBytes(unwrapped)
                return null
            }
            val key = RelaisCryptoPrimitives.randomBytes(32)
            val sealed = vault.encryptBytes(appContext, key)
            if (sealed == null || !prefs.edit().putString("wrapped_master_key", sealed).commit()) {
                RelaisCryptoPrimitives.wipeBytes(key)
                return null
            }
            cachedMasterKey = key
            return key.copyOf()
        }
    }

    fun storeBytes(extension: String, plainBytes: ByteArray): String? {
        val key = getOrCreateMasterKey32() ?: return null
        val safeExt = extension.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "bin" }.take(8)
        val file = File(vaultDir, "${UUID.randomUUID()}.$safeExt.relv")
        return try {
            file.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptVaultStream(
                    key32 = key,
                    input = ByteArrayInputStream(plainBytes),
                    output = out,
                )
            }
            file.absolutePath
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    fun storeStream(extension: String, input: InputStream): String? {
        val key = getOrCreateMasterKey32() ?: return null
        val safeExt = extension.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "bin" }.take(8)
        val file = File(vaultDir, "${UUID.randomUUID()}.$safeExt.relv")
        return try {
            file.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptVaultStream(
                    key32 = key,
                    input = input,
                    output = out,
                )
            }
            file.absolutePath
        } catch (_: Exception) {
            runCatching { file.delete() }
            null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    fun readBytes(path: String): ByteArray? {
        if (path.isBlank()) return null
        val f = File(path)
        if (!f.isFile) return null
        val key = getOrCreateMasterKey32() ?: return null
        return try {
            val initialSize = f.length().coerceIn(256L, 96L * 1024L * 1024L).toInt()
            val baos = ByteArrayOutputStream(initialSize)
            f.inputStream().use { input ->
                RelaisCryptoPrimitives.decryptVaultStream(key32 = key, input = input, output = baos)
            }
            baos.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    fun exportDecryptedToTempFile(path: String, tempFile: File): Boolean {
        if (path.isBlank()) return false
        val f = File(path)
        if (!f.isFile) return false
        val key = getOrCreateMasterKey32() ?: return false
        return try {
            tempFile.parentFile?.mkdirs()
            f.inputStream().use { input ->
                tempFile.outputStream().use { out ->
                    RelaisCryptoPrimitives.decryptVaultStream(key32 = key, input = input, output = out)
                }
            }
            true
        } catch (_: Exception) {
            runCatching { tempFile.delete() }
            false
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    private fun resolveVaultChild(path: String): File? {
        if (path.isBlank()) return null
        return runCatching {
            val baseCanon = vaultDir.canonicalFile
            val canon = File(path).canonicalFile
            val prefix = baseCanon.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
            if (canon.path.startsWith(prefix)) canon else null
        }.getOrNull()
    }

    fun storeThumbnailBytes(attachmentPath: String, plainJpegBytes: ByteArray): Boolean {
        if (plainJpegBytes.isEmpty()) return false
        val attachmentFile = resolveVaultChild(attachmentPath) ?: return false
        val key = getOrCreateMasterKey32() ?: return false
        val thumbFile = File("${attachmentFile.path}.thumb")
        return try {
            thumbFile.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptVaultStream(
                    key32 = key,
                    input = ByteArrayInputStream(plainJpegBytes),
                    output = out,
                )
            }
            true
        } catch (_: Exception) {
            runCatching { thumbFile.delete() }
            false
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    fun readThumbnailBytes(attachmentPath: String): ByteArray? {
        val attachmentFile = resolveVaultChild(attachmentPath) ?: return null
        return readBytes("${attachmentFile.path}.thumb")
    }

    fun deleteFile(path: String): Boolean {
        val canon = resolveVaultChild(path) ?: return false
        val thumb = File("${canon.path}.thumb")
        if (thumb.isFile) runCatching { secureDelete(thumb) }
        return if (canon.isFile) runCatching { secureDelete(canon) }.getOrDefault(false) else false
    }

    fun cloneFile(sourcePath: String, extensionHint: String = "bin"): String? {
        if (sourcePath.isBlank()) return null
        val src = File(sourcePath)
        if (!src.isFile) return null
        val key = getOrCreateMasterKey32() ?: return null
        val safeExt = extensionHint.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "bin" }.take(8)
        val tmpPlain = File(vaultDir, "${UUID.randomUUID()}.clone.tmp")
        val target = File(vaultDir, "${UUID.randomUUID()}.$safeExt.relv")
        return try {
            src.inputStream().use { inp -> tmpPlain.outputStream().use { out -> RelaisCryptoPrimitives.decryptVaultStream(key, inp, out) } }
            tmpPlain.inputStream().use { inp -> target.outputStream().use { out -> RelaisCryptoPrimitives.encryptVaultStream(key, inp, out) } }
            readThumbnailBytes(sourcePath)?.let { thumb -> storeThumbnailBytes(target.absolutePath, thumb) }
            target.absolutePath
        } catch (_: Exception) {
            runCatching { target.delete() }
            null
        } finally {
            secureDelete(tmpPlain)
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    /**
     * Atomically upgrades existing `BLKVAULT1` vault files to `RELVAULT1` in-place so existing
     * DB `attachmentPath` pointers keep working unchanged.
     */
    fun migrateLegacyAttachments(): Int {
        if (!legacyMigrated.compareAndSet(false, true)) return 0
        val key = getOrCreateMasterKey32() ?: run {
            legacyMigrated.set(false)
            return 0
        }
        var migrated = 0
        try {
            for (file in vaultDir.listFiles().orEmpty()) {
                if (!file.isFile) continue
                if (file.name.endsWith(".migrating")) {
                    secureDelete(file)
                    continue
                }
                val head = ByteArray(9)
                val readLen = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
                if (readLen < head.size || !RelaisCryptoPrimitives.isLegacyBlkVault1Header(head)) continue
                val tmpPlain = File(vaultDir, "${file.name}.plain.migrating")
                val tmpRelv = File(vaultDir, "${file.name}.relv.migrating")
                try {
                    file.inputStream().use { inp -> tmpPlain.outputStream().use { out -> RelaisCryptoPrimitives.decryptVaultStream(key, inp, out) } }
                    tmpPlain.inputStream().use { inp -> tmpRelv.outputStream().use { out -> RelaisCryptoPrimitives.encryptVaultStream(key, inp, out) } }
                    if (tmpRelv.length() > 9L && tmpRelv.renameTo(file)) migrated++ else runCatching { tmpRelv.delete() }
                } catch (_: Exception) {
                    runCatching { tmpRelv.delete() }
                } finally {
                    secureDelete(tmpPlain)
                }
            }
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
        return migrated
    }

    private fun secureDelete(canon: File): Boolean {
        val len = canon.length()
        if (len > 0L) {
            runCatching {
                RandomAccessFile(canon, "rw").use { raf ->
                    val zeros = ByteArray(4096)
                    var remaining = len
                    while (remaining > 0L) {
                        val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, chunk)
                        remaining -= chunk
                    }
                    raf.fd.sync()
                }
            }
        }
        return canon.delete()
    }
}
