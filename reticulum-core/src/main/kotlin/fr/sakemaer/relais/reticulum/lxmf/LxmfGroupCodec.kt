package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * MsgPack group signaling & fan-out envelope codec using standard LXMF `FIELD_GROUP (0x0B)`.
 */
object LxmfGroupCodec {

    const val MAX_GROUP_MEMBERS = 32
    const val MAX_GROUP_NAME_CHARS = 64

    enum class GroupAction(val code: Int) {
        INVITE(LxmfConstants.GROUP_ACTION_INVITE),
        MESSAGE(LxmfConstants.GROUP_ACTION_MESSAGE),
        RENAME(LxmfConstants.GROUP_ACTION_RENAME),
        MEMBER_ADD(LxmfConstants.GROUP_ACTION_MEMBER_ADD),
        MEMBER_LEAVE(LxmfConstants.GROUP_ACTION_MEMBER_LEAVE);

        companion object {
            fun fromCode(code: Int): GroupAction? = entries.firstOrNull { it.code == code }
        }
    }

    data class GroupMemberDescriptor(
        val destHashHex: String,
        val displayName: String,
        val publicKeyHex: String? = null,
    )

    data class GroupEnvelope(
        val groupIdHex: String,
        val action: GroupAction,
        val groupName: String = "",
        val members: List<GroupMemberDescriptor> = emptyList(),
        val actorDestHashHex: String? = null,
    )

    fun encodeFields(envelope: GroupEnvelope): Map<Int, Any?> {
        val cleanGroupId = LxmaUriCodec.normalizeDestHashHex(envelope.groupIdHex) ?: return emptyMap()
        val inner = LinkedHashMap<Int, Any?>(5)
        inner[LxmfConstants.GROUP_ID] = RelaisCryptoPrimitives.hexToBytes(cleanGroupId)
        inner[LxmfConstants.GROUP_ACTION] = envelope.action.code

        val cleanName = envelope.groupName.trim().take(MAX_GROUP_NAME_CHARS)
        if (cleanName.isNotEmpty()) {
            inner[LxmfConstants.GROUP_NAME] = cleanName.toByteArray(Charsets.UTF_8)
        }

        if (envelope.members.isNotEmpty()) {
            val seen = HashSet<String>()
            val encodedMembers = ArrayList<List<Any?>>(minOf(envelope.members.size, MAX_GROUP_MEMBERS))
            for (member in envelope.members) {
                if (encodedMembers.size >= MAX_GROUP_MEMBERS) break
                val cleanDest = LxmaUriCodec.normalizeDestHashHex(member.destHashHex) ?: continue
                if (!seen.add(cleanDest)) continue
                val memberName = member.displayName.trim().take(LxmfContactCardCodec.MAX_NAME_CHARS)
                    .ifBlank { cleanDest.take(8) }
                val cleanPk = LxmaUriCodec.normalizePublicKeyHex(member.publicKeyHex)
                    ?.takeIf { LxmaUriCodec.isPublicKeyMatchingLxmfDest(it, cleanDest) }
                val row = ArrayList<Any?>(3)
                row.add(RelaisCryptoPrimitives.hexToBytes(cleanDest))
                row.add(memberName.toByteArray(Charsets.UTF_8))
                if (cleanPk != null) {
                    row.add(RelaisCryptoPrimitives.hexToBytes(cleanPk))
                }
                encodedMembers.add(row)
            }
            if (encodedMembers.isNotEmpty()) {
                inner[LxmfConstants.GROUP_MEMBERS] = encodedMembers
            }
        }

        val cleanActor = LxmaUriCodec.normalizeDestHashHex(envelope.actorDestHashHex)
        if (cleanActor != null) {
            inner[LxmfConstants.GROUP_ACTOR] = RelaisCryptoPrimitives.hexToBytes(cleanActor)
        }

        return mapOf(LxmfConstants.FIELD_GROUP to inner)
    }

    fun decode(fields: Map<Int, Any?>): GroupEnvelope? {
        val rawMap = fields[LxmfConstants.FIELD_GROUP] as? Map<*, *> ?: return null
        val groupIdHex = extractDestHashHex(lookupIntKey(rawMap, LxmfConstants.GROUP_ID)) ?: return null
        val actionCode = (lookupIntKey(rawMap, LxmfConstants.GROUP_ACTION) as? Number)?.toInt() ?: return null
        val action = GroupAction.fromCode(actionCode) ?: return null

        val groupName = extractUtf8(lookupIntKey(rawMap, LxmfConstants.GROUP_NAME))
            ?.trim()
            ?.take(MAX_GROUP_NAME_CHARS)
            .orEmpty()

        val rawMembers = lookupIntKey(rawMap, LxmfConstants.GROUP_MEMBERS) as? List<*>
        val members = ArrayList<GroupMemberDescriptor>()
        if (rawMembers != null) {
            val seen = HashSet<String>()
            for (entry in rawMembers) {
                if (members.size >= MAX_GROUP_MEMBERS) break
                val tuple = entry as? List<*> ?: continue
                val destHex = extractDestHashHex(tuple.getOrNull(0)) ?: continue
                if (!seen.add(destHex)) continue
                val name = extractUtf8(tuple.getOrNull(1))
                    ?.trim()
                    ?.take(LxmfContactCardCodec.MAX_NAME_CHARS)
                    ?.ifBlank { destHex.take(8) }
                    ?: destHex.take(8)
                val pk = extractPublicKeyHex(tuple.getOrNull(2))
                    ?.takeIf { LxmaUriCodec.isPublicKeyMatchingLxmfDest(it, destHex) }
                members.add(GroupMemberDescriptor(destHashHex = destHex, displayName = name, publicKeyHex = pk))
            }
        }

        val actorHex = extractDestHashHex(lookupIntKey(rawMap, LxmfConstants.GROUP_ACTOR))
        return GroupEnvelope(
            groupIdHex = groupIdHex,
            action = action,
            groupName = groupName,
            members = members,
            actorDestHashHex = actorHex,
        )
    }

    private fun lookupIntKey(map: Map<*, *>, key: Int): Any? {
        for ((k, v) in map) {
            if ((k as? Number)?.toInt() == key || k?.toString() == key.toString()) return v
        }
        return null
    }

    private fun extractDestHashHex(raw: Any?): String? = when (raw) {
        is ByteArray -> if (raw.size == 16) RelaisCryptoPrimitives.toHexLower(raw) else null
        is String -> LxmaUriCodec.normalizeDestHashHex(raw)
        else -> null
    }

    private fun extractPublicKeyHex(raw: Any?): String? = when (raw) {
        is ByteArray -> if (raw.size == 64) RelaisCryptoPrimitives.toHexLower(raw) else null
        is String -> LxmaUriCodec.normalizePublicKeyHex(raw)
        else -> null
    }

    private fun extractUtf8(raw: Any?): String? = when (raw) {
        is ByteArray -> String(raw, Charsets.UTF_8)
        is String -> raw
        else -> null
    }
}
