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
        ensurePrivateDir(root, os)
        ensurePrivateDir(vaultDir, os)
        ensurePrivateDir(tileCacheDir, os)
        return DesktopAppDirs(
            os = os,
            dataDir = root,
            dbFile = File(root, "relais.db"),
            vaultDir = vaultDir,
            tileCacheDir = tileCacheDir,
            keyFallbackFile = File(root, "vault_master.key"),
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
}
