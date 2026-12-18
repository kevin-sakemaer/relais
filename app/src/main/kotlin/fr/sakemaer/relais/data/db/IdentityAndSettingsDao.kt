package fr.sakemaer.relais.data.db

import android.content.ContentValues
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.features.location.domain.model.LiveLocationInterval
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.ui.theme.ThemeMode
import fr.sakemaer.relais.reticulum.rns.RnsDestination

class IdentityAndSettingsDao(private val db: RelaisDatabase) {

    fun getLocalIdentityRow(): LocalIdentityRow? {
        db.readableDatabase.rawQuery(
            """
            SELECT display_name, avatar_path, identity_hash, lxmf_dest_hash, public_key_hex,
                   enc_priv_key, onboarding_done, created_at_ms
            FROM local_identity WHERE id = 1
            """.trimIndent(),
            null,
        ).use { c ->
            if (!c.moveToFirst()) return null
            return LocalIdentityRow(
                displayName = c.getString(0),
                avatarPath = c.getString(1),
                identityHash = c.getString(2),
                lxmfDestHash = c.getString(3),
                publicKeyHex = c.getString(4),
                encPrivKey = c.getString(5),
                onboardingDone = c.getInt(6) == 1,
                createdAtMs = c.getLong(7),
            )
        }
    }

    fun isOnboardingDone(): Boolean = getLocalIdentityRow()?.onboardingDone == true

    fun resolveOrCreateIdentity(displayName: String = "Relais"): RnsIdentity? {
        val existing = getLocalIdentityRow()
        if (existing != null) {
            val privHex = db.vault.decryptText(existing.encPrivKey) ?: return null
            val privBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(privHex) }.getOrNull() ?: return null
            return try {
                if (privBytes.size == RnsIdentity.PRIVATE_KEY_BYTES) RnsIdentity.fromPrivateKey(privBytes) else null
            } finally {
                RelaisCryptoPrimitives.wipeBytes(privBytes)
            }
        }
        val created = RnsIdentity.generate()
        val privBytes = created.getPrivateKeyBytes()
        val privHex = RelaisCryptoPrimitives.toHexLower(privBytes)
        RelaisCryptoPrimitives.wipeBytes(privBytes)
        val sealed = db.vault.encryptText(privHex)
        if (sealed == null) {
            created.wipe()
            return null
        }
        val lxmfHash = RelaisCryptoPrimitives.toHexLower(
            RnsDestination.destinationHash(created, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
        )
        val cv = ContentValues().apply {
            put("id", 1)
            put("display_name", displayName.trim().ifBlank { "Relais" })
            put("avatar_path", "")
            put("identity_hash", created.hexHash)
            put("lxmf_dest_hash", lxmfHash)
            put("public_key_hex", RelaisCryptoPrimitives.toHexLower(created.publicKey))
            put("enc_priv_key", sealed)
            put("onboarding_done", 0)
            put("created_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("local_identity", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
        db.notifyChanged("identity")
        return created
    }

    fun saveImportedIdentity(identity: RnsIdentity, displayName: String, markOnboarded: Boolean): Boolean {
        val privBytes = identity.getPrivateKeyBytes()
        val privHex = RelaisCryptoPrimitives.toHexLower(privBytes)
        RelaisCryptoPrimitives.wipeBytes(privBytes)
        val sealed = db.vault.encryptText(privHex) ?: return false
        val lxmfHash = RelaisCryptoPrimitives.toHexLower(
            RnsDestination.destinationHash(identity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
        )
        val cv = ContentValues().apply {
            put("id", 1)
            put("display_name", displayName.trim().ifBlank { "Relais" })
            put("avatar_path", "")
            put("identity_hash", identity.hexHash)
            put("lxmf_dest_hash", lxmfHash)
            put("public_key_hex", RelaisCryptoPrimitives.toHexLower(identity.publicKey))
            put("enc_priv_key", sealed)
            put("onboarding_done", if (markOnboarded) 1 else 0)
            put("created_at_ms", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("local_identity", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("identity")
        return true
    }

    fun updateProfile(displayName: String, avatarPath: String? = null, markOnboarded: Boolean? = null) {
        val cv = ContentValues().apply {
            put("display_name", displayName.trim().ifBlank { "Relais" })
            if (avatarPath != null) put("avatar_path", avatarPath)
            if (markOnboarded != null) put("onboarding_done", if (markOnboarded) 1 else 0)
        }
        db.writableDatabase.update("local_identity", cv, "id = 1", null)
        db.notifyChanged("identity")
    }

    fun getSetting(key: String, default: String = ""): String {
        db.readableDatabase.rawQuery("SELECT v FROM settings WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else default
        }
    }

    fun getAllSettings(): Map<String, String> {
        val out = HashMap<String, String>()
        db.readableDatabase.rawQuery("SELECT k, v FROM settings", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    fun putSetting(key: String, value: String) {
        val cv = ContentValues().apply {
            put("k", key)
            put("v", value)
        }
        db.writableDatabase.insertWithOnConflict("settings", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        db.notifyChanged("settings")
    }

    fun getPrivacySettings(): PrivacySettings = PrivacySettings(
        allowUnknownMessages = getSetting(KEY_ALLOW_UNKNOWN_MESSAGES, "0") == "1",
        allowUnknownCalls = getSetting(KEY_ALLOW_UNKNOWN_CALLS, "0") == "1",
        typingIndicatorsEnabled = getSetting(KEY_TYPING_INDICATORS, "1") == "1",
    )

    fun setAllowUnknownMessages(allowed: Boolean) = putSetting(KEY_ALLOW_UNKNOWN_MESSAGES, if (allowed) "1" else "0")

    fun setAllowUnknownCalls(allowed: Boolean) = putSetting(KEY_ALLOW_UNKNOWN_CALLS, if (allowed) "1" else "0")

    fun setTypingIndicatorsEnabled(enabled: Boolean) = putSetting(KEY_TYPING_INDICATORS, if (enabled) "1" else "0")

    fun getThemeMode(): ThemeMode = ThemeMode.fromCode(getSetting(KEY_THEME_MODE, ThemeMode.SYSTEM.code))

    fun setThemeMode(mode: ThemeMode) = putSetting(KEY_THEME_MODE, mode.code)

    fun isDynamicColorsEnabled(): Boolean = getSetting(KEY_DYNAMIC_COLORS, "1") == "1"

    fun setDynamicColorsEnabled(enabled: Boolean) = putSetting(KEY_DYNAMIC_COLORS, if (enabled) "1" else "0")

    fun isEcoEnergyMode(): Boolean = getSetting(KEY_ENERGY_MODE, "realtime") == "eco"

    fun setEcoEnergyMode(eco: Boolean) = putSetting(KEY_ENERGY_MODE, if (eco) "eco" else "realtime")

    fun getLiveLocationInterval(): LiveLocationInterval =
        LiveLocationInterval.fromSeconds(getSetting(KEY_LIVE_LOCATION_INTERVAL_SEC, "").toIntOrNull())

    fun setLiveLocationInterval(interval: LiveLocationInterval) =
        putSetting(KEY_LIVE_LOCATION_INTERVAL_SEC, interval.seconds.toString())

    fun getMediaQualityMode(): fr.sakemaer.relais.features.media.domain.MediaQualityMode =
        fr.sakemaer.relais.features.media.domain.MediaQualityMode.fromCode(
            getSetting(fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.SETTING_KEY),
        )

    fun setMediaQualityMode(mode: fr.sakemaer.relais.features.media.domain.MediaQualityMode) =
        putSetting(fr.sakemaer.relais.features.media.domain.MediaQualityPolicy.SETTING_KEY, mode.code)

    companion object {
        const val KEY_ALLOW_UNKNOWN_MESSAGES = "privacy_allow_unknown_messages"
        const val KEY_ALLOW_UNKNOWN_CALLS = "privacy_allow_unknown_calls"
        const val KEY_TYPING_INDICATORS = "privacy_typing_indicators"
        const val KEY_THEME_MODE = "ui_theme_mode"
        const val KEY_DYNAMIC_COLORS = "ui_dynamic_colors"
        const val KEY_ENERGY_MODE = "bg_energy_mode"
        const val KEY_LIVE_LOCATION_INTERVAL_SEC = "live_location_interval_sec"
        const val KEY_PROPAGATION_MODE = "propagation_mode"
        const val KEY_PROPAGATION_NODE = "propagation_node_hash"
        const val KEY_CALL_MODE = "lxst_call_mode"
        const val KEY_CALL_PROFILE = "lxst_call_profile"
    }
}
