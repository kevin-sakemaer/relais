package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Stores and retrieves the 256-bit local vault master key using OS-native secret storage:
 * - Linux: Freedesktop Secret Service (`secret-tool`) when available
 * - macOS: Keychain (`security`)
 * - Windows: DPAPI via PowerShell `ProtectedData`
 * Falls back cleanly to a `0600` POSIX-protected key file in headless/containerized environments.
 */
class DesktopSecretStore(
    private val dirs: DesktopAppDirs,
    private val useOsBackend: Boolean = true,
) {
    @Synchronized
    fun getOrCreateMasterKey(): ByteArray {
        loadFromOsBackend()?.let { return it }
        loadFromFallbackFile()?.let { key ->
            if (useOsBackend) storeInOsBackend(key)
            return key
        }
        val fresh = RelaisCryptoPrimitives.randomBytes(RelaisCryptoPrimitives.KEY_BYTES)
        val storedOs = if (useOsBackend) storeInOsBackend(fresh) else false
        if (!storedOs) {
            writeFallbackFile(fresh)
        } else {
            // Also persist fallback only if OS backend cannot reload right away
            if (loadFromOsBackend() == null) writeFallbackFile(fresh)
        }
        return fresh
    }

    private fun loadFromFallbackFile(): ByteArray? {
        val f = dirs.keyFallbackFile
        if (!f.isFile) return null
        return runCatching {
            val bytes = Base64.getDecoder().decode(f.readText(Charsets.UTF_8).trim())
            if (bytes.size == RelaisCryptoPrimitives.KEY_BYTES) bytes else null
        }.getOrNull()
    }

    private fun writeFallbackFile(key: ByteArray) {
        dirs.keyFallbackFile.parentFile?.mkdirs()
        dirs.keyFallbackFile.writeText(Base64.getEncoder().encodeToString(key), Charsets.UTF_8)
        DesktopOsPaths.ensurePrivateFile(dirs.keyFallbackFile, dirs.os)
    }

    private fun loadFromOsBackend(): ByteArray? {
        if (!useOsBackend) return null
        val encoded = when (dirs.os) {
            DesktopOsKind.LINUX -> runCmd(listOf("secret-tool", "lookup", "app", "fr.sakemaer.relais", "key", "vault_master"))
            DesktopOsKind.MACOS -> runCmd(listOf("security", "find-generic-password", "-a", "relais", "-s", "fr.sakemaer.relais.vault", "-w"))
            DesktopOsKind.WINDOWS -> {
                val dpapiFile = File(dirs.dataDir, "vault_master.dpapi")
                if (!dpapiFile.isFile) null else runCmd(
                    listOf(
                        "powershell", "-NoProfile", "-Command",
                        "Add-Type -AssemblyName System.Security; " +
                            "\$b=[Convert]::FromBase64String((Get-Content -Raw '${dpapiFile.absolutePath.replace("'", "''")}')); " +
                            "\$u=[System.Security.Cryptography.ProtectedData]::Unprotect(\$b,\$null,'CurrentUser'); " +
                            "[Convert]::ToBase64String(\$u)",
                    ),
                )
            }
        } ?: return null
        return runCatching {
            val decoded = Base64.getDecoder().decode(encoded.trim())
            if (decoded.size == RelaisCryptoPrimitives.KEY_BYTES) decoded else null
        }.getOrNull()
    }

    private fun storeInOsBackend(key: ByteArray): Boolean {
        if (!useOsBackend) return false
        val b64 = Base64.getEncoder().encodeToString(key)
        return when (dirs.os) {
            DesktopOsKind.LINUX -> runCmdWithStdin(
                listOf("secret-tool", "store", "--label=Relais Vault Key", "app", "fr.sakemaer.relais", "key", "vault_master"),
                b64,
            )
            DesktopOsKind.MACOS -> runCmd(
                listOf("security", "add-generic-password", "-U", "-a", "relais", "-s", "fr.sakemaer.relais.vault", "-w", b64),
            ) != null
            DesktopOsKind.WINDOWS -> {
                val dpapiFile = File(dirs.dataDir, "vault_master.dpapi")
                val out = runCmd(
                    listOf(
                        "powershell", "-NoProfile", "-Command",
                        "Add-Type -AssemblyName System.Security; " +
                            "\$raw=[Convert]::FromBase64String('$b64'); " +
                            "\$p=[System.Security.Cryptography.ProtectedData]::Protect(\$raw,\$null,'CurrentUser'); " +
                            "[Convert]::ToBase64String(\$p)",
                    ),
                )?.trim()
                if (!out.isNullOrBlank()) {
                    dpapiFile.writeText(out, Charsets.UTF_8)
                    true
                } else false
            }
        }
    }

    private fun runCmd(cmd: List<String>): String? = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
        if (!p.waitFor(3, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return null
        }
        if (p.exitValue() == 0) p.inputStream.bufferedReader().readText() else null
    }.getOrNull()

    private fun runCmdWithStdin(cmd: List<String>, input: String): Boolean = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(false).start()
        p.outputStream.bufferedWriter().use { it.write(input) }
        if (!p.waitFor(3, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return false
        }
        p.exitValue() == 0
    }.getOrDefault(false)
}
