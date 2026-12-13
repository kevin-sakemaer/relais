package fr.sakemaer.relais.reticulum.security

import android.content.Context
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Encrypted attachment vault (`BLKVAULT1` stream encryption wrapped with [AndroidKeystoreVault]).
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

    private fun getOrCreateMasterKey32(): ByteArray? {
        if (!vault.isVaultUnlocked(appContext)) return null
        val wrapped = prefs.getString("wrapped_master_key", null)
        if (!wrapped.isNullOrBlank()) {
            val unwrapped = vault.decryptBytes(appContext, wrapped) ?: return null
            if (unwrapped.size == 32) return unwrapped
            RelaisCryptoPrimitives.wipeBytes(unwrapped)
            return null
        }
        val key = RelaisCryptoPrimitives.randomBytes(32)
        val sealed = vault.encryptBytes(appContext, key)
        if (sealed == null || !prefs.edit().putString("wrapped_master_key", sealed).commit()) {
            RelaisCryptoPrimitives.wipeBytes(key)
            return null
        }
        return key
    }

    fun storeBytes(extension: String, plainBytes: ByteArray): String? {
        val key = getOrCreateMasterKey32() ?: return null
        val safeExt = extension.replace(Regex("[^a-zA-Z0-9]"), "").ifBlank { "bin" }.take(8)
        val file = File(vaultDir, "${UUID.randomUUID()}.$safeExt.blkv")
        return try {
            file.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptStreamBlkVault1(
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
        val file = File(vaultDir, "${UUID.randomUUID()}.$safeExt.blkv")
        return try {
            file.outputStream().use { out ->
                RelaisCryptoPrimitives.encryptStreamBlkVault1(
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
                RelaisCryptoPrimitives.decryptStreamBlkVault1(key32 = key, input = input, output = baos)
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
                    RelaisCryptoPrimitives.decryptStreamBlkVault1(key32 = key, input = input, output = out)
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

    fun deleteFile(path: String): Boolean {
        if (path.isBlank()) return false
        return runCatching {
            val baseCanon = vaultDir.canonicalFile
            val canon = File(path).canonicalFile
            val prefix = baseCanon.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
            if (!canon.path.startsWith(prefix) || !canon.isFile) return@runCatching false
            val len = canon.length()
            if (len > 0L) {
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
            canon.delete()
        }.getOrDefault(false)
    }
}
