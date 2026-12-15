package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.desktop.platform.DesktopAppDirs
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedMessage
import java.io.File
import java.util.UUID

internal class DesktopAttachmentExportHelper(
    private val dirs: DesktopAppDirs,
    private val vault: DesktopVault,
    private val platform: DesktopPlatformActions,
) {
    fun saveTo(msg: SharedMessage, destFile: File, onToast: (String) -> Unit) {
        if (vault.exportAttachmentToFile(msg.attachmentPath, destFile)) {
            onToast("Saved: ${destFile.name}")
        } else {
            onToast("Failed to save ${destFile.name}")
        }
    }

    fun openExternally(msg: SharedMessage, onToast: (String) -> Unit) {
        DesktopOsPaths.ensurePrivateDir(dirs.exportCacheDir, dirs.os)
        DesktopOsPaths.pruneExportCache(dirs.exportCacheDir)
        val safeName = DesktopOsPaths.buildSafeExportFileName(msg.attachmentName, msg.attachmentMime, msg.kind.name)
        val target = File(dirs.exportCacheDir, "${UUID.randomUUID().toString().take(8)}_$safeName")
        if (!vault.exportAttachmentToFile(msg.attachmentPath, target)) {
            onToast("Unable to decrypt attachment")
            return
        }
        if (!platform.openFileExternally(target)) {
            onToast("No external application found for $safeName")
        }
    }
}
