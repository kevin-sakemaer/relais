package fr.sakemaer.relais.reticulum.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Reusable AndroidKeyStore AES-256-GCM vault with API 26–37 compatibility guards.
 * Supports optional AFU-only operation (`requireUnlockedDevice = false`) for always-on
 * background messaging services, or lockscreen-gated decryption (`requireUnlockedDevice = true`).
 */
class AndroidKeystoreVault(
    private val keyAlias: String,
    private val spoolKeyAlias: String,
    private val requireUnlockedDevice: Boolean = false,
) {
    @Volatile
    private var cachedKey: SecretKey? = null

    @Volatile
    private var cachedSpoolKey: SecretKey? = null

    private val cipherLock = Any()
    private val decryptCacheLock = Any()
    private val decryptTextCache = object : LinkedHashMap<String, String>(
        MAX_DECRYPT_CACHE_ENTRIES,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_DECRYPT_CACHE_ENTRIES
    }

    fun clearDecryptionCache() {
        cachedKey = null
        cachedSpoolKey = null
        synchronized(decryptCacheLock) { decryptTextCache.clear() }
    }

    fun isUserUnlocked(context: Context): Boolean {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return false
        return um.isUserUnlocked
    }

    fun isVaultUnlocked(context: Context): Boolean {
        if (!isUserUnlocked(context)) return false
        if (!requireUnlockedDevice) return true
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
        return !km.isDeviceLocked
    }

    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val resolved = (ks.getKey(keyAlias, null) as? SecretKey)
            ?: generateKey(alias = keyAlias, unlockedDeviceRequired = requireUnlockedDevice, useStrongBox = true)
        cachedKey = resolved
        return resolved
    }

    private fun getOrCreateSpoolKey(): SecretKey {
        cachedSpoolKey?.let { return it }
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val resolved = (ks.getKey(spoolKeyAlias, null) as? SecretKey)
            ?: generateKey(alias = spoolKeyAlias, unlockedDeviceRequired = false, useStrongBox = true)
        cachedSpoolKey = resolved
        return resolved
    }

    private fun generateKey(
        alias: String,
        unlockedDeviceRequired: Boolean,
        useStrongBox: Boolean,
    ): SecretKey {
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setUnlockedDeviceRequired(unlockedDeviceRequired)
            if (useStrongBox) {
                runCatching { builder.setIsStrongBoxBacked(true) }
            }
        }
        return try {
            kg.init(builder.build())
            kg.generateKey()
        } catch (_: Exception) {
            if (!useStrongBox) throw IllegalStateException("KeyStore key generation failed for $alias")
            generateKey(alias = alias, unlockedDeviceRequired = unlockedDeviceRequired, useStrongBox = false)
        }
    }

    fun encryptBytes(context: Context, plain: ByteArray): String? {
        if (!isVaultUnlocked(context)) {
            clearDecryptionCache()
            return null
        }
        return encryptWithKey(PREFIX, { getOrCreateKey() }, { cachedKey = null }, plain)
    }

    fun decryptBytes(context: Context, encoded: String?): ByteArray? {
        if (encoded.isNullOrBlank()) return null
        if (!isVaultUnlocked(context)) {
            clearDecryptionCache()
            return null
        }
        if (!encoded.startsWith(PREFIX)) return null
        return decryptWithKey(PREFIX, { getOrCreateKey() }, { cachedKey = null }, encoded)
    }

    fun encryptText(context: Context, text: String): String? =
        encryptBytes(context, text.toByteArray(Charsets.UTF_8))

    fun encryptTextForStorage(context: Context, text: String): String? {
        if (isVaultUnlocked(context)) {
            encryptText(context, text)?.let { return it }
        }
        if (!isUserUnlocked(context)) return null
        return encryptWithKey(SPOOL_PREFIX, { getOrCreateSpoolKey() }, { cachedSpoolKey = null }, text.toByteArray(Charsets.UTF_8))
    }

    fun decryptText(context: Context, encoded: String?): String? {
        if (encoded == null) return null
        return when {
            encoded.startsWith(PREFIX) -> {
                if (!isVaultUnlocked(context)) {
                    clearDecryptionCache()
                    return null
                }
                synchronized(decryptCacheLock) { decryptTextCache[encoded]?.let { return it } }
                val plain = decryptBytes(context, encoded)?.toString(Charsets.UTF_8) ?: return null
                synchronized(decryptCacheLock) { decryptTextCache[encoded] = plain }
                plain
            }
            encoded.startsWith(SPOOL_PREFIX) -> {
                if (!isUserUnlocked(context)) return null
                synchronized(decryptCacheLock) { decryptTextCache[encoded]?.let { return it } }
                val plain = decryptWithKey(SPOOL_PREFIX, { getOrCreateSpoolKey() }, { cachedSpoolKey = null }, encoded)
                    ?.toString(Charsets.UTF_8) ?: return null
                synchronized(decryptCacheLock) { decryptTextCache[encoded] = plain }
                plain
            }
            else -> encoded
        }
    }

    private fun encryptWithKey(
        prefix: String,
        keySupplier: () -> SecretKey,
        invalidateCache: () -> Unit,
        plain: ByteArray,
    ): String? = synchronized(cipherLock) {
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            try {
                cipher.init(Cipher.ENCRYPT_MODE, keySupplier())
            } catch (_: Exception) {
                runCatching { Thread.sleep(25L) }
                invalidateCache()
                cipher.init(Cipher.ENCRYPT_MODE, keySupplier())
            }
            val iv = cipher.iv
            val ct = cipher.doFinal(plain)
            val packed = ByteBuffer.allocate(1 + iv.size + ct.size)
                .put(iv.size.toByte())
                .put(iv)
                .put(ct)
                .array()
            prefix + Base64.encodeToString(packed, Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun decryptWithKey(
        prefix: String,
        keySupplier: () -> SecretKey,
        invalidateCache: () -> Unit,
        encoded: String,
    ): ByteArray? = synchronized(cipherLock) {
        runCatching {
            val raw = Base64.decode(encoded.removePrefix(prefix), Base64.NO_WRAP)
            if (raw.size < 2 + GCM_IV_LEN) return@runCatching null
            val ivLen = raw[0].toInt() and 0xFF
            if (ivLen != GCM_IV_LEN || raw.size <= 1 + ivLen) return@runCatching null
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ct = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            try {
                cipher.init(Cipher.DECRYPT_MODE, keySupplier(), GCMParameterSpec(GCM_TAG_BITS, iv))
            } catch (_: Exception) {
                runCatching { Thread.sleep(25L) }
                invalidateCache()
                cipher.init(Cipher.DECRYPT_MODE, keySupplier(), GCMParameterSpec(GCM_TAG_BITS, iv))
            }
            cipher.doFinal(ct)
        }.getOrNull()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val PREFIX = "BLKRNSV1:"
        const val SPOOL_PREFIX = "BLKRNSL1:"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_DECRYPT_CACHE_ENTRIES = 4096
    }
}
