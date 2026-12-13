package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.data.db.MessageKind
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilter
import fr.sakemaer.relais.features.media.domain.model.SharedMediaFilterPolicy
import fr.sakemaer.relais.features.messaging.domain.partitionAndSortConversations
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConversationActionsAndSharedMediaTest {

    private data class ConvStub(
        val id: String,
        val archived: Boolean,
        val pinned: Boolean,
        val ts: Long,
    )

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun longPressConversationActionsAndSharedMediaGalleryAreWired() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val chatsSrc = File(mainSrc, "features/messaging/presentation/ChatsListScreen.kt").readText()
        val profileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val overlaySrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()
        val schemaSrc = File(mainSrc, "data/db/RelaisDatabaseSchema.kt").readText()
        val engineSrc = File(mainSrc, "service/RelaisNodeEngineCoordinator.kt").readText()

        assertTrue(
            "ChatsListScreen must support onLongPressConversation, combinedClickable, and onOpenArchived",
            chatsSrc.contains("onLongPressConversation") &&
                chatsSrc.contains("combinedClickable") &&
                chatsSrc.contains("onOpenArchived"),
        )
        assertTrue(
            "ContactProfileScreen must expose sharedMediaCount and onOpenSharedMedia",
            profileSrc.contains("sharedMediaCount") && profileSrc.contains("onOpenSharedMedia"),
        )
        assertTrue(
            "RelaisOverlayHost must handle RelaisOverlayDestination.ArchivedChats and RelaisOverlayDestination.SharedMedia",
            overlaySrc.contains("RelaisOverlayDestination.ArchivedChats") && overlaySrc.contains("RelaisOverlayDestination.SharedMedia"),
        )
        val dbVer = Regex("""const\s+val\s+DB_VERSION\s*=\s*(\d+)""").find(schemaSrc)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        assertTrue(
            "RelaisDatabaseSchema must define DB_VERSION >= 4 and conversation_prefs",
            dbVer >= 4 && schemaSrc.contains("conversation_prefs"),
        )
        assertTrue(
            "RelaisNodeEngineCoordinator must check prefsDao.isMuted(",
            engineSrc.contains("isMuted("),
        )
    }

    @Test
    fun partitionAndSortConversationsPrioritizesPinnedAndSplitsArchived() {
        val items = listOf(
            ConvStub("old_pinned", archived = false, pinned = true, ts = 100L),
            ConvStub("newest_unpinned", archived = false, pinned = false, ts = 500L),
            ConvStub("archived_recent", archived = true, pinned = true, ts = 900L),
            ConvStub("mid_unpinned", archived = false, pinned = false, ts = 300L),
            ConvStub("archived_older", archived = true, pinned = false, ts = 200L),
            ConvStub("newer_pinned", archived = false, pinned = true, ts = 250L),
        )

        val (active, archived) = partitionAndSortConversations(
            items = items,
            isArchived = { it.archived },
            isPinned = { it.pinned },
            sortTimestampMs = { it.ts },
        )

        assertEquals(listOf("newer_pinned", "old_pinned", "newest_unpinned", "mid_unpinned"), active.map { it.id })
        assertEquals(listOf("archived_recent", "archived_older"), archived.map { it.id })
    }

    @Test
    fun sharedMediaFilterMatchesAllSupportedMediaKindsAndExcludesTextAndContacts() {
        val expectedMatches = mapOf(
            SharedMediaFilter.ALL to setOf(MessageKind.IMAGE, MessageKind.VIDEO, MessageKind.AUDIO, MessageKind.FILE, MessageKind.LOCATION),
            SharedMediaFilter.PHOTOS to setOf(MessageKind.IMAGE),
            SharedMediaFilter.VIDEOS to setOf(MessageKind.VIDEO),
            SharedMediaFilter.VOICE to setOf(MessageKind.AUDIO),
            SharedMediaFilter.FILES to setOf(MessageKind.FILE),
            SharedMediaFilter.LOCATIONS to setOf(MessageKind.LOCATION),
        )

        for ((filter, expectedKinds) in expectedMatches) {
            for (kind in MessageKind.entries) {
                assertEquals(
                    "Filter $filter mismatch for kind ${kind.code}",
                    kind in expectedKinds,
                    SharedMediaFilterPolicy.matches(kind.code, filter),
                )
            }
        }
    }

    @Test
    fun mutedConversationAndActiveChatSuppressionMatchForegroundPolicy() {
        assertFalse(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false, isConversationMuted = true))
        assertFalse(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true, isConversationMuted = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false, isConversationMuted = false))
        assertTrue(
            NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = true,
                isConversationMuted = false,
                activeConversationId = null,
                incomingConversationId = "bob",
            ),
        )
        assertFalse(
            NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = true,
                isConversationMuted = false,
                activeConversationId = "bob",
                incomingConversationId = "bob",
            ),
        )
    }
}
