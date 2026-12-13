package fr.sakemaer.relais.features.settings.data

import android.content.Context
import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.features.settings.domain.repository.ApkShareGateway
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.service.RelaisOutboundGateway

class RelaisApkShareGateway(
    private val context: Context,
    private val vault: RelaisVault,
    private val outboundGateway: RelaisOutboundGateway,
) : ApkShareGateway {
    override fun shareInstalledApk(): Boolean {
        val exported = RelaisApkShareHelper.prepareExportedApk(context) ?: return false
        return RelaisApkShareHelper.launchShareChooser(context, exported)
    }

    override fun sendInstalledApkToContact(recipientDestHash: String): Boolean {
        val clean = LxmaUriCodec.normalizeDestHashHex(recipientDestHash) ?: return false
        val exported = RelaisApkShareHelper.prepareExportedApk(context) ?: return false
        val storedPath = runCatching {
            exported.inputStream().use { vault.attachments.storeStream("apk", it) }
        }.getOrNull() ?: return false
        outboundGateway.sendMediaMessage(
            conversationId = clean,
            isGroup = false,
            kind = MessageKind.FILE,
            attachmentPath = storedPath,
            attachmentMime = "application/vnd.android.package-archive",
            attachmentName = exported.name,
            attachmentSizeBytes = exported.length(),
        )
        return true
    }
}
