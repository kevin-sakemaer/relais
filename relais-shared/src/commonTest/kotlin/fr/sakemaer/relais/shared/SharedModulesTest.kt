package fr.sakemaer.relais.shared

import fr.sakemaer.relais.core.backup.BackupContactEntry
import fr.sakemaer.relais.core.backup.BackupGroupEntry
import fr.sakemaer.relais.core.backup.BackupGroupMemberEntry
import fr.sakemaer.relais.core.backup.RelaisBackupCodec
import fr.sakemaer.relais.core.backup.RelaisBackupPayload
import fr.sakemaer.relais.reticulum.audio.ConcentusOpusCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.media.OggOpusContainer
import fr.sakemaer.relais.reticulum.qr.QrMatrixCodec
import fr.sakemaer.relais.shared.core.RelaisBuildVersion
import fr.sakemaer.relais.shared.core.SharedChangelog
import fr.sakemaer.relais.shared.core.SharedConstants
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedOpenSourceNotices
import fr.sakemaer.relais.shared.core.isDeliveredDirectly
import fr.sakemaer.relais.shared.core.toSharedDeliveryStateOrNull
import fr.sakemaer.relais.shared.i18n.SharedStringsCatalog
import fr.sakemaer.relais.shared.ui.components.SharedOutgoingTick
import fr.sakemaer.relais.shared.ui.components.resolveSharedOutgoingTick
import fr.sakemaer.relais.shared.ui.components.sharedMessageBubbleShape
import fr.sakemaer.relais.shared.ui.shell.SharedActiveConversation
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.shell.SharedMainTab
import fr.sakemaer.relais.shared.ui.shell.SharedNavState
import fr.sakemaer.relais.shared.ui.shell.SharedSplitDetailContent
import fr.sakemaer.relais.shared.ui.shell.SharedWindowMode
import fr.sakemaer.relais.ui.navigation.RelaisOverlayDestination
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
    fun versionChangelogAndOpenSourceNoticesShareSingleSourceOfTruth() {
        assertTrue(Regex("""^\d+\.\d+\.\d+$""").matches(RelaisBuildVersion.VERSION_NAME))
        assertTrue(RelaisBuildVersion.VERSION_CODE >= 73)
        assertEquals(RelaisBuildVersion.VERSION_NAME, SharedConstants.APP_VERSION)
        assertEquals(RelaisBuildVersion.VERSION_NAME, SharedChangelog.latestVersion)
        assertTrue(SharedChangelog.releases.size >= 30, "Expected full changelog history (>= 30 entries), got ${SharedChangelog.releases.size}")
        assertTrue(SharedOpenSourceNotices.androidLibraries.size > SharedOpenSourceNotices.coreLibraries.size)
        assertTrue(SharedOpenSourceNotices.desktopLibraries.size > SharedOpenSourceNotices.coreLibraries.size)
    }

    @Test
    fun layoutPolicyMatchesTabletAndDesktopRules() {
        assertEquals(SharedWindowMode.COMPACT, SharedLayoutPolicy.resolveWindowMode(412))
        assertEquals(SharedWindowMode.MEDIUM_SPLIT, SharedLayoutPolicy.resolveWindowMode(900))
        assertEquals(SharedWindowMode.EXPANDED_SPLIT, SharedLayoutPolicy.resolveWindowMode(1280))

        assertTrue(SharedLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Settings()))
        assertTrue(SharedLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Qr()))
        assertFalse(SharedLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.ContactProfile("a")))

        val convState = SharedNavState(
            selectedTab = SharedMainTab.MESSAGES,
            activeConversation = SharedActiveConversation("alice", false),
            overlay = RelaisOverlayDestination.ContactProfile("alice"),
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
        val payload = RelaisBackupPayload(
            displayName = "Bob",
            privateKeyHex = "ab".repeat(64),
            contacts = listOf(BackupContactEntry("01".repeat(16), "Alice", "02".repeat(16), "03".repeat(64), "TRUSTED")),
            groups = listOf(BackupGroupEntry("04".repeat(16), "Family", listOf(BackupGroupMemberEntry("01".repeat(16), "Alice", "03".repeat(64))))),
        )
        val enc = RelaisBackupCodec.encrypt(payload, "test-passphrase".toCharArray())
        val dec = RelaisBackupCodec.decrypt(enc, "test-passphrase".toCharArray())
        assertEquals(payload, dec)

        val pcm = ByteArray(1920 * 3) { (it and 0x3F).toByte() }
        val opusPackets = ConcentusOpusCodec.encodeAllPcm16(pcm)
        assertTrue(opusPackets.isNotEmpty())
        val ogg = OggOpusContainer.mux(opusPackets)
        val demuxed = OggOpusContainer.demuxWithInfo(ogg)
        assertNotNull(demuxed)
        assertEquals(opusPackets.size, demuxed!!.packets.size)
        assertNotNull(ConcentusOpusCodec.decodeAllPacketsToMonoPcm16(demuxed.packets))

        val qr = QrMatrixCodec.encodeMatrix("lxma://test", 200)
        assertNotNull(qr)
        assertTrue(qr!!.width > 0 && qr.height > 0)
    }

    @Test
    fun deliveryOutcomeMappingDistinguishesDirectAndPropagated() {
        assertEquals(SharedDeliveryState.DELIVERED, LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT.toSharedDeliveryStateOrNull())
        assertEquals(SharedDeliveryState.DELIVERED, LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC.toSharedDeliveryStateOrNull())
        assertEquals(SharedDeliveryState.SENT, LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED.toSharedDeliveryStateOrNull())
        assertEquals(null, LxmfRouter.DeliveryOutcome.FAILED_NO_PATH.toSharedDeliveryStateOrNull())
        assertEquals(null, LxmfRouter.DeliveryOutcome.FAILED_REJECTED.toSharedDeliveryStateOrNull())
        assertTrue(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT.isDeliveredDirectly())
        assertTrue(LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC.isDeliveredDirectly())
        assertFalse(LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED.isDeliveredDirectly())
    }

    @Test
    fun outgoingTickAndBubbleShapeMatchAndroidCanonicalRules() {
        assertEquals(SharedOutgoingTick.READ, resolveSharedOutgoingTick(SharedDeliveryState.FAILED, 1_734_000_000_000L))
        assertEquals(SharedOutgoingTick.READ, resolveSharedOutgoingTick(SharedDeliveryState.SENT, 1_734_000_000_000L))
        assertEquals(SharedOutgoingTick.SENDING, resolveSharedOutgoingTick(SharedDeliveryState.SENDING, 0L))
        assertEquals(SharedOutgoingTick.SENT_RELAY, resolveSharedOutgoingTick(SharedDeliveryState.SENT, 0L))
        assertEquals(SharedOutgoingTick.DELIVERED, resolveSharedOutgoingTick(SharedDeliveryState.DELIVERED, 0L))
        assertEquals(SharedOutgoingTick.FAILED, resolveSharedOutgoingTick(SharedDeliveryState.FAILED, 0L))

        val outShape = sharedMessageBubbleShape(outgoing = true)
        val inShape = sharedMessageBubbleShape(outgoing = false)
        assertEquals(outShape.topStart, outShape.bottomStart)
        assertFalse(outShape.bottomEnd == outShape.topEnd)
        assertEquals(inShape.topEnd, inShape.bottomEnd)
        assertFalse(inShape.bottomStart == inShape.topStart)
    }
}
