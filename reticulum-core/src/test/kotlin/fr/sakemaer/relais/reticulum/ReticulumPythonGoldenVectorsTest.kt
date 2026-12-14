package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.Ed25519
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxst.LxstConstants
import fr.sakemaer.relais.reticulum.rns.PathSelectionPolicy
import fr.sakemaer.relais.reticulum.rns.ReticulumSpecVersions
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Offline verification of Relais wire codecs, hashes, cryptography, and protocol constants
 * against golden vectors generated directly from unmodified PyPI packages
 * (`rns==1.6.2`, `lxmf==1.3.2`, `lxst==0.6.2`), plus single-source version sync enforcement.
 */
class ReticulumPythonGoldenVectorsTest {

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected EOF")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (src[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                require(src[pos] == ':')
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (src[pos] == '}') { pos++; return map }
                require(src[pos] == ',')
                pos++
            }
        }

        private fun parseArray(): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (src[pos] == ']') { pos++; return list }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (src[pos] == ']') { pos++; return list }
                require(src[pos] == ',')
                pos++
            }
        }

        private fun parseString(): String {
            require(src[pos] == '"')
            pos++
            val sb = StringBuilder()
            while (src[pos] != '"') {
                val c = src[pos++]
                if (c == '\\') {
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else sb.append(c)
            }
            pos++
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < src.length && src[pos] in "-+0123456789.eE") pos++
            val raw = src.substring(start, pos)
            return if (raw.contains('.') || raw.contains('e') || raw.contains('E')) raw.toDouble() else raw.toLong()
        }

        private fun expect(lit: String) {
            require(src.startsWith(lit, pos))
            pos += lit.length
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadVectors(): Map<String, Any?> {
        val text = javaClass.getResourceAsStream("/spec-golden-vectors.json")!!
            .bufferedReader(Charsets.UTF_8)
            .readText()
        return JsonParser(text).parseValue() as Map<String, Any?>
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "AGENTS.md").isFile) return dir
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun specVersionsStaySynchronizedAcrossCodeRequirementsGoldenVectorsAndDocs() {
        val vec = loadVectors()
        val versions = vec["versions"] as Map<String, Any?>
        assertEquals(ReticulumSpecVersions.RNS_VERSION, versions["rns"])
        assertEquals(ReticulumSpecVersions.LXMF_VERSION, versions["lxmf"])
        assertEquals(ReticulumSpecVersions.LXST_VERSION, versions["lxst"])

        val root = findRepoRoot()
        val reqs = File(root, "scripts/interop/requirements-spec.txt").readText()
        assertTrue(reqs.contains("rns==${ReticulumSpecVersions.RNS_VERSION}"))
        assertTrue(reqs.contains("lxmf==${ReticulumSpecVersions.LXMF_VERSION}"))
        assertTrue(reqs.contains("lxst==${ReticulumSpecVersions.LXST_VERSION}"))

        val notices = File(root, "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedOpenSourceNotices.kt").readText()
        assertTrue(notices.contains(ReticulumSpecVersions.RNS_VERSION))
        assertTrue(notices.contains(ReticulumSpecVersions.LXMF_VERSION))
        assertTrue(notices.contains(ReticulumSpecVersions.LXST_VERSION))

        val arch = File(root, "ARCHITECTURE.md").readText()
        val agents = File(root, "AGENTS.md").readText()
        for (doc in listOf(arch, agents)) {
            assertTrue(doc.contains(ReticulumSpecVersions.RNS_VERSION))
            assertTrue(doc.contains(ReticulumSpecVersions.LXMF_VERSION))
            assertTrue(doc.contains(ReticulumSpecVersions.LXST_VERSION))
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun rns162IdentitiesHashesAnnouncesSignaturesAndEncryptionMatchPyPiVectors() {
        val rns = loadVectors()["rns"] as Map<String, Any?>
        assertEquals((rns["mtu"] as Number).toInt(), RnsConstants.MTU)
        assertEquals((rns["header_minsize"] as Number).toInt(), RnsConstants.HEADER_MINSIZE)
        assertEquals((rns["header_maxsize"] as Number).toInt(), RnsConstants.HEADER_MAXSIZE)
        assertEquals((rns["pathfinder_m"] as Number).toInt(), RnsConstants.PATHFINDER_M)
        assertEquals((rns["max_random_blobs"] as Number).toInt(), PathSelectionPolicy.MAX_RANDOM_BLOBS)

        assertEquals(rns["path_request_dest_hash_hex"], RelaisCryptoPrimitives.toHexLower(RnsTransport.PATH_REQUEST_DEST_HASH))

        val idA = RnsIdentity.fromPrivateKey(RelaisCryptoPrimitives.hexToBytes(rns["identity_a_prv_hex"] as String))
        val idB = RnsIdentity.fromPrivateKey(RelaisCryptoPrimitives.hexToBytes(rns["identity_b_prv_hex"] as String))
        assertEquals(rns["identity_a_pub_hex"], RelaisCryptoPrimitives.toHexLower(idA.publicKey))
        assertEquals(rns["identity_a_hash_hex"], idA.hexHash)
        assertEquals(rns["identity_b_pub_hex"], RelaisCryptoPrimitives.toHexLower(idB.publicKey))
        assertEquals(rns["identity_b_hash_hex"], idB.hexHash)

        assertEquals(
            rns["dest_a_lxmf_delivery_hex"],
            RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(idA, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)),
        )
        assertEquals(
            rns["dest_a_lxmf_propagation_hex"],
            RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(idA, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)),
        )
        assertEquals(
            rns["dest_a_lxst_telephony_hex"],
            RelaisCryptoPrimitives.toHexLower(RnsDestination.destinationHash(idA, LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)),
        )

        val annRaw = RelaisCryptoPrimitives.hexToBytes(rns["announce_standard_raw_hex"] as String)
        val annPkt = RnsPacket.unpack(annRaw)!!
        assertEquals(rns["announce_standard_hash_hex"], RelaisCryptoPrimitives.toHexLower(annPkt.packetHash()))
        val annInfo = RnsDestination.parseAndVerifyAnnounce(annPkt, enforceStamp = false)
        assertNotNull(annInfo)
        assertEquals("Alice Golden", LxmaUriCodec.decodeAnnounceAppData(annInfo!!.appData).displayName)
        assertEquals(8, LxmaUriCodec.decodeAnnounceAppData(annInfo.appData).stampCost)

        val prRaw = RelaisCryptoPrimitives.hexToBytes(rns["announce_path_response_raw_hex"] as String)
        val prPkt = RnsPacket.unpack(prRaw)!!
        assertEquals(RnsConstants.CONTEXT_PATH_RESPONSE, prPkt.context)
        assertNotNull(RnsDestination.parseAndVerifyAnnounce(prPkt, enforceStamp = false))

        val h1Pkt = RnsPacket.unpack(RelaisCryptoPrimitives.hexToBytes(rns["packet_h1_raw_hex"] as String))!!
        val h2Pkt = RnsPacket.unpack(RelaisCryptoPrimitives.hexToBytes(rns["packet_h2_raw_hex"] as String))!!
        assertEquals(rns["packet_shared_hash_hex"], RelaisCryptoPrimitives.toHexLower(h1Pkt.packetHash()))
        assertEquals(rns["packet_h2_hash_hex"], RelaisCryptoPrimitives.toHexLower(h2Pkt.packetHash()))

        val signInput = RelaisCryptoPrimitives.hexToBytes(rns["sign_input_hex"] as String)
        val sigA = RelaisCryptoPrimitives.hexToBytes(rns["signature_a_hex"] as String)
        assertTrue(Ed25519.verify(idA.ed25519Public32, signInput, sigA))

        val cipherB = RelaisCryptoPrimitives.hexToBytes(rns["ciphertext_for_b_hex"] as String)
        val plain = idB.decrypt(cipherB)
        assertArrayEquals(RelaisCryptoPrimitives.hexToBytes(rns["plaintext_hex"] as String), plain)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun lxmf132ConstantsAnnounceAppDataAndWireMessageMatchPyPiVectors() {
        val vec = loadVectors()
        val rns = vec["rns"] as Map<String, Any?>
        val lxmf = vec["lxmf"] as Map<String, Any?>
        val f = lxmf["fields"] as Map<String, Any?>

        assertEquals((f["FIELD_EMBEDDED_LXMS"] as Number).toInt(), LxmfConstants.FIELD_EMBEDDED_LXMS)
        assertEquals((f["FIELD_TELEMETRY"] as Number).toInt(), LxmfConstants.FIELD_TELEMETRY)
        assertEquals((f["FIELD_TELEMETRY_STREAM"] as Number).toInt(), LxmfConstants.FIELD_TELEMETRY_STREAM)
        assertEquals((f["FIELD_ICON_APPEARANCE"] as Number).toInt(), LxmfConstants.FIELD_ICON_APPEARANCE)
        assertEquals((f["FIELD_FILE_ATTACHMENTS"] as Number).toInt(), LxmfConstants.FIELD_FILE_ATTACHMENTS)
        assertEquals((f["FIELD_IMAGE"] as Number).toInt(), LxmfConstants.FIELD_IMAGE)
        assertEquals((f["FIELD_AUDIO"] as Number).toInt(), LxmfConstants.FIELD_AUDIO)
        assertEquals((f["FIELD_THREAD"] as Number).toInt(), LxmfConstants.FIELD_THREAD)
        assertEquals((f["FIELD_COMMANDS"] as Number).toInt(), LxmfConstants.FIELD_COMMANDS)
        assertEquals((f["FIELD_RESULTS"] as Number).toInt(), LxmfConstants.FIELD_RESULTS)
        assertEquals((f["FIELD_GROUP"] as Number).toInt(), LxmfConstants.FIELD_GROUP)
        assertEquals((f["FIELD_TICKET"] as Number).toInt(), LxmfConstants.FIELD_TICKET)
        assertEquals((f["FIELD_EVENT"] as Number).toInt(), LxmfConstants.FIELD_EVENT)
        assertEquals((f["FIELD_RNR_REFS"] as Number).toInt(), LxmfConstants.FIELD_RNR_REFS)
        assertEquals((f["FIELD_RENDERER"] as Number).toInt(), LxmfConstants.FIELD_RENDERER)
        assertEquals((f["FIELD_REPLY_TO"] as Number).toInt(), LxmfConstants.FIELD_REPLY_TO)
        assertEquals((f["FIELD_REPLY_QUOTE"] as Number).toInt(), LxmfConstants.FIELD_REPLY_QUOTE)
        assertEquals((f["FIELD_REACTION"] as Number).toInt(), LxmfConstants.FIELD_REACTION)
        assertEquals((f["FIELD_COMMENT"] as Number).toInt(), LxmfConstants.FIELD_COMMENT)
        assertEquals((f["COMMENT_FOR"] as Number).toInt(), LxmfConstants.COMMENT_FOR)
        assertEquals((f["FIELD_CONTINUATION"] as Number).toInt(), LxmfConstants.FIELD_CONTINUATION)
        assertEquals((f["CONTINUATION_OF"] as Number).toInt(), LxmfConstants.CONTINUATION_OF)
        assertEquals((f["FIELD_CUSTOM_TYPE"] as Number).toInt(), LxmfConstants.FIELD_CUSTOM_TYPE)
        assertEquals((f["FIELD_CUSTOM_DATA"] as Number).toInt(), LxmfConstants.FIELD_CUSTOM_DATA)
        assertEquals((f["FIELD_CUSTOM_META"] as Number).toInt(), LxmfConstants.FIELD_CUSTOM_META)
        assertEquals((f["FIELD_NON_SPECIFIC"] as Number).toInt(), LxmfConstants.FIELD_NON_SPECIFIC)
        assertEquals((f["FIELD_DEBUG"] as Number).toInt(), LxmfConstants.FIELD_DEBUG)

        assertEquals((lxmf["pn_meta_version"] as Number).toInt(), LxmaUriCodec.PN_META_VERSION)
        assertEquals((lxmf["pn_meta_name"] as Number).toInt(), LxmaUriCodec.PN_META_NAME)
        assertEquals((lxmf["pn_meta_impl_name"] as Number).toInt(), LxmaUriCodec.PN_META_IMPL_NAME)
        assertEquals((lxmf["sf_compression"] as Number).toInt(), LxmaUriCodec.SF_COMPRESSION)

        val fracMeta = LxmaUriCodec.decodeAnnounceAppData(RelaisCryptoPrimitives.hexToBytes(lxmf["delivery_app_data_fractional_hex"] as String))
        assertEquals((lxmf["delivery_parsed_stamp_cost"] as Number).toDouble(), fracMeta.stampCostExact!!, 1e-6)
        assertTrue(fracMeta.compressionSupported)

        val pnMeta = LxmaUriCodec.decodePropagationAnnounceAppData(RelaisCryptoPrimitives.hexToBytes(lxmf["pn_app_data_132_hex"] as String))
        assertTrue(pnMeta.isSpec132Valid)
        assertEquals("Golden PN", pnMeta.displayName)
        assertEquals("lxmd", pnMeta.implName)
        assertEquals("1.3.2", pnMeta.version)

        val idA = RnsIdentity.fromPrivateKey(RelaisCryptoPrimitives.hexToBytes(rns["identity_a_prv_hex"] as String))
        val destA = RelaisCryptoPrimitives.hexToBytes(rns["dest_a_lxmf_delivery_hex"] as String)
        val destB = RelaisCryptoPrimitives.hexToBytes(rns["dest_b_lxmf_delivery_hex"] as String)
        val packedHex = lxmf["lxm_packed_hex"] as String
        val directMsg = LxmfCodec.unpackDirect(RelaisCryptoPrimitives.hexToBytes(packedHex)) { src ->
            if (src.contentEquals(destA)) idA else null
        }
        assertNotNull(directMsg)
        assertTrue(directMsg!!.signatureValid)
        assertEquals(lxmf["lxm_hash_hex"], directMsg.messageHashHex)
        assertEquals("Spec Golden", directMsg.title)
        assertEquals("Hello from Python LXMF 1.3.2", directMsg.content)
        assertEquals("ab".repeat(32), LxmfInteractionCodec.decodeReply(directMsg.fields)?.replyToHashHex)
        assertEquals("ab".repeat(32), LxmfInteractionCodec.decodeComment(directMsg.fields)?.targetMessageHashHex)
        assertEquals(3, LxmfReadReceiptCodec.decodeCapabilitiesMask(directMsg.fields))

        // Opportunistic unpack without destination prefix must compute identical messageHash
        val oppMsg = LxmfCodec.unpackOpportunistic(
            destinationHash16 = destB,
            opportunisticBytes = RelaisCryptoPrimitives.hexToBytes(lxmf["lxm_opportunistic_bytes_hex"] as String),
            senderIdentityResolver = { src -> if (src.contentEquals(destA)) idA else null },
        )
        assertNotNull(oppMsg)
        assertEquals(lxmf["lxm_hash_hex"], oppMsg!!.messageHashHex)
        assertTrue(oppMsg.signatureValid)
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun lxst062ConstantsMatchPyPiVectors() {
        val lxst = loadVectors()["lxst"] as Map<String, Any?>
        assertEquals((lxst["status_busy"] as Number).toInt(), LxstConstants.STATUS_BUSY)
        assertEquals((lxst["status_rejected"] as Number).toInt(), LxstConstants.STATUS_REJECTED)
        assertEquals((lxst["status_calling"] as Number).toInt(), LxstConstants.STATUS_CALLING)
        assertEquals((lxst["status_available"] as Number).toInt(), LxstConstants.STATUS_AVAILABLE)
        assertEquals((lxst["status_ringing"] as Number).toInt(), LxstConstants.STATUS_RINGING)
        assertEquals((lxst["status_connecting"] as Number).toInt(), LxstConstants.STATUS_CONNECTING)
        assertEquals((lxst["status_established"] as Number).toInt(), LxstConstants.STATUS_ESTABLISHED)
        assertEquals((lxst["preferred_mode"] as Number).toInt(), LxstConstants.PREFERRED_MODE)
        assertEquals((lxst["preferred_profile"] as Number).toInt(), LxstConstants.PREFERRED_PROFILE)
        assertEquals((lxst["mode_full_duplex"] as Number).toInt(), LxstConstants.MODE_FULL_DUPLEX)
        assertEquals((lxst["mode_half_duplex"] as Number).toInt(), LxstConstants.MODE_HALF_DUPLEX)
        assertEquals((lxst["profile_quality_medium"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_MEDIUM)
        assertEquals((lxst["profile_quality_high"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_HIGH)
        assertEquals((lxst["profile_quality_max"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_MAX)
        assertEquals((lxst["profile_latency_ultra_low"] as Number).toInt(), LxstConstants.PROFILE_LATENCY_ULTRA_LOW)
        assertEquals((lxst["profile_latency_low"] as Number).toInt(), LxstConstants.PROFILE_LATENCY_LOW)
        assertEquals((lxst["profile_stream_balanced"] as Number).toInt(), LxstConstants.PROFILE_STREAM_BALANCED)
        assertEquals((lxst["profile_stream_high"] as Number).toInt(), LxstConstants.PROFILE_STREAM_HIGH)
    }
}
