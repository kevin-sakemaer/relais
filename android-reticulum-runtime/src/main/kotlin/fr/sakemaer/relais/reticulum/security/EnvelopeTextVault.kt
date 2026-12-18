package fr.sakemaer.relais.reticulum.security

import android.content.Context
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.util.Base64

/**
 * Hardware-backed AES-256-GCM envelope vault for high-frequency DB text fields (`RELTXT1:`).
 *
 * Wraps a single 32-byte data-encryption key (DEK) with [AndroidKeystoreVault] once per unlock
 * session and keeps that DEK + LRU plaintext cache in memory while the device is unlocked so
 * message rows decrypt in microseconds without per-field StrongBox/Keystore IPC stalls.
 */
class EnvelopeTextVault(
    context: Context,
    private val keystoreVault: AndroidKeystoreVault,
    prefsName: String = DEFAULT_PREFS_NAME,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val dekLock = Any()
    private val cacheLock = Any()

    @Volatile
    private var cachedDek: ByteArray? = null

    private val decryptCache = object : LinkedHashMap<String, String>(
        MAX_DECRYPT_CACHE_ENTRIES,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_DECRYPT_CACHE_ENTRIES
    }

    fun clearCache() {
        synchronized(dekLock) {
            cachedDek?.let { RelaisCryptoPrimitives.wipeBytes(it) }
            cachedDek = null
        }
        synchronized(cacheLock) { decryptCache.clear() }
    }

    fun isEnvelopeReady(): Boolean = getOrCreateDek32() != null

    fun encryptWithEnvelopeOnly(plain: String): String? {
        if (plain.isEmpty()) return ""
        val dek = getOrCreateDek32() ?: return null
        val encoded = encryptEnvelope(dek, plain)
        synchronized(cacheLock) { decryptCache[encoded] = plain }
        return encoded
    }

    fun encryptText(plain: String): String? {
        if (plain.isEmpty()) return ""
        encryptWithEnvelopeOnly(plain)?.let { return it }
        return keystoreVault.encryptTextForStorage(appContext, plain)
    }

    fun decryptText(encoded: String?): String? {
        if (encoded == null) return null
        if (encoded.isEmpty()) return ""
        if (!encoded.startsWith(ENVELOPE_PREFIX)) {
            return keystoreVault.decryptText(appContext, encoded)
        }
        synchronized(cacheLock) { decryptCache[encoded]?.let { return it } }
        val dek = getOrCreateDek32() ?: return null
        val plain = decryptEnvelope(dek, encoded) ?: return null
        synchronized(cacheLock) { decryptCache[encoded] = plain }
        return plain
    }

    private fun getOrCreateDek32(): ByteArray? {
        if (!keystoreVault.isVaultUnlocked(appContext)) {
            clearCache()
            return null
        }
        synchronized(dekLock) {
            cachedDek?.let { return it }
            val wrapped = prefs.getString(KEY_WRAPPED_DEK, null)
            if (!wrapped.isNullOrBlank()) {
                val unwrapped = keystoreVault.decryptBytes(appContext, wrapped)
                if (unwrapped != null && unwrapped.size == RelaisCryptoPrimitives.KEY_BYTES) {
                    cachedDek = unwrapped
                    return unwrapped
                }
                RelaisCryptoPrimitives.wipeBytes(unwrapped)
                return null
            }
            val fresh = RelaisCryptoPrimitives.randomBytes(RelaisCryptoPrimitives.KEY_BYTES)
            val sealed = keystoreVault.encryptBytes(appContext, fresh)
            if (sealed == null || !prefs.edit().putString(KEY_WRAPPED_DEK, sealed).commit()) {
                RelaisCryptoPrimitives.wipeBytes(fresh)
                return null
            }
            cachedDek = fresh
            return fresh
        }
    }

    companion object {
        const val ENVELOPE_PREFIX = "RELTXT1:"
        private const val DEFAULT_PREFS_NAME = "relais_text_dek_v1"
        private const val KEY_WRAPPED_DEK = "wrapped_text_dek"
        private const val MAX_DECRYPT_CACHE_ENTRIES = 4096

        fun encryptEnvelope(dek32: ByteArray, plain: String): String {
            if (plain.isEmpty()) return ""
            val cipherBytes = RelaisCryptoPrimitives.aesGcmEncrypt(
                key32 = dek32,
                plain = plain.toByteArray(Charsets.UTF_8),
            )
            return ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(cipherBytes)
        }

        fun decryptEnvelope(dek32: ByteArray, encoded: String): String? {
            if (!encoded.startsWith(ENVELOPE_PREFIX)) return null
            return runCatching {
                val raw = Base64.getDecoder().decode(encoded.removePrefix(ENVELOPE_PREFIX))
                val plain = RelaisCryptoPrimitives.aesGcmDecrypt(key32 = dek32, ivAndCipher = raw)
                String(plain, Charsets.UTF_8)
            }.getOrNull()
        }

        fun isLegacyKeystoreCiphertext(encoded: String?): Boolean =
            !encoded.isNullOrEmpty() &&
                (encoded.startsWith(AndroidKeystoreVault.PREFIX) ||
                    encoded.startsWith(AndroidKeystoreVault.SPOOL_PREFIX))
    }
}
