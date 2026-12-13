package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Collections
import java.util.UUID

class DesktopVault(
    private val dirs: DesktopAppDirs,
    secretStore: DesktopSecretStore,
) {
    private val masterKey: ByteArray by lazy { secretStore.getOrCreateMasterKey() }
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

    fun saveAttachmentBytes(plainBytes: ByteArray): String {
        val file = File(dirs.vaultDir, "${UUID.randomUUID()}.bin")
        file.outputStream().use { out ->
            RelaisCryptoPrimitives.encryptStreamBlkVault1(masterKey, ByteArrayInputStream(plainBytes), out)
        }
        DesktopOsPaths.ensurePrivateFile(file, dirs.os)
        return file.name
    }

    fun readAttachmentBytes(vaultName: String): ByteArray? {
        if (vaultName.isBlank()) return null
        val file = File(dirs.vaultDir, File(vaultName).name)
        if (!file.isFile) return null
        return runCatching {
            val out = ByteArrayOutputStream(file.length().toInt().coerceAtLeast(256))
            file.inputStream().use { inp -> RelaisCryptoPrimitives.decryptStreamBlkVault1(masterKey, inp, out) }
            out.toByteArray()
        }.getOrNull()
    }

    fun deleteAttachment(vaultName: String) {
        if (vaultName.isBlank()) return
        runCatching { File(dirs.vaultDir, File(vaultName).name).delete() }
    }
}
