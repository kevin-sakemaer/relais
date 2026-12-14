package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import java.security.SecureRandom

/**
 * Reticulum Destination hash derivation and cryptographic Announce creation/validation.
 */
object RnsDestination {

    data class AnnounceInfo(
        val destinationHash: ByteArray,
        val identity: RnsIdentity,
        val nameHash: ByteArray,
        val randomHash: ByteArray,
        val ratchetPublicKey: ByteArray?,
        val appData: ByteArray?,
        val hops: Int,
        val receivedAtMs: Long,
        val stampValue: Double? = null,
        val linkRequestCost: Double? = null,
    ) {
        val destHashHex: String get() = RelaisCryptoPrimitives.toHexLower(destinationHash)
        val identityHashHex: String get() = identity.hexHash
    }

    fun expandName(appName: String, vararg aspects: String): String {
        val parts = ArrayList<String>(1 + aspects.size)
        parts.add(appName)
        for (a in aspects) {
            if (a.isNotEmpty()) parts.add(a)
        }
        return parts.joinToString(".")
    }

    fun nameHash(appName: String, vararg aspects: String): ByteArray {
        val expanded = expandName(appName, *aspects)
        return RelaisCryptoPrimitives.sha256(expanded.toByteArray(Charsets.UTF_8))
            .copyOfRange(0, RnsConstants.NAME_HASH_BYTES)
    }

    fun destinationHash(nameHash10: ByteArray, identityHash16: ByteArray): ByteArray {
        require(nameHash10.size == RnsConstants.NAME_HASH_BYTES)
        require(identityHash16.size == RnsConstants.TRUNCATED_HASH_BYTES)
        val buf = ByteArray(RnsConstants.NAME_HASH_BYTES + RnsConstants.TRUNCATED_HASH_BYTES)
        System.arraycopy(nameHash10, 0, buf, 0, 10)
        System.arraycopy(identityHash16, 0, buf, 10, 16)
        return RelaisCryptoPrimitives.sha256(buf).copyOfRange(0, RnsConstants.TRUNCATED_HASH_BYTES)
    }

    fun destinationHash(identity: RnsIdentity, appName: String, vararg aspects: String): ByteArray =
        destinationHash(nameHash(appName, *aspects), identity.identityHash)

    fun destinationStampMaterial(
        destinationHash16: ByteArray,
        publicKey64: ByteArray,
        nameHash10: ByteArray,
    ): ByteArray {
        require(destinationHash16.size == RnsConstants.TRUNCATED_HASH_BYTES)
        require(publicKey64.size == RnsConstants.PUBLIC_KEY_BYTES)
        require(nameHash10.size == RnsConstants.NAME_HASH_BYTES)
        return ByteArray(16 + 64 + 10).apply {
            System.arraycopy(destinationHash16, 0, this, 0, 16)
            System.arraycopy(publicKey64, 0, this, 16, 64)
            System.arraycopy(nameHash10, 0, this, 80, 10)
        }
    }

    /**
     * Builds the 18-byte RNS 1.6.x extended announce trailer:
     * `[0xC1, extFlags, stamp14..., costBytes[1] (frac), costBytes[0] (int)]`.
     */
    fun encodeExtendedAnnounceTrailer(
        stamp14: ByteArray,
        linkRequestCost: Double = RnsConstants.DEFAULT_LR_COST,
        extFlags: Int = 0x00,
    ): ByteArray {
        require(stamp14.size == RnsConstants.STAMP_LENGTH) { "Destination stamp must be 14 bytes" }
        val costBytes = RnsStamps.costToBytes(linkRequestCost)
        return ByteArray(RnsConstants.EXT_PAYLOAD_LENGTH).apply {
            this[0] = RnsConstants.EXT_PAYLOAD_MARKER.toByte()
            this[1] = (extFlags and 0xFF).toByte()
            System.arraycopy(stamp14, 0, this, 2, RnsConstants.STAMP_LENGTH)
            this[16] = costBytes[1]
            this[17] = costBytes[0]
        }
    }

    fun buildAnnouncePacket(
        identity: RnsIdentity,
        appName: String,
        vararg aspects: String,
        appData: ByteArray? = null,
        ratchetPublic32: ByteArray? = null,
        random: SecureRandom = SecureRandom(),
        context: Int = RnsConstants.CONTEXT_NONE,
        destinationStamp14: ByteArray? = null,
        linkRequestCost: Double = RnsConstants.DEFAULT_LR_COST,
        announceEmittedSec: Long? = null,
    ): RnsPacket {
        require(identity.hasPrivateKey) { "Signing identity requires private key" }
        val nh = nameHash(appName, *aspects)
        val dh = destinationHash(nh, identity.identityHash)
        val wireAppData = if (destinationStamp14 != null) {
            val ext = encodeExtendedAnnounceTrailer(destinationStamp14, linkRequestCost)
            if (appData != null && appData.isNotEmpty()) {
                ByteArray(appData.size + ext.size).apply {
                    System.arraycopy(appData, 0, this, 0, appData.size)
                    System.arraycopy(ext, 0, this, appData.size, ext.size)
                }
            } else {
                ext
            }
        } else {
            appData
        }
        val pubKey = identity.publicKey
        val randomHash = ByteArray(RnsConstants.RANDOM_HASH_BYTES).apply {
            val timeBytes = ByteArray(5)
            val nowSec = announceEmittedSec ?: (System.currentTimeMillis() / 1000L)
            for (i in 0 until 5) {
                timeBytes[4 - i] = ((nowSec ushr (i * 8)) and 0xFF).toByte()
            }
            val rnd = ByteArray(5).also { random.nextBytes(it) }
            System.arraycopy(rnd, 0, this, 0, 5)
            System.arraycopy(timeBytes, 0, this, 5, 5)
        }
        val hasRatchet = ratchetPublic32 != null && ratchetPublic32.size == RnsConstants.RATCHET_BYTES
        val appLen = wireAppData?.size ?: 0
        val signedLen = 16 + 64 + 10 + 10 + (if (hasRatchet) 32 else 0) + appLen
        val signedData = ByteArray(signedLen)
        var p = 0
        System.arraycopy(dh, 0, signedData, p, 16); p += 16
        System.arraycopy(pubKey, 0, signedData, p, 64); p += 64
        System.arraycopy(nh, 0, signedData, p, 10); p += 10
        System.arraycopy(randomHash, 0, signedData, p, 10); p += 10
        if (hasRatchet) {
            System.arraycopy(ratchetPublic32!!, 0, signedData, p, 32); p += 32
        }
        if (wireAppData != null && wireAppData.isNotEmpty()) {
            System.arraycopy(wireAppData, 0, signedData, p, wireAppData.size)
        }

        val signature = identity.sign(signedData)
        val payloadLen = 64 + 10 + 10 + (if (hasRatchet) 32 else 0) + 64 + appLen
        val payload = ByteArray(payloadLen)
        p = 0
        System.arraycopy(pubKey, 0, payload, p, 64); p += 64
        System.arraycopy(nh, 0, payload, p, 10); p += 10
        System.arraycopy(randomHash, 0, payload, p, 10); p += 10
        if (hasRatchet) {
            System.arraycopy(ratchetPublic32!!, 0, payload, p, 32); p += 32
        }
        System.arraycopy(signature, 0, payload, p, 64); p += 64
        if (wireAppData != null && wireAppData.isNotEmpty()) {
            System.arraycopy(wireAppData, 0, payload, p, wireAppData.size)
        }

        return RnsPacket(
            headerType = RnsConstants.HEADER_1,
            contextFlag = if (hasRatchet) RnsConstants.FLAG_SET else RnsConstants.FLAG_UNSET,
            propagationType = RnsConstants.PROPAGATION_BROADCAST,
            destinationType = RnsConstants.DEST_SINGLE,
            packetType = RnsConstants.PKT_ANNOUNCE,
            hops = 0,
            destinationHash = dh,
            context = context,
            data = payload,
        )
    }

    fun parseAndVerifyAnnounce(
        packet: RnsPacket,
        nowMs: Long = System.currentTimeMillis(),
        enforceStamp: Boolean = false,
        requiredStampCost: Double = RnsConstants.DEFAULT_DESTINATION_COST,
    ): AnnounceInfo? {
        if (packet.packetType != RnsConstants.PKT_ANNOUNCE) return null
        val hasRatchet = packet.contextFlag == RnsConstants.FLAG_SET
        val minLen = 64 + 10 + 10 + (if (hasRatchet) 32 else 0) + 64
        val data = packet.data
        if (data.size < minLen) return null

        var p = 0
        val pubKey = data.copyOfRange(p, p + 64); p += 64
        val nameHash = data.copyOfRange(p, p + 10); p += 10
        val randomHash = data.copyOfRange(p, p + 10); p += 10
        val ratchetPub = if (hasRatchet) {
            data.copyOfRange(p, p + 32).also { p += 32 }
        } else {
            null
        }
        val signature = data.copyOfRange(p, p + 64); p += 64
        val rawAppData = if (p < data.size) data.copyOfRange(p, data.size) else null

        val identity = runCatching { RnsIdentity.fromPublicKey(pubKey) }.getOrNull() ?: return null
        val expectedDest = destinationHash(nameHash, identity.identityHash)
        if (!RelaisCryptoPrimitives.constantTimeEquals(expectedDest, packet.destinationHash)) {
            return null
        }

        val appLen = rawAppData?.size ?: 0
        val signedLen = 16 + 64 + 10 + 10 + (if (hasRatchet) 32 else 0) + appLen
        val signedData = ByteArray(signedLen)
        var sp = 0
        System.arraycopy(packet.destinationHash, 0, signedData, sp, 16); sp += 16
        System.arraycopy(pubKey, 0, signedData, sp, 64); sp += 64
        System.arraycopy(nameHash, 0, signedData, sp, 10); sp += 10
        System.arraycopy(randomHash, 0, signedData, sp, 10); sp += 10
        if (ratchetPub != null) {
            System.arraycopy(ratchetPub, 0, signedData, sp, 32); sp += 32
        }
        if (rawAppData != null && rawAppData.isNotEmpty()) {
            System.arraycopy(rawAppData, 0, signedData, sp, rawAppData.size)
        }

        if (!Ed25519.verify(identity.ed25519Public32, signedData, signature)) {
            return null
        }

        var cleanedAppData = rawAppData
        var parsedStampValue: Double? = null
        var parsedLrCost: Double? = null

        if (rawAppData != null && rawAppData.size >= RnsConstants.EXT_PAYLOAD_LENGTH) {
            val extOff = rawAppData.size - RnsConstants.EXT_PAYLOAD_LENGTH
            val marker = rawAppData[extOff].toInt() and 0xFF
            if (marker == RnsConstants.EXT_PAYLOAD_MARKER) {
                val extAnchor = rawAppData[extOff + 17].toInt() and 0xFF
                val extExtended = (extAnchor and 0x80) != 0
                val extLrCostI = extAnchor and 0x7F
                val extLrCostM = rawAppData[extOff + 16].toInt() and 0xFF
                val extLrCost = RnsStamps.costFromBytes(byteArrayOf(extLrCostI.toByte(), extLrCostM.toByte()))
                if (!extExtended && extLrCost <= RnsConstants.STAMP_COST_CAP) {
                    val stamp14 = rawAppData.copyOfRange(extOff + 2, extOff + 2 + RnsConstants.STAMP_LENGTH)
                    val material = destinationStampMaterial(packet.destinationHash, pubKey, nameHash)
                    val value = RnsStamps.stampValue(material, stamp14)
                    val minCostForStrip = if (enforceStamp) requiredStampCost else 6.0
                    if (RnsStamps.stampValid(stamp14, minCostForStrip, material)) {
                        parsedStampValue = value
                        parsedLrCost = extLrCost
                        cleanedAppData = if (extOff > 0) rawAppData.copyOfRange(0, extOff) else null
                    }
                }
            }
        }

        if (enforceStamp && (parsedStampValue == null || parsedStampValue < RnsStamps.quantizeCost(requiredStampCost))) {
            return null
        }

        return AnnounceInfo(
            destinationHash = packet.destinationHash.copyOf(),
            identity = identity,
            nameHash = nameHash,
            randomHash = randomHash,
            ratchetPublicKey = ratchetPub,
            appData = cleanedAppData,
            hops = packet.hops,
            receivedAtMs = nowMs,
            stampValue = parsedStampValue,
            linkRequestCost = parsedLrCost,
        )
    }
}
