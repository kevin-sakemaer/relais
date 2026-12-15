package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.domain.ForwardAudioWireMode
import fr.sakemaer.relais.features.messaging.domain.ForwardImageWireMode
import fr.sakemaer.relais.features.messaging.domain.ForwardTarget
import fr.sakemaer.relais.features.messaging.domain.MessageForwardPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessageForwardPolicyTest {

    @Test
    fun canForwardSupportsAllUserKindsAndExcludesGroupEvents() {
        val validLoc = """{"lat":48.8566,"lon":2.3522,"live":true}"""
        val validCard = """{"dest":"${"aa".repeat(16)}","name":"Alice"}"""
        assertTrue(MessageForwardPolicy.canForward("text", "Hello", "", ""))
        assertFalse(MessageForwardPolicy.canForward("TEXT", "   ", "", ""))
        assertTrue(MessageForwardPolicy.canForward("IMAGE", "", "/vault/a.jpg", ""))
        assertFalse(MessageForwardPolicy.canForward("IMAGE", "cap", "", ""))
        assertTrue(MessageForwardPolicy.canForward("VIDEO", "", "/vault/v.mp4", ""))
        assertFalse(MessageForwardPolicy.canForward("VIDEO", "", " ", ""))
        assertTrue(MessageForwardPolicy.canForward("AUDIO", "", "/vault/voice.ogg", ""))
        assertFalse(MessageForwardPolicy.canForward("AUDIO", "", "", ""))
        assertTrue(MessageForwardPolicy.canForward("FILE", "", "/vault/doc.pdf", ""))
        assertFalse(MessageForwardPolicy.canForward("FILE", "", "", ""))
        assertTrue(MessageForwardPolicy.canForward("LOCATION", "", "", validLoc))
        assertFalse(MessageForwardPolicy.canForward("LOCATION", "", "", "{}"))
        assertTrue(MessageForwardPolicy.canForward("CONTACT_CARD", "", "", validCard))
        assertFalse(MessageForwardPolicy.canForward("CONTACT_CARD", "", "", """{"dest":"bad"}"""))
        assertFalse(MessageForwardPolicy.canForward("GROUP_EVENT", "Alice joined", "", ""))
    }

    @Test
    fun resolvesAudioAndImageWireModes() {
        assertEquals(ForwardAudioWireMode.OPUS_VOICE_NOTE, MessageForwardPolicy.resolveAudioWireMode("application/octet-stream", "voice.bin", isOggOpus = true))
        assertEquals(ForwardAudioWireMode.OPUS_VOICE_NOTE, MessageForwardPolicy.resolveAudioWireMode("audio/opus", "clip.bin", isOggOpus = false))
        assertEquals(ForwardAudioWireMode.OPUS_VOICE_NOTE, MessageForwardPolicy.resolveAudioWireMode("", "clip.opus", isOggOpus = false))
        assertEquals(ForwardAudioWireMode.FILE_ATTACHMENT, MessageForwardPolicy.resolveAudioWireMode("audio/mpeg", "song.mp3", isOggOpus = false))

        assertEquals(ForwardImageWireMode.LXMF_IMAGE, MessageForwardPolicy.resolveImageWireMode(1_024L))
        assertEquals(ForwardImageWireMode.LXMF_IMAGE, MessageForwardPolicy.resolveImageWireMode(MessageForwardPolicy.MAX_LXMF_IMAGE_FIELD_BYTES))
        assertEquals(ForwardImageWireMode.FILE_ATTACHMENT, MessageForwardPolicy.resolveImageWireMode(0L))
        assertEquals(ForwardImageWireMode.FILE_ATTACHMENT, MessageForwardPolicy.resolveImageWireMode(MessageForwardPolicy.MAX_LXMF_IMAGE_FIELD_BYTES + 1L))
    }

    @Test
    fun sanitizesLocationMetadataAndForcesStaticPin() {
        assertNull(MessageForwardPolicy.sanitizeLocationMetadataForForward(""))
        assertNull(MessageForwardPolicy.sanitizeLocationMetadataForForward("""{"lon":2.3}"""))
        assertNull(MessageForwardPolicy.sanitizeLocationMetadataForForward("""{"lat":48.8}"""))
        assertNull(MessageForwardPolicy.sanitizeLocationMetadataForForward("""{"lat":95.0,"lon":2.0}"""))
        assertNull(MessageForwardPolicy.sanitizeLocationMetadataForForward("""{"lat":48.8,"lon":-181.0}"""))

        val full = """{"lat":48.8566,"lon":2.3522,"alt":35.5,"acc":8.0,"ts":1700000000,"live":true,"batt":85,"chg":false}"""
        val sanitized = MessageForwardPolicy.sanitizeLocationMetadataForForward(full)!!
        assertTrue(sanitized.contains(""""live":false"""))
        assertTrue(sanitized.contains(""""batt":85"""))
        assertTrue(sanitized.contains(""""chg":false"""))

        val minimal = MessageForwardPolicy.sanitizeLocationMetadataForForward("""{"lat":-12.5,"lon":120.25,"batt":999}""")!!
        assertTrue(minimal.contains(""""alt":0.0"""))
        assertTrue(minimal.contains(""""acc":0.0"""))
        assertTrue(minimal.contains(""""ts":0"""))
        assertFalse(minimal.contains(""""batt":"""))
        assertFalse(minimal.contains(""""chg":"""))
    }

    @Test
    fun sanitizesContactCardMetadataAndHandlesEscapesAndLegacyKeys() {
        assertNull(MessageForwardPolicy.sanitizeContactCardMetadataForForward("   "))
        assertNull(MessageForwardPolicy.sanitizeContactCardMetadataForForward("""{"name":"NoDest"}"""))
        assertNull(MessageForwardPolicy.sanitizeContactCardMetadataForForward("""{"dest":"1234"}"""))

        val pk = "ab".repeat(64)
        val escaped = """{"destHash":"${"CD".repeat(16)}","displayName":"Bob \"Mesh\"","publicKeyHex":"$pk","note":"line1\nline2\r\t\\/end\u0020"}"""
        val out = MessageForwardPolicy.sanitizeContactCardMetadataForForward(escaped)
        assertNotNull(out)
        assertTrue(out.contains(""""dest":"${"cd".repeat(16)}""""))
        assertTrue(out.contains(""""pk":"$pk""""))
        assertTrue(out.contains("Bob \\\"Mesh\\\""))

        val badPk = MessageForwardPolicy.sanitizeContactCardMetadataForForward("""{"dest":"${"ef".repeat(16)}","pk":"short"}""")!!
        assertTrue(badPk.contains("\"pk\":\"\""))
    }

    @Test
    fun filtersAndDeduplicatesEligibleTargets() {
        val targets = listOf(
            ForwardTarget("__self_notes__", isGroup = false, displayName = "Note to Self"),
            ForwardTarget("  " + "AA".repeat(16) + "  ", isGroup = false, displayName = "Alice", subtitle = "Trusted"),
            ForwardTarget("aa".repeat(16), isGroup = false, displayName = "Alice Duplicate"),
            ForwardTarget(" ", isGroup = false, displayName = "Blank"),
            ForwardTarget("cc".repeat(16), isGroup = true, displayName = "Field Team", subtitle = "Group"),
        )
        val all = MessageForwardPolicy.filterEligibleTargets(targets, "")
        assertEquals(3, all.size)
        assertEquals(1, MessageForwardPolicy.filterEligibleTargets(targets, "field").size)
        assertEquals(1, MessageForwardPolicy.filterEligibleTargets(targets, "trusted").size)
        assertEquals(1, MessageForwardPolicy.filterEligibleTargets(targets, "aa".repeat(16)).size)
        assertTrue(MessageForwardPolicy.filterEligibleTargets(targets, "nomatch").isEmpty())
    }
}
