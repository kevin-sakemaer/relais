package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.engine.DesktopMediaSendHelper
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaFallbackReason
import fr.sakemaer.relais.features.media.domain.MediaQualityMode
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.shared.core.SharedInterfaceConfig
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.components.SharedContactMediaQualityCard
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO

class DesktopMediaQualityAndLoraGuardTest {

    private lateinit var tempDir: File
    private lateinit var vault: DesktopVault
    private lateinit var db: DesktopDatabase
    private lateinit var dao: DesktopIdentityNetworkDao
    private lateinit var mediaHelper: DesktopMediaAndTileHelper

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais_desktop_media_guard").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        vault = DesktopVault(dirs, secrets)
        db = DesktopDatabase(dirs)
        dao = DesktopIdentityNetworkDao(db, vault)
        mediaHelper = DesktopMediaAndTileHelper(dirs, vault)
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
        tempDir.deleteRecursively()
    }

    @Test
    fun prepareImageBytesScalesDownAndAppliesJpegQuality() {
        val img = BufferedImage(1800, 900, BufferedImage.TYPE_INT_RGB).apply {
            val g = createGraphics()
            g.color = Color(0x0E, 0x65, 0x65)
            g.fillRect(0, 0, width, height)
            g.dispose()
        }
        val rawOut = ByteArrayOutputStream()
        ImageIO.write(img, "png", rawOut)

        val (prepared, outName) = mediaHelper.prepareImageBytes(rawOut.toByteArray(), "photo.png", maxDimPx = 640, jpegQuality = 45)
        assertEquals("photo.jpg", outName)
        val decoded = ImageIO.read(ByteArrayInputStream(prepared))!!
        assertEquals(640, decoded.width)
        assertEquals(320, decoded.height)
    }

    @Test
    fun prepareFileToSendEnforcesOptionBVideoBlockAndFileSizeCap() {
        val loraProfile = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO,
            peerRoute = PeerRouteClassifier.fromRoute("RNODE_USB", "rnode_usb", 1),
            onlineInterfaceTypes = listOf("RNODE_USB"),
        )
        assertEquals(MediaFallbackReason.DIRECT_LORA_ROUTE, loraProfile.fallbackReason)

        val vidFile = File(tempDir, "clip.mp4").apply { writeBytes(ByteArray(1024)) }
        val vidRes = DesktopMediaSendHelper.prepareFileToSend(vidFile, loraProfile, mediaHelper)
        assertTrue(vidRes is DesktopMediaSendHelper.PrepareOutcome.Blocked)

        val bigBin = File(tempDir, "archive.bin").apply { writeBytes(ByteArray(65 * 1024)) }
        val bigRes = DesktopMediaSendHelper.prepareFileToSend(bigBin, loraProfile, mediaHelper)
        assertTrue(bigRes is DesktopMediaSendHelper.PrepareOutcome.Blocked)

        val smallBin = File(tempDir, "note.txt").apply { writeText("hello mesh") }
        val smallRes = DesktopMediaSendHelper.prepareFileToSend(smallBin, loraProfile, mediaHelper)
        assertTrue(smallRes is DesktopMediaSendHelper.PrepareOutcome.Ready)
        assertEquals(SharedMessageKind.FILE, (smallRes as DesktopMediaSendHelper.PrepareOutcome.Ready).attachment.kind)
    }

    @Test
    fun bidirectionalLoraGuardrailsPreventHighQualityWithActiveLora() {
        dao.resolveOrCreateIdentity("Tester", onboardingDone = true)
        db.withDb { conn ->
            conn.prepareStatement(
                "INSERT OR REPLACE INTO interfaces(id, type, name, enabled, host, port, group_id, ifac_netname, enc_ifac_passphrase) VALUES('rnode_0', 'RNODE_USB', 'RNode USB', 1, '', 0, 'reticulum', '', '')",
            ).executeUpdate()
        }

        val blocked = DesktopMediaSendHelper.applyMediaQualityMode(dao, MediaQualityMode.HIGH_ORIGINAL, disableLoraIfNeeded = false)
        assertFalse(blocked.first)

        val forced = DesktopMediaSendHelper.applyMediaQualityMode(dao, MediaQualityMode.HIGH_ORIGINAL, disableLoraIfNeeded = true)
        assertTrue(forced.first)
        assertTrue(forced.second)
        assertEquals(MediaQualityMode.HIGH_ORIGINAL, dao.loadAppSettings().mediaQualityMode)
        assertFalse(dao.getInterfaces().first { it.id == "rnode_0" }.enabled)
        assertFalse(DesktopMediaSendHelper.canEnableInterface(dao, "rnode_0", enabled = true))

        val autoOk = DesktopMediaSendHelper.applyMediaQualityMode(dao, MediaQualityMode.AUTO, disableLoraIfNeeded = false)
        assertTrue(autoOk.first)
        assertTrue(DesktopMediaSendHelper.canEnableInterface(dao, "rnode_0", enabled = true))

        val resolveOnline = DesktopMediaSendHelper.resolveEffectiveProfile(
            convId = "0123456789abcdef0123456789abcdef",
            isGroup = false,
            peerRoute = null,
            interfaces = listOf(SharedInterfaceConfig("rnode_0", "RNODE_USB", "RNode", enabled = true, isOnline = true)),
            identityDao = dao,
            transport = null,
        )
        assertEquals(MediaFallbackReason.LORA_ONLY_ONLINE, resolveOnline.fallbackReason)

        val clip = File(tempDir, "small.mp4").apply { writeBytes(ByteArray(2048)) }
        val autoLan = MediaQualityPolicy.resolveProfile(
            MediaQualityMode.AUTO, PeerRouteClassifier.fromRoute("AUTO_LAN", "auto_lan", 1), listOf("AUTO_LAN"),
        )
        val noFfmpeg = fr.sakemaer.relais.desktop.platform.DesktopVideoTranscoder.transcodeIfNeeded(clip, autoLan, tempDir) { false }
        assertTrue(noFfmpeg != null && !noFfmpeg.isTempFile)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun contactMediaQualityCardShowsShortTierAndOpensDetailsDialogOnHelpClick() {
        val fastTcp = MediaQualityPolicy.resolveProfile(
            mode = MediaQualityMode.AUTO,
            peerRoute = PeerRouteClassifier.fromRoute("TCP_CLIENT", "tcp_0", 1),
            onlineInterfaceTypes = listOf("TCP_CLIENT"),
            lastLinkMtu = 16384,
            lastLinkRttMs = 42L,
        )
        DesktopComposeUiTest(width = 720, height = 640, density = Density(2f)).runTest {
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedContactMediaQualityCard(profile = fastTcp)
                    }
                }
            }
            onNodeWithText("4K / Original").assertIsDisplayed()
            onNodeWithText("Auto · Fast TCP link (1–2 hops)").assertDoesNotExist()
            onNodeWithText("MTU 16384 B · RTT 42 ms").assertDoesNotExist()

            onNodeWithContentDescription("Media quality details").performClick()
            onNodeWithText("4K / Original (4096 px photos)").assertIsDisplayed()
            onNodeWithText("Auto · Fast TCP link (1–2 hops)").assertIsDisplayed()
            onNodeWithText("MTU 16384 B · RTT 42 ms").assertIsDisplayed()
        }
    }
}
