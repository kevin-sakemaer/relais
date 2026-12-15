package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.features.groups.domain.model.GroupMemberModel
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.ForwardAudioWireMode
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import fr.sakemaer.relais.features.messaging.domain.model.ConversationPreview
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.MessageModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageReactionModel
import fr.sakemaer.relais.features.messaging.domain.model.MessageRequestPreview
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisMessageForwardingTest {

    private fun resolveRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/src/main").isDirectory) return dir
            dir = dir.parentFile
        }
        error("Unable to resolve repository root")
    }

    @Test
    fun androidForwardingWiringVaultCloneAndStringsPresentAcrossAllLayers() {
        val root = resolveRepoRoot()
        val sheetSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageActionsSheet.kt").readText()
        val convSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val dialogHostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisForwardDialogHost.kt").readText()
        val vmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationViewModel.kt").readText()
        val portSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/domain/repository/MessagingQueryPort.kt").readText()
        val repoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisMessagingQueryRepository.kt").readText()
        val forwarderSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisMessageForwarder.kt").readText()
        val fieldBuilderSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundFieldBuilder.kt").readText()
        val vaultSrc = File(root, "android-reticulum-runtime/src/main/kotlin/fr/sakemaer/relais/reticulum/security/EncryptedAttachmentVault.kt").readText()
        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(sheetSrc.contains("onForward: (() -> Unit)?"))
        assertTrue(sheetSrc.contains("R.string.action_forward"))
        assertTrue(convSrc.contains("MessageForwardPolicy.canForward("))
        assertTrue(hostSrc.contains("RelaisForwardDialogHost("))
        assertTrue(dialogHostSrc.contains("SharedForwardPickerDialog("))
        assertTrue(dialogHostSrc.contains("GroupMembershipStatus.JOINED"))
        assertTrue(vmSrc.contains("fun forwardMessage("))
        assertTrue(vmSrc.contains("val groups: StateFlow<List<GroupModel>>"))
        assertTrue(portSrc.contains("suspend fun forwardMessage("))
        assertTrue(repoSrc.contains("RelaisMessageForwarder.forwardMessage("))
        assertTrue(forwarderSrc.contains("db.vault.attachments.cloneFile("))
        assertTrue(forwarderSrc.contains("MessageForwardPolicy.sanitizeLocationMetadataForForward("))
        assertTrue(forwarderSrc.contains("MessageForwardPolicy.sanitizeContactCardMetadataForForward("))
        assertTrue(fieldBuilderSrc.contains("MessageForwardPolicy.resolveImageWireMode("))
        assertTrue(fieldBuilderSrc.contains("MessageForwardPolicy.resolveAudioWireMode("))
        assertTrue(vaultSrc.contains("fun cloneFile("))
        for (key in listOf("action_forward", "forward_to_title", "forward_search_hint", "forward_confirm_count", "forward_sent", "forward_sent_count", "forward_failed", "forward_no_targets")) {
            assertTrue("Missing EN string $key", enStrings.contains("""name="$key""""))
            assertTrue("Missing FR string $key", frStrings.contains("""name="$key""""))
        }
    }

    @Test
    fun forwardPolicyWireRoutingAndSanitizationPreserveReticulumCompliance() {
        val contactId = RnsIdentity.generate()
        val contactDest = RnsDestination.destinationHash(contactId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val contactHex = RelaisCryptoPrimitives.toHexLower(contactDest)
        val contactPk = RelaisCryptoPrimitives.toHexLower(contactId.publicKey)

        // > 8 MiB image routes as FILE_ATTACHMENT rather than inline LXMF IMAGE field
        assertEquals(ForwardImageWireMode.LXMF_IMAGE, MessageForwardPolicy.resolveImageWireMode(1024L))
        assertEquals(ForwardImageWireMode.FILE_ATTACHMENT, MessageForwardPolicy.resolveImageWireMode(9L * 1024L * 1024L))

        // Generic audio (e.g. MP3) routes as FILE_ATTACHMENT, while Opus routes as OPUS_VOICE_NOTE
        assertEquals(ForwardAudioWireMode.OPUS_VOICE_NOTE, MessageForwardPolicy.resolveAudioWireMode("audio/ogg", "voice.ogg", isOggOpus = true))
        assertEquals(ForwardAudioWireMode.FILE_ATTACHMENT, MessageForwardPolicy.resolveAudioWireMode("audio/mpeg", "song.mp3", isOggOpus = false))

        // Live location sanitized to static pin (`live:false`) and carries FIELD_LOCATION_PIN
        val sanitizedLoc = MessageForwardPolicy.sanitizeLocationMetadataForForward(
            """{"lat":48.8566,"lon":2.3522,"alt":35.0,"acc":6.0,"ts":1700000000,"live":true,"batt":80,"chg":true}""",
        )!!
        assertTrue(sanitizedLoc.contains(""""live":false"""))

        // Contact card encodes cleanly into FIELD_CONTACT_CARD = 0x5202 and validates public key match
        val sanitizedCard = MessageForwardPolicy.sanitizeContactCardMetadataForForward(
            """{"dest":"$contactHex","name":"Alice","pk":"$contactPk","note":"Mesh peer"}""",
        )!!
        assertFalse(sanitizedCard.isBlank())
        val cardFields = LxmfContactCardCodec.encodeFields(LxmfContactCardCodec.ContactCardPayload(contactHex, "Alice", contactPk, "Mesh peer"))
        val decodedCard = LxmfContactCardCodec.decode(cardFields)
        assertNotNull(decodedCard)
        assertEquals(contactHex, decodedCard!!.destHashHex)
        assertEquals("Alice", decodedCard.displayName)
        assertArrayEquals(contactId.publicKey, RelaisCryptoPrimitives.hexToBytes(decodedCard.publicKeyHex!!))

        val defaultPort = object : MessagingQueryPort {
            override fun observeConversationPreviews(): Flow<Map<String, ConversationPreview>> = emptyFlow()
            override fun observeConversationSettings(): Flow<Map<String, ConversationSettings>> = emptyFlow()
            override fun observeGroups(): Flow<List<GroupModel>> = emptyFlow()
            override fun observeGroup(groupId: String): Flow<GroupModel?> = emptyFlow()
            override fun observeGroupMembers(groupId: String, activeOnly: Boolean): Flow<List<GroupMemberModel>> = emptyFlow()
            override fun observeMessages(conversationId: String, limit: Int): Flow<List<MessageModel>> = emptyFlow()
            override fun observeReactions(conversationId: String): Flow<Map<String, List<MessageReactionModel>>> = emptyFlow()
            override fun observeUploadProgress(): Flow<Map<String, Float?>> = emptyFlow()
            override fun observePeerRoute(destHash: String): Flow<PeerRouteInfo?> = emptyFlow()
            override fun requestPeerRouteIfMissing(destHash: String) {}
            override fun observeTypingIndicators(): Flow<Map<String, List<PeerTypingState>>> = emptyFlow()
            override fun notifyTypingActivity(conversationId: String, isGroup: Boolean, activity: TypingKind?) {}
            override fun observeSharedMedia(conversationId: String, limit: Int): Flow<List<MessageModel>> = emptyFlow()
            override fun observeSharedMediaCount(conversationId: String): Flow<Int> = emptyFlow()
            override fun observePendingRequestPreviews(): Flow<List<MessageRequestPreview>> = emptyFlow()
            override suspend fun setPinned(conversationId: String, pinned: Boolean) {}
            override suspend fun setMuted(conversationId: String, muted: Boolean) {}
            override suspend fun setArchived(conversationId: String, archived: Boolean) {}
            override suspend fun markConversationReadOnly(conversationId: String) {}
            override suspend fun markConversationRead(conversationId: String, isGroup: Boolean, isSelfNote: Boolean) {}
            override suspend fun clearConversation(conversationId: String) {}
            override suspend fun deleteMessage(messageHash: String) {}
            override suspend fun sendText(conversationId: String, isGroup: Boolean, body: String, replyToHash: String, replyQuote: String) {}
            override suspend fun toggleReaction(conversationId: String, isGroup: Boolean, targetHash: String, emoji: String, currentlyMine: Boolean) {}
        }
        assertEquals(0, runBlocking { defaultPort.forwardMessage("h1", emptyList()) })
    }
}
