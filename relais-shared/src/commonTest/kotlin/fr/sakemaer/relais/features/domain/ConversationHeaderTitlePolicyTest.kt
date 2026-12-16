package fr.sakemaer.relais.features.domain

import fr.sakemaer.relais.features.messaging.domain.ConversationHeaderTitlePolicy
import kotlin.test.Test
import kotlin.test.assertEquals

class ConversationHeaderTitlePolicyTest {

    @Test
    fun resolveTitlePrioritizesSelfNoteThenResolvedThenInitialAndAvoidsColdFlash() {
        val convId = "a1b2c3d4e5f60708090a0b0c0d0e0f10"

        assertEquals(
            "Note to Self",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = true,
                selfNoteLabel = "Note to Self",
                resolvedName = "Alice",
                initialTitle = "Alice Initial",
                isLoaded = true,
            ),
        )
        assertEquals(
            "Alice",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = "  Alice  ",
                initialTitle = "Alice Initial",
                isLoaded = true,
            ),
        )
        assertEquals(
            "Alice Initial",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = "   ",
                initialTitle = "  Alice Initial ",
                isLoaded = false,
            ),
        )
        assertEquals(
            "Alice Initial",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = null,
                initialTitle = "Alice Initial",
                isLoaded = true,
            ),
        )
        assertEquals(
            "",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = null,
                initialTitle = "   ",
                isLoaded = false,
            ),
        )
        assertEquals(
            "",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = convId,
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = null,
                initialTitle = null,
                isLoaded = false,
            ),
        )
        assertEquals(
            "a1b2c3d4",
            ConversationHeaderTitlePolicy.resolveTitle(
                conversationId = "  $convId  ",
                isSelfNote = false,
                selfNoteLabel = "Note to Self",
                resolvedName = null,
                initialTitle = null,
                isLoaded = true,
            ),
        )
    }
}
