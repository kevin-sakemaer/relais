package fr.sakemaer.relais.desktop.platform

import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

class DesktopPlatformActions(
    private val dirs: DesktopAppDirs,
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

    fun openUrl(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else if (dirs.os == DesktopOsKind.LINUX) {
                ProcessBuilder("xdg-open", url).start()
            } else if (dirs.os == DesktopOsKind.MACOS) {
                ProcessBuilder("open", url).start()
            }
        }
    }

    fun notifyMessage(title: String, body: String) {
        runCatching {
            when (dirs.os) {
                DesktopOsKind.LINUX -> ProcessBuilder("notify-send", "-a", "Relais", title, body).start()
                DesktopOsKind.MACOS -> {
                    val t = title.replace("\"", "\\\"")
                    val b = body.replace("\"", "\\\"")
                    ProcessBuilder("osascript", "-e", "display notification \"$b\" with title \"$t\"").start()
                }
                DesktopOsKind.WINDOWS -> Unit
            }
        }
    }
}
