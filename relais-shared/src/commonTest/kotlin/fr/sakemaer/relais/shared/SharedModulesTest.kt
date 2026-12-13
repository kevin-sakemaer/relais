package fr.sakemaer.relais.shared

import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.shared.core.SharedBackupCodec
import fr.sakemaer.relais.shared.core.SharedBackupContactEntry
import fr.sakemaer.relais.shared.core.SharedBackupGroupEntry
import fr.sakemaer.relais.shared.core.SharedBackupGroupMember
import fr.sakemaer.relais.shared.core.SharedBackupPayload
import fr.sakemaer.relais.shared.core.SharedOggOpusCodec
import fr.sakemaer.relais.shared.core.SharedOpusCodec
import fr.sakemaer.relais.shared.core.SharedQrCodec
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import fr.sakemaer.relais.shared.ui.shell.SharedActiveConversation
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedOverlay
import fr.sakemaer.relais.shared.ui.shell.SharedSplitDetailContent
import fr.sakemaer.relais.shared.ui.shell.SharedWindowMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SharedModulesTest {

    @Test
    fun stringsCatalogGeneratesBothEnglishAndFrench() {
        assertTrue(SharedStringsCatalog.en.size >= 400)
        assertTrue(SharedStringsCatalog.fr.size >= 400)
        assertEquals("Messages", SharedStringsCatalog.resolve("tab_messages", "en"))
        assertEquals("Appels", SharedStringsCatalog.resolve("tab_calls", "fr"))
    }

    @Test
    fun layoutPolicyMatchesTabletAndDesktopRules() {
        assertEquals(SharedWindowMode.COMPACT, SharedLayoutPolicy.resolveWindowMode(412))
        assertEquals(SharedWindowMode.MEDIUM_SPLIT, SharedLayoutPolicy.resolveWindowMode(900))
        assertEquals(SharedWindowMode.EXPANDED_SPLIT, SharedLayoutPolicy.resolveWindowMode(1280))

        assertTrue(SharedLayoutPolicy.isFullWorkspaceOverlay(SharedOverlay.Settings()))
        assertTrue(SharedLayoutPolicy.isFullWorkspaceOverlay(SharedOverlay.Qr()))
        assertFalse(SharedLayoutPolicy.isFullWorkspaceOverlay(SharedOverlay.ContactProfile("a")))

        val convState = SharedNavState(
            selectedTab = SharedMainTab.MESSAGES,
            activeConversation = SharedActiveConversation("alice", false),
            overlay = SharedOverlay.ContactProfile("alice"),
            showSearch = true,
        )
        val afterCalls = SharedLayoutPolicy.selectSplitRailTab(convState, SharedMainTab.CALLS)
        assertEquals(SharedNavState(selectedTab = SharedMainTab.CALLS), afterCalls)
        assertEquals(
            SharedSplitDetailContent.EMPTY_PLACEHOLDER,
            SharedLayoutPolicy.resolveSplitDetailContent(
                SharedWindowMode.EXPANDED_SPLIT,
                SharedNavState(selectedTab = SharedMainTab.CALLS, activeConversation = SharedActiveConversation("alice", false)),
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
    }

    @Test
    fun backupOpusOggAndQrCodecsRoundTrip() {
        val payload = SharedBackupPayload(
            displayName = "Bob",
            privateKeyHex = "ab".repeat(64),
            contacts = listOf(SharedBackupContactEntry("01".repeat(16), "Alice", "02".repeat(16), "03".repeat(64), "TRUSTED")),
            groups = listOf(SharedBackupGroupEntry("04".repeat(16), "Family", listOf(SharedBackupGroupMember("01".repeat(16), "Alice", "03".repeat(64))))),
        )
        val enc = SharedBackupCodec.encrypt(payload, "test-passphrase".toCharArray())
        val dec = SharedBackupCodec.decrypt(enc, "test-passphrase".toCharArray())
        assertEquals(payload, dec)

        val pcm = ByteArray(1920 * 3) { (it and 0x3F).toByte() }
        val opusPackets = SharedOpusCodec.encodeAllPcm16(pcm)
        assertTrue(opusPackets.isNotEmpty())
        val ogg = SharedOggOpusCodec.mux(opusPackets)
        val demuxed = SharedOggOpusCodec.demux(ogg)
        assertNotNull(demuxed)
        assertEquals(opusPackets.size, demuxed.packets.size)
        assertNotNull(SharedOpusCodec.decodeAllToMonoPcm16(demuxed.packets))

        val qr = SharedQrCodec.encodeMatrix("lxma://test", 200)
        assertNotNull(qr)
        assertTrue(qr.width > 0 && qr.height > 0)
    }
}
