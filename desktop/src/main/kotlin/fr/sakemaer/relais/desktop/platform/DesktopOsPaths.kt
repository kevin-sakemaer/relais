package fr.sakemaer.relais.desktop.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.Locale

enum class DesktopOsKind {
    LINUX,
    MACOS,
    WINDOWS,
}

data class DesktopAppDirs(
    val os: DesktopOsKind,
    val dataDir: File,
    val dbFile: File,
    val vaultDir: File,
    val tileCacheDir: File,
    val keyFallbackFile: File,
    val exportCacheDir: File = File(dataDir, "exports"),
)

object DesktopOsPaths {

    fun detectOs(osName: String = System.getProperty("os.name").orEmpty()): DesktopOsKind {
        val lower = osName.lowercase(Locale.ROOT)
        return when {
            lower.contains("mac") || lower.contains("darwin") -> DesktopOsKind.MACOS
            lower.contains("win") -> DesktopOsKind.WINDOWS
            else -> DesktopOsKind.LINUX
        }
    }

    fun resolveAppDirs(
        overrideDir: String? = System.getenv("RELAIS_DATA_DIR"),
        osName: String = System.getProperty("os.name").orEmpty(),
        userHome: String = System.getProperty("user.home").orEmpty(),
        xdgDataHome: String? = System.getenv("XDG_DATA_HOME"),
        winAppData: String? = System.getenv("APPDATA"),
    ): DesktopAppDirs {
        val os = detectOs(osName)
        val root = when {
            !overrideDir.isNullOrBlank() -> File(overrideDir.trim())
            os == DesktopOsKind.MACOS -> File(userHome, "Library/Application Support/Relais")
            os == DesktopOsKind.WINDOWS -> {
                val base = winAppData?.takeIf { it.isNotBlank() } ?: File(userHome, "AppData/Roaming").path
                File(base, "Relais")
            }
            else -> {
                val base = xdgDataHome?.takeIf { it.isNotBlank() } ?: File(userHome, ".local/share").path
                File(base, "relais")
            }
        }
        val vaultDir = File(root, "vault")
        val tileCacheDir = File(root, "tiles")
        val exportCacheDir = File(root, "exports")
        ensurePrivateDir(root, os)
        ensurePrivateDir(vaultDir, os)
        ensurePrivateDir(tileCacheDir, os)
        ensurePrivateDir(exportCacheDir, os)
        return DesktopAppDirs(
            os = os,
            dataDir = root,
            dbFile = File(root, "relais.db"),
            vaultDir = vaultDir,
            tileCacheDir = tileCacheDir,
            keyFallbackFile = File(root, "vault_master.key"),
            exportCacheDir = exportCacheDir,
        )
    }

    fun ensurePrivateDir(dir: File, os: DesktopOsKind) {
        if (!dir.exists()) dir.mkdirs()
        if (os != DesktopOsKind.WINDOWS) {
            runCatching {
                Files.setPosixFilePermissions(
                    dir.toPath(),
                    setOf(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE,
                    ),
                )
            }
        }
    }

    fun ensurePrivateFile(file: File, os: DesktopOsKind) {
        if (os != DesktopOsKind.WINDOWS && file.exists()) {
            runCatching {
                Files.setPosixFilePermissions(
                    file.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                )
            }
        }
    }

    fun buildSafeExportFileName(rawName: String, mime: String, kindName: String): String {
        val baseOnly = rawName.trim().substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
            .trim('_')
        val cleanBase = baseOnly.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "relais_media"
        if (cleanBase.contains('.') && cleanBase.substringAfterLast('.').length in 1..8) {
            return cleanBase
        }
        val m = mime.trim().lowercase(Locale.ROOT)
        val ext = when {
            m.contains("mp4") -> "mp4"
            m.contains("webm") -> "webm"
            m.contains("matroska") || m.contains("mkv") -> "mkv"
            m.contains("quicktime") || m.contains("mov") -> "mov"
            m.startsWith("video/") -> "mp4"
            m.contains("png") -> "png"
            m.contains("webp") -> "webp"
            m.startsWith("image/") -> "jpg"
            m.contains("ogg") -> "ogg"
            kindName.equals("VIDEO", ignoreCase = true) -> "mp4"
            kindName.equals("IMAGE", ignoreCase = true) -> "jpg"
            kindName.equals("AUDIO", ignoreCase = true) -> "ogg"
            else -> "bin"
        }
        return "$cleanBase.$ext"
    }

    fun pruneExportCache(exportDir: File, maxAgeMs: Long = 3_600_000L, nowMs: Long = System.currentTimeMillis()) {
        val cutoff = nowMs - maxAgeMs
        exportDir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() in 1 until cutoff) {
                runCatching { f.delete() }
            }
        }
    }
}
