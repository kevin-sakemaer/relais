package fr.sakemaer.relais.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.di.desktopModule
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSingleInstanceLock
import fr.sakemaer.relais.desktop.ui.DesktopRootApp
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import org.jetbrains.skia.Image
import org.koin.core.context.startKoin
import java.awt.Taskbar
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

fun main() {
    val dirs = DesktopOsPaths.resolveAppDirs()
    val instanceLock = DesktopSingleInstanceLock.tryAcquire(dirs.dataDir)
    if (instanceLock == null) {
        System.err.println("Relais is already running.")
        return
    }
    Runtime.getRuntime().addShutdownHook(Thread { instanceLock.close() })

    val koinApp = startKoin { modules(desktopModule()) }
    val controller: DesktopAppController = koinApp.koin.get()
    val engine: DesktopNodeEngine = koinApp.koin.get()
    val database: DesktopDatabase = koinApp.koin.get()

    val iconPainter = runCatching {
        val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("icons/relais.png")
            ?: File("packaging/icons/relais.png").takeIf { it.isFile }?.inputStream()
        stream?.use { inp ->
            val bi = ImageIO.read(inp)
            val baos = ByteArrayOutputStream()
            ImageIO.write(bi, "png", baos)
            BitmapPainter(Image.makeFromEncoded(baos.toByteArray()).toComposeImageBitmap())
        }
    }.getOrNull()

    application {
        val windowState = rememberWindowState(width = 1280.dp, height = 800.dp)
        Window(
            onCloseRequest = {
                controller.shutdown()
                engine.shutdown()
                database.close()
                instanceLock.close()
                exitApplication()
            },
            title = "Relais",
            icon = iconPainter,
            state = windowState,
            onPreviewKeyEvent = { evt ->
                if (evt.type == KeyEventType.KeyDown && evt.key == Key.K && (evt.isCtrlPressed || evt.isMetaPressed)) {
                    val cur = controller.state.value.navState
                    controller.updateNavState(cur.copy(showSearch = !cur.showSearch))
                    true
                } else if (evt.type == KeyEventType.KeyDown && evt.key == Key.Escape) {
                    val cur = controller.state.value.navState
                    val next = cur.navigateBack()
                    if (next != cur) {
                        controller.updateNavState(next)
                        true
                    } else false
                } else false
            },
        ) {
            DisposableEffect(window) {
                val focusListener = object : WindowFocusListener {
                    override fun windowGainedFocus(e: WindowEvent?) { controller.setWindowFocused(true) }
                    override fun windowLostFocus(e: WindowEvent?) { controller.setWindowFocused(false) }
                }
                controller.setWindowFocused(window.isFocused)
                window.addWindowFocusListener(focusListener)
                onDispose { window.removeWindowFocusListener(focusListener) }
            }
            controller.setWindowAttentionHandler {
                runCatching {
                    if (Taskbar.isTaskbarSupported()) {
                        val tb = Taskbar.getTaskbar()
                        if (tb.isSupported(Taskbar.Feature.USER_ATTENTION_WINDOW)) {
                            tb.requestWindowUserAttention(window)
                        }
                    }
                    if (!window.isFocused) window.toFront()
                }
            }
            window.dropTarget = DropTarget(
                window,
                object : DropTargetAdapter() {
                    override fun drop(dtde: DropTargetDropEvent) {
                        runCatching {
                            dtde.acceptDrop(DnDConstants.ACTION_COPY)
                            @Suppress("UNCHECKED_CAST")
                            val files = dtde.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
                            val conv = controller.state.value.navState.activeConversation
                            if (conv != null && controller.state.value.navState.selectedTab == SharedMainTab.MESSAGES) {
                                files.orEmpty().firstOrNull()?.let { f -> controller.sendFile(conv.id, conv.isGroup, f) }
                            }
                            dtde.dropComplete(true)
                        }
                    }
                },
            )
            DesktopRootApp(controller)
        }
    }
}
