package fr.sakemaer.relais.features.settings.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import fr.sakemaer.relais.R
import java.io.File

internal fun buildExportApkFileName(versionName: String?): String {
    val clean = versionName
        .orEmpty()
        .trim()
        .replace(Regex("[^A-Za-z0-9._-]+"), "-")
        .trim('-')
    return if (clean.isEmpty()) "Relais.apk" else "Relais-$clean.apk"
}

internal fun copyApkIfNeeded(
    sourceApk: File,
    exportDir: File,
    targetFileName: String,
): File? {
    if (!sourceApk.isFile || !sourceApk.canRead()) return null
    if (!exportDir.exists() && !exportDir.mkdirs()) return null

    // Clean up older exported APK versions so cache doesn't grow across upgrades
    exportDir.listFiles()?.forEach { f ->
        if (f.isFile && f.name.startsWith("Relais") && f.name.endsWith(".apk") && f.name != targetFileName) {
            runCatching { f.delete() }
        }
    }

    val target = File(exportDir, targetFileName)
    val needsCopy = !target.isFile ||
        target.length() != sourceApk.length() ||
        target.lastModified() < sourceApk.lastModified()
    if (!needsCopy) return target

    val temp = File(exportDir, "$targetFileName.tmp")
    return try {
        sourceApk.inputStream().use { inp ->
            temp.outputStream().use { out -> inp.copyTo(out) }
        }
        temp.setLastModified(sourceApk.lastModified().coerceAtLeast(1L))
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        target.setLastModified(sourceApk.lastModified().coerceAtLeast(1L))
        target.takeIf { it.isFile && it.length() > 0L }
    } catch (_: Exception) {
        runCatching { temp.delete() }
        null
    }
}

object RelaisApkShareHelper {

    fun prepareExportedApk(context: Context): File? {
        val sourcePath = context.applicationInfo?.sourceDir ?: return null
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        val exportDir = File(context.cacheDir, "relais_export")
        val fileName = buildExportApkFileName(versionName)
        return copyApkIfNeeded(File(sourcePath), exportDir, fileName)
    }

    fun launchShareChooser(context: Context, exportedApk: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", exportedApk)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, exportedApk.name)
            clipData = ClipData.newRawUri("Relais APK", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, context.getString(R.string.settings_share_apk_chooser)).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}
