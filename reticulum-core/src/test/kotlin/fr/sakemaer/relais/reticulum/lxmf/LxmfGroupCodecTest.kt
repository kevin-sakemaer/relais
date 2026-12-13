package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LxmfGroupCodecTest {

    private fun lxmfDest(id: RnsIdentity): ByteArray =
        RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

    @Test
    fun allGroupActionsRoundTripThroughLxmfCodec() {
        val alice = RnsIdentity.generate()
        val bob = RnsIdentity.generate()
        val charlie = RnsIdentity.generate()
        val groupId = "11223344556677889900aabbccddeeff"
        val aliceHex = RelaisCryptoPrimitives.toHexLower(lxmfDest(alice))
        val bobHex = RelaisCryptoPrimitives.toHexLower(lxmfDest(bob))
        val charlieHex = RelaisCryptoPrimitives.toHexLower(lxmfDest(charlie))

        for (action in LxmfGroupCodec.GroupAction.entries) {
            val env = LxmfGroupCodec.GroupEnvelope(
                groupIdHex = groupId,
                action = action,
                groupName = "Famille",
                members = listOf(
                    LxmfGroupCodec.GroupMemberDescriptor(aliceHex, "Alice", RelaisCryptoPrimitives.toHexLower(alice.publicKey)),
                    LxmfGroupCodec.GroupMemberDescriptor(bobHex, "Bob", RelaisCryptoPrimitives.toHexLower(bob.publicKey)),
                    LxmfGroupCodec.GroupMemberDescriptor(charlieHex, "Charlie", null),
                ),
                actorDestHashHex = aliceHex,
            )
            val packed = LxmfCodec.packDirect(
                LxmfMessage(
                    destinationHash = lxmfDest(bob),
                    sourceHash = lxmfDest(alice),
                    timestampSeconds = 1_700_000_020.0,
                    title = "",
                    content = "Hello group",
                    fields = LxmfGroupCodec.encodeFields(env),
                ),
                alice,
            )
            val unpacked = LxmfCodec.unpackDirect(packed.fullBytes) { alice }
            assertNotNull(unpacked)
            val decoded = LxmfGroupCodec.decode(unpacked.fields)
            assertNotNull(decoded)
            assertEquals(groupId, decoded.groupIdHex)
            assertEquals(action, decoded.action)
            assertEquals("Famille", decoded.groupName)
            assertEquals(3, decoded.members.size)
            assertEquals(aliceHex, decoded.actorDestHashHex)
            assertNotNull(decoded.members[0].publicKeyHex)
            assertNull(decoded.members[2].publicKeyHex)
        }
    }

    @Test
    fun groupCapsAtMaxMembersAndStripsSpoofedKeys() {
        val mallory = RnsIdentity.generate()
        val malloryPk = RelaisCryptoPrimitives.toHexLower(mallory.publicKey)
        val members = (1..40).map { idx ->
            val id = RnsIdentity.generate()
            LxmfGroupCodec.GroupMemberDescriptor(
                destHashHex = RelaisCryptoPrimitives.toHexLower(lxmfDest(id)),
                displayName = "Member $idx",
                publicKeyHex = malloryPk, // mismatched on purpose
            )
        }
        val fields = LxmfGroupCodec.encodeFields(
            LxmfGroupCodec.GroupEnvelope(
                groupIdHex = "abcdef0123456789abcdef0123456789",
                action = LxmfGroupCodec.GroupAction.INVITE,
                groupName = "Big Group",
                members = members,
            ),
        )
        val decoded = LxmfGroupCodec.decode(fields)
        assertNotNull(decoded)
        assertEquals(LxmfGroupCodec.MAX_GROUP_MEMBERS, decoded.members.size)
        assertTrue(decoded.members.all { it.publicKeyHex == null })
    }

    @Test
    fun attachmentVideoDetectionAndSizeEstimate() {
        assertTrue(LxmfAttachmentsCodec.isVideoFileName("clip.MP4"))
        assertTrue(LxmfAttachmentsCodec.isVideoFileName("vacances.mov"))
        assertFalse(LxmfAttachmentsCodec.isVideoFileName("document.pdf"))
        val size = LxmfAttachmentsCodec.estimateFieldsPayloadBytes(
            files = listOf(LxmfAttachmentsCodec.FileAttachment("clip.mp4", ByteArray(100_000))),
        )
        assertTrue(size > 100_000)
    }
}
