package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.contacts.domain.model.ContactModel
import fr.sakemaer.relais.features.contacts.domain.model.ContactTrustLevel
import fr.sakemaer.relais.features.groups.domain.model.GroupMembershipStatus
import fr.sakemaer.relais.features.groups.domain.model.GroupModel
import fr.sakemaer.relais.features.messaging.domain.ConversationActiveCallKind
import fr.sakemaer.relais.features.messaging.domain.model.ConversationSettings
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.presentation.buildPartitionedConversations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConversationListStatusAndSearchTest {

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !File(dir, "settings.gradle.kts").isFile) dir = dir.parentFile
        return dir ?: error("Unable to locate repo root")
    }

    private fun sampleContact(dest: String, idHash: String, name: String) = ContactModel(
        destHash = dest,
        displayName = name,
        avatarPath = "",
        identityHash = idHash,
        publicKeyHex = "00".repeat(32),
        trustLevel = ContactTrustLevel.TRUSTED,
        verifiedAtMs = 0L,
        createdAtMs = 1_000L,
        updatedAtMs = 1_000L,
        supportsReadReceipts = true,
        announcedName = name,
        customName = "",
    )

    @Test
    fun buildPartitionedConversationsMarksOnlyMatchingDirectContactWithVoiceOrVideoCallKind() {
        val alice = sampleContact("aa".repeat(16), "11".repeat(16), "Alice")
        val bob = sampleContact("bb".repeat(16), "22".repeat(16), "Bob")
        val grp = GroupModel(
            groupId = "gg".repeat(16),
            name = "Hike",
            avatarPath = "",
            membershipStatus = GroupMembershipStatus.JOINED,
            invitedByHash = alice.destHash,
            createdAtMs = 1_000L,
            updatedAtMs = 2_000L,
            supportsReadReceipts = false,
        )
        val selfPrefs = mapOf(
            SelfNoteConversation.CONVERSATION_ID to ConversationSettings(
                conversationId = SelfNoteConversation.CONVERSATION_ID,
                archived = false,
                pinned = false,
                muted = false,
                updatedAtMs = 500L,
            ),
        )

        val (voiceActive, _) = buildPartitionedConversations(
            trustedContacts = listOf(alice, bob),
            groups = listOf(grp),
            summaries = emptyMap(),
            prefs = selfPrefs,
            selfNoteTitle = "Note to Self",
            callOngoing = true,
            activeCallDestHash = alice.destHash,
            activeCallPeerIdentityHash = "",
            activeCallIsVideo = false,
        )
        assertEquals(ConversationActiveCallKind.VOICE, voiceActive.first { it.id == alice.destHash }.activeCallKind)
        assertEquals(ConversationActiveCallKind.NONE, voiceActive.first { it.id == bob.destHash }.activeCallKind)
        assertEquals(ConversationActiveCallKind.NONE, voiceActive.first { it.isGroup }.activeCallKind)
        assertEquals(ConversationActiveCallKind.NONE, voiceActive.first { it.isSelfNote }.activeCallKind)

        val (videoActive, _) = buildPartitionedConversations(
            trustedContacts = listOf(alice, bob),
            groups = listOf(grp),
            summaries = emptyMap(),
            prefs = selfPrefs,
            selfNoteTitle = "Note to Self",
            callOngoing = true,
            activeCallDestHash = "",
            activeCallPeerIdentityHash = bob.identityHash,
            activeCallIsVideo = true,
        )
        assertEquals(ConversationActiveCallKind.NONE, videoActive.first { it.id == alice.destHash }.activeCallKind)
        assertEquals(ConversationActiveCallKind.VIDEO, videoActive.first { it.id == bob.destHash }.activeCallKind)
    }

    @Test
    fun androidConversationScreenReplacesInfoWithSearchAndDisablesSwipeAndLongClickInSearchMode() {
        val root = repoRoot()
        val convSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val bubbleSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageBubble.kt").readText()
        val searchSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationSearchView.kt").readText()

        assertTrue(convSrc.contains("Icons.Default.Search"))
        assertFalse(convSrc.contains("Icons.Default.Info"))
        assertFalse(convSrc.contains("Icons.Default.PhotoLibrary"))
        assertTrue(convSrc.contains("SharedConversationSearchTopBar("))
        assertTrue(convSrc.contains("ConversationSearchView("))
        assertTrue(convSrc.contains("BackHandler(enabled = isSearchActive)"))
        assertTrue(bubbleSrc.contains("if (isSearchMode) Modifier.clickable(onClick = onSearchResultClick!!)"))
        assertTrue(bubbleSrc.contains("if (isSearchMode) {\n        bubbleBody()"))
        assertTrue(searchSrc.contains("is ConversationTimelineEntry.Call -> Unit"))
    }
}
