package fr.sakemaer.relais.desktop.platform

import fr.sakemaer.relais.features.messaging.domain.MessageLinkParser
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.SystemTray
import java.awt.Toolkit
import java.awt.TrayIcon
import java.awt.datatransfer.StringSelection
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

class DesktopPlatformActions(
    private val dirs: DesktopAppDirs,
    private val notificationsEnabled: Boolean = System.getProperty("relais.disableOsNotifications") != "true",
    private val notificationDispatcher: ((title: String, body: String, critical: Boolean, syncKey: String) -> Unit)? = null,
) {
    fun copyToClipboard(text: String) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }

    fun pickOpenFile(title: String = "Select file"): File? {
        var result: File? = null
        val task = {
            result = runCatching {
                val dlg = FileDialog(null as Frame?, title, FileDialog.LOAD)
                dlg.isVisible = true
                if (dlg.file != null) File(dlg.directory, dlg.file) else null
            }.getOrNull() ?: runCatching {
                val chooser = JFileChooser()
                chooser.dialogTitle = title
                if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
            }.getOrNull()
        }
        if (SwingUtilities.isEventDispatchThread()) task() else runCatching { SwingUtilities.invokeAndWait(task) }
        return result
    }

    fun pickSaveFile(defaultName: String, title: String = "Save file"): File? {
        var result: File? = null
        val task = {
            result = runCatching {
                val dlg = FileDialog(null as Frame?, title, FileDialog.SAVE)
                dlg.file = defaultName
                dlg.isVisible = true
                if (dlg.file != null) File(dlg.directory, dlg.file) else null
            }.getOrNull() ?: runCatching {
                val chooser = JFileChooser()
                chooser.dialogTitle = title
                chooser.selectedFile = File(defaultName)
                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
            }.getOrNull()
        }
        if (SwingUtilities.isEventDispatchThread()) task() else runCatching { SwingUtilities.invokeAndWait(task) }
        return result
    }

    fun openFileExternally(file: File): Boolean {
        if (!file.isFile) return false
        if (dirs.os == DesktopOsKind.LINUX) {
            val xdgOk = runCatching {
                ProcessBuilder("xdg-open", file.absolutePath)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                true
            }.getOrDefault(false)
            if (xdgOk) return true
        }
        val awtOk = runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file)
                true
            } else false
        }.getOrDefault(false)
        if (awtOk) return true
        return runCatching {
            val cmd = when (dirs.os) {
                DesktopOsKind.MACOS -> listOf("open", file.absolutePath)
                DesktopOsKind.WINDOWS -> listOf("cmd", "/c", "start", "", file.absolutePath)
                DesktopOsKind.LINUX -> listOf("xdg-open", file.absolutePath)
            }
            ProcessBuilder(cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)
    }

    fun openUrl(url: String): Boolean {
        val safeUrl = MessageLinkParser.normalizeBrowserUrl(url) ?: return false
        if (dirs.os == DesktopOsKind.LINUX) {
            val xdgOk = runCatching {
                ProcessBuilder("xdg-open", safeUrl)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                true
            }.getOrDefault(false)
            if (xdgOk) return true
        }
        val awtOk = runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(safeUrl))
                true
            } else false
        }.getOrDefault(false)
        if (awtOk) return true
        return runCatching {
            val cmd = when (dirs.os) {
                DesktopOsKind.LINUX -> listOf("xdg-open", safeUrl)
                DesktopOsKind.MACOS -> listOf("open", safeUrl)
                DesktopOsKind.WINDOWS -> listOf("cmd", "/c", "start", "", safeUrl)
            }
            ProcessBuilder(cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)
    }

    private var trayIcon: TrayIcon? = null

    fun notifyMessage(title: String, body: String, convKey: String = "") {
        if (!notificationsEnabled) return
        val cleanTitle = title.trim().ifBlank { "Relais" }
        val compact = body.replace('\r', ' ').replace('\n', ' ').trim().take(140)
        notificationDispatcher?.invoke(cleanTitle, compact, false, convKey)
            ?: dispatchOsNotification(title = cleanTitle, body = compact, critical = false, syncKey = convKey)
    }

    fun notifyIncomingCall(callerLabel: String) {
        if (!notificationsEnabled) return
        val cleanCaller = callerLabel.trim().ifBlank { "Relais" }
        val body = "$cleanCaller — Incoming voice call"
        notificationDispatcher?.invoke("Relais", body, true, "call")
            ?: dispatchOsNotification(title = "Relais", body = body, critical = true, syncKey = "call")
    }

    private fun dispatchOsNotification(title: String, body: String, critical: Boolean, syncKey: String) {
        runCatching {
            when (dirs.os) {
                DesktopOsKind.LINUX -> {
                    Thread({
                        runCatching {
                            val cmd = mutableListOf("notify-send", "-a", "Relais")
                            if (critical) cmd += listOf("-u", "critical")
                            if (syncKey.isNotBlank()) cmd += listOf("-h", "string:x-canonical-private-synchronous:relais-${syncKey.lowercase().hashCode()}")
                            cmd += "--"
                            cmd += title
                            cmd += body
                            val notifyOk = runCatching {
                                val p = ProcessBuilder(cmd)
                                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                                    .start()
                                p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0
                            }.getOrDefault(false)
                            if (!notifyOk) {
                                val urgency = if (critical) 2 else 1
                                ProcessBuilder(
                                    "gdbus", "call", "--session",
                                    "--dest", "org.freedesktop.Notifications",
                                    "--object-path", "/org/freedesktop/Notifications",
                                    "--method", "org.freedesktop.Notifications.Notify",
                                    "Relais", "0", "", title, body, "[]", "{\"urgency\": <byte $urgency>}", "-1",
                                ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                                    .start()
                                    .waitFor(2, TimeUnit.SECONDS)
                            }
                        }
                    }, "RelaisLinuxNotify").apply { isDaemon = true; start() }
                }
                DesktopOsKind.MACOS -> {
                    val t = escapeAppleScriptString(title)
                    val b = escapeAppleScriptString(body)
                    val sound = if (critical) " sound name \"Glass\"" else ""
                    ProcessBuilder("osascript", "-e", "display notification \"$b\" with title \"$t\"$sound")
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start()
                }
                DesktopOsKind.WINDOWS -> {
                    if (!GraphicsEnvironment.isHeadless() && SystemTray.isSupported()) {
                        val icon = trayIcon ?: run {
                            val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
                            TrayIcon(img, "Relais").also { ti ->
                                SystemTray.getSystemTray().add(ti)
                                trayIcon = ti
                            }
                        }
                        icon.displayMessage(title, body, if (critical) TrayIcon.MessageType.WARNING else TrayIcon.MessageType.INFO)
                    }
                }
            }
        }
    }

    private fun escapeAppleScriptString(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", " ")
            .replace("\n", " ")
}
