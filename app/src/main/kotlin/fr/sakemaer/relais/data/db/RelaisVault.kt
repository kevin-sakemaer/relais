package fr.sakemaer.relais.data.db

import android.content.Context
import fr.sakemaer.relais.reticulum.security.AndroidKeystoreVault
import fr.sakemaer.relais.reticulum.security.EncryptedAttachmentVault
import fr.sakemaer.relais.reticulum.security.EnvelopeTextVault

/**
 * Dedicated AFU-compatible Keystore vault and encrypted attachment store for Relais.
 * Uses dedicated Relais Keystore aliases and allows background reception while locked.
 */
class RelaisVault(context: Context) {

    private val appContext = context.applicationContext

    val cipher = AndroidKeystoreVault(
        keyAlias = "RELAIS_AFU_VAULT_V1",
        spoolKeyAlias = "RELAIS_AFU_SPOOL_V1",
        requireUnlockedDevice = false,
    )

    val textEnvelope = EnvelopeTextVault(
        context = appContext,
        keystoreVault = cipher,
    )

    val attachments = EncryptedAttachmentVault(
        context = appContext,
        vault = cipher,
        dirName = "relais_attachments_v1",
        prefsName = "relais_attachment_key_v1",
    )

    fun encryptText(plain: String): String? = textEnvelope.encryptText(plain)

    fun decryptText(encoded: String?): String? = textEnvelope.decryptText(encoded)

    fun encryptBytes(plain: ByteArray): String? = cipher.encryptBytes(appContext, plain)

    fun decryptBytes(encoded: String?): ByteArray? = cipher.decryptBytes(appContext, encoded)

    fun isUserUnlocked(): Boolean = cipher.isUserUnlocked(appContext)
}
