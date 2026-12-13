package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.features.messaging.domain.MessageReactionPolicy
import fr.sakemaer.relais.features.messaging.domain.MessageUploadPolicy
import fr.sakemaer.relais.features.messaging.domain.UploadProgressDisplay
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundMessageToPersist
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.model.GroupMembershipVerdict
import fr.sakemaer.relais.features.privacy.domain.model.PrivacySettings
import fr.sakemaer.relais.features.privacy.domain.model.TrustVerdict
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.service.RelaisRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UploadProgressAndReactionPolicyTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun uploadProgressPolicyHandlesAllOutgoingAttachmentAndFractionStates() {
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = false, hasAttachment = true, isTrackedActive = true, trackedFraction = 0.5f))
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = false, isTrackedActive = true, trackedFraction = 0.5f))
        assertNull(MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = false, trackedFraction = 0.5f))

        val indet = MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = null)
        assertEquals(UploadProgressDisplay(fraction = null, percent = null), indet)
        assertNull(indet!!.fraction)
        assertNull(indet.percent)

        val mid = MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = 0.427f)
        assertEquals(0.427f, mid!!.fraction)
        assertEquals(42, mid.percent)

        val clampedNeg = MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = -0.3f)
        assertEquals(0f, clampedNeg!!.fraction)
        assertEquals(0, clampedNeg.percent)

        val clampedOver = MessageUploadPolicy.resolveUploadDisplay(isOutgoing = true, hasAttachment = true, isTrackedActive = true, trackedFraction = 1.8f)
        assertEquals(1f, clampedOver!!.fraction)
        assertEquals(100, clampedOver.percent)
    }

    @Test
    fun messageReactionPolicyDisallowsReactingOnOwnMessages() {
        assertFalse(MessageReactionPolicy.canAddReactionToMessage(isOutgoing = true))
        assertTrue(MessageReactionPolicy.canAddReactionToMessage(isOutgoing = false))

        assertFalse(MessageReactionPolicy.canToggleReactionPill(isOutgoing = true, currentlyMine = false))
        assertTrue(MessageReactionPolicy.canToggleReactionPill(isOutgoing = true, currentlyMine = true))
        assertTrue(MessageReactionPolicy.canToggleReactionPill(isOutgoing = false, currentlyMine = false))
        assertTrue(MessageReactionPolicy.canToggleReactionPill(isOutgoing = false, currentlyMine = true))
    }

    @Test
    fun runtimeStateUploadProgressTracksIndeterminateDeterminateAndClear() {
        val hash = "upload_test_hash_1"
        RelaisRuntimeState.clearUploadProgress(hash)
        assertFalse(hash in RelaisRuntimeState.uploadProgress.value)

        RelaisRuntimeState.setUploadProgress(hash, null)
        assertTrue(hash in RelaisRuntimeState.uploadProgress.value)
        assertNull(RelaisRuntimeState.uploadProgress.value[hash])

        RelaisRuntimeState.setUploadProgress(hash, 0.55f)
        assertEquals(0.55f, RelaisRuntimeState.uploadProgress.value[hash])

        RelaisRuntimeState.setUploadProgress(hash, 0.55f)
        assertEquals(0.55f, RelaisRuntimeState.uploadProgress.value[hash])

        RelaisRuntimeState.setUploadProgress(hash, 1.5f)
        assertEquals(1f, RelaisRuntimeState.uploadProgress.value[hash])

        RelaisRuntimeState.clearUploadProgress(hash)
        assertFalse(hash in RelaisRuntimeState.uploadProgress.value)
    }

    @Test
    fun processInboundLxmfRemovesReactionSilentlyFromTrustedPeerAndDropsUnknown() {
        val removed = ArrayList<String>()
        var trust: TrustVerdict? = TrustVerdict.TRUSTED
        val storage = object : InboundStoragePort {
            override fun getPrivacySettings() = PrivacySettings(allowUnknownMessages = true)
            override fun getContactTrust(destHash: String) = trust to "Alice"
            override fun createPendingRequestContact(destHash: String, displayName: String) {}
            override fun getGroupState(groupIdHex: String, senderDestHash: String) = Pair<GroupMembershipVerdict?, Boolean>(null, false)
            override fun upsertGroupInvite(groupIdHex: String, groupName: String, invitedByHash: String, members: List<LxmfGroupCodec.GroupMemberDescriptor>) {}
            override fun applyGroupMutation(envelope: LxmfGroupCodec.GroupEnvelope, senderDestHash: String) {}
            override fun storeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String, tsMs: Long) {}
            override fun removeInboundReaction(targetHash: String, conversationId: String, senderHash: String, emoji: String) {
                removed += "$targetHash|$conversationId|$senderHash|$emoji"
            }
            override fun storeInboundMessage(msg: InboundMessageToPersist) {}
            override fun rememberContactPublicKeyIfVerified(destHash: String, publicKeyHex: String) {}
            override fun getGroupDisplayName(groupIdHex: String): String? = null
        }
        val uc = ProcessInboundLxmfUseCase(storage, object : WallClock { override fun currentTimeMillis() = 1_700_000_000_000L })
        val targetHex = "aa".repeat(32)
        val src = ByteArray(16) { 0x11 }
        val dst = ByteArray(16) { 0x22 }
        val removeFields = LxmfInteractionCodec.encodeReactionFields(targetHex, "👍", remove = true)

        val notif = uc.execute(LxmfMessage(dst, src, 1_700_000_000.0, "", "", removeFields))
        assertNull("Reaction removal must not generate a notification", notif)
        assertEquals(1, removed.size)
        assertEquals("$targetHex|${"11".repeat(16)}|${"11".repeat(16)}|👍", removed[0])

        trust = TrustVerdict.REQUEST_PENDING
        val pendingNotif = uc.execute(LxmfMessage(dst, src, 1_700_000_001.0, "", "", removeFields))
        assertNull(pendingNotif)
        assertEquals(1, removed.size)
    }

    @Test
    fun uiDaoGatewayAndLocalizedStringsWireAllThreeImprovements() {
        val root = findRepoRoot()
        val daoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/MessagesAndQueueDao.kt").readText()
        val gwSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundGateway.kt").readText()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageActionsSheet.kt").readText()
        val bubbleSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageBubble.kt").readText()
        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(daoSrc.contains("fun deleteReaction(") && daoSrc.contains("val resolvedTarget = resolveLocalMessageHash(targetHash)"))
        assertTrue(gwSrc.contains("MessageReactionPolicy.canToggleReactionPill("))
        assertTrue(gwSrc.contains("remove = currentlyMine"))
        assertTrue(sheetSrc.contains("MessageReactionPolicy.canAddReactionToMessage(message.outgoing)"))
        assertTrue(bubbleSrc.contains("MessageUploadPolicy.resolveUploadDisplay("))
        assertTrue(bubbleSrc.contains("LinearProgressIndicator("))
        assertTrue(bubbleSrc.contains("MessageReactionPolicy.canToggleReactionPill(isMine, mine)"))
        assertTrue(enStrings.contains("name=\"state_uploading_percent\""))
        assertTrue(frStrings.contains("name=\"state_uploading_percent\""))
    }
}
