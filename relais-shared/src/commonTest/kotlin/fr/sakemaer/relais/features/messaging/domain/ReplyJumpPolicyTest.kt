package fr.sakemaer.relais.features.messaging.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReplyJumpPolicyTest {

    private data class Msg(
        val hash: String,
        val body: String = "",
        val attachmentName: String = "",
    )

    private fun resolve(
        messages: List<Msg>,
        replyToHash: String,
        replyQuote: String,
        excludeHash: String = "",
        hasLeadingItem: Boolean = false,
    ): Int? = ReplyJumpPolicy.findTargetLazyIndex(
        messages = messages,
        replyToHash = replyToHash,
        replyQuote = replyQuote,
        excludeHash = excludeHash,
        hasLeadingItem = hasLeadingItem,
        hashOf = { it.hash },
        bodyOf = { it.body },
        attachmentNameOf = { it.attachmentName },
    )

    @Test
    fun exactHashMatchWinsAndSupportsLeadingTypingRowOffset() {
        val list = listOf(
            Msg("m0", "First"),
            Msg("m1", "Target body"),
            Msg("m2", "Target body reply"),
        )
        assertEquals(1, resolve(list, " M1 ", "Target body"))
        assertEquals(2, resolve(list, "m1", "Target body", hasLeadingItem = true))
        assertEquals(
            1,
            ReplyJumpPolicy.findTargetLazyIndex(
                messages = list,
                replyToHash = "m1",
                replyQuote = "Target body",
                hashOf = { it.hash },
                bodyOf = { it.body },
                attachmentNameOf = { it.attachmentName },
            ),
        )
    }

    @Test
    fun fallsBackToBodyPrefixOrAttachmentNameWhileExcludingReplyingMessage() {
        val list = listOf(
            Msg("reply_self", "Original caption quote"),
            Msg("blank_other", "   "),
            Msg("orig_text", "Original caption quote that is longer than preview"),
            Msg("orig_file", "", "diagram.pdf"),
        )
        assertEquals(2, resolve(list, "", "original caption quote", excludeHash = "reply_self"))
        assertEquals(3, resolve(list, "unknown_wire_hash", "diagram.pdf"))
        assertNull(resolve(list, "", "", excludeHash = "reply_self"))
        assertNull(resolve(list, "missing", "unmatched", excludeHash = "reply_self"))
        assertNull(resolve(listOf(Msg("only", "   ")), "other", "quote", excludeHash = "other"))
    }
}
