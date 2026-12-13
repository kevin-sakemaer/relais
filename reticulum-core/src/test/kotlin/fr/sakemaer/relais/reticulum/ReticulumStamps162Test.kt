package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.DestinationStampStore
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsPacket
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsStamps
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class ReticulumStamps162Test {

    private class LocalMemoryIface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.IN_MEMORY
        override val bitrateBps: Long = 1_000_000L
        override var isOnline: Boolean = true
        override var txBytes: Long = 0L
        override var rxBytes: Long = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow
        var peer: LocalMemoryIface? = null
        val sentFrames = mutableListOf<ByteArray>()

        override suspend fun start() {}
        override suspend fun stop() {
            isOnline = false
        }

        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            txBytes += frame.size
            sentFrames += frame.copyOf()
            peer?.let {
                it.rxBytes += frame.size
                it.flow.emit(frame.copyOf())
            }
            return true
        }
    }

    private fun pair(a: LocalMemoryIface, b: LocalMemoryIface) {
        a.peer = b
        b.peer = a
    }

    @Test
    fun authoritativeTableDigestAndPrmMatchUpstream162() {
        assertTrue(RnsStamps.verifyAuthoritativeTable())
        assertEquals(256, RnsStamps.TAB.size)
        assertEquals(1L shl 33, RnsStamps.TAB[0])
    }

    @Test
    fun fastSha256MidstateMatchesMessageDigestAcrossLengths() {
        val md = MessageDigest.getInstance("SHA-256")
        val lengths = listOf(0, 14, 32, 46, 55, 56, 63, 64, 65, 90, 104, 128, 200)
        for (materialLen in lengths) {
            for (suffixLen in listOf(14, 32)) {
                val material = ByteArray(materialLen) { ((it * 31 + materialLen) and 0xFF).toByte() }
                val suffix = ByteArray(suffixLen) { ((it * 17 + suffixLen) and 0xFF).toByte() }
                val expected = md.digest(material + suffix)
                val mid = RnsStamps.FastSha256Midstate(material, suffixLen)
                val runner = mid.newRunner(suffix)
                val actual = runner.digest()
                assertArrayEquals("Mismatch for materialLen=$materialLen suffixLen=$suffixLen", expected, actual)
            }
        }
    }

    @Test
    fun fixedPointCostAndStampValidationRoundTrip() = runBlocking {
        for (cost in listOf(0.0, 12.5, 15.8, 23.5, 25.0, 100.0)) {
            val encoded = RnsStamps.costToBytes(cost)
            val decoded = RnsStamps.costFromBytes(encoded)
            assertEquals(RnsStamps.quantizeCost(cost), decoded, 1e-6)
        }

        val material = ByteArray(90) { (it * 7).toByte() }
        val res = RnsStamps.generateStamp(material, targetCost = 12.5, stampSize = 14, timeoutMs = 10_000L)
        assertNotNull(res)
        assertEquals(14, res!!.stamp.size)
        assertTrue(RnsStamps.stampValid(res.stamp, 12.5, material))
        assertTrue(res.value >= 12.5)
        assertEquals(res.value, RnsStamps.stampValue(material, res.stamp), 1e-6)
    }

    @Test
    fun announceWith162ExtendedTrailerAndUnstampedRejection() = runBlocking {
        val id = RnsIdentity.generate()
        val nameHash = RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val destHash = RnsDestination.destinationHash(nameHash, id.identityHash)
        val material = RnsDestination.destinationStampMaterial(destHash, id.publicKey, nameHash)

        val stamped = RnsStamps.generateStamp(material, targetCost = 10.0, stampSize = 14, timeoutMs = 10_000L)
        assertNotNull(stamped)

        val lxmfAppData = LxmaUriCodec.encodeAnnounceAppData("Alpine Node", stampCost = 9)
        val pkt = RnsDestination.buildAnnouncePacket(
            identity = id,
            appName = LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_DELIVERY,
            appData = lxmfAppData,
            destinationStamp14 = stamped!!.stamp,
            linkRequestCost = 12.5,
        )

        val unpacked = RnsPacket.unpack(pkt.pack())!!
        val parsed = RnsDestination.parseAndVerifyAnnounce(unpacked, enforceStamp = true, requiredStampCost = 10.0)
        assertNotNull(parsed)
        assertNotNull(parsed!!.stampValue)
        assertTrue(parsed.stampValue!! >= 10.0)
        assertEquals(12.5, parsed.linkRequestCost!!, 1e-6)
        assertArrayEquals(lxmfAppData, parsed.appData)
        val decodedMeta = LxmaUriCodec.decodeAnnounceAppData(parsed.appData)
        assertEquals("Alpine Node", decodedMeta.displayName)
        assertEquals(9, decodedMeta.stampCost)

        // Unstamped announce must fail when enforceStamp = true, and succeed when enforceStamp = false
        val legacyPkt = RnsDestination.buildAnnouncePacket(
            identity = id,
            appName = LxmfConstants.APP_NAME,
            LxmfConstants.ASPECT_DELIVERY,
            appData = lxmfAppData,
        )
        assertNull(RnsDestination.parseAndVerifyAnnounce(legacyPkt, enforceStamp = true, requiredStampCost = 10.0))
        val legacyParsed = RnsDestination.parseAndVerifyAnnounce(legacyPkt, enforceStamp = false)
        assertNotNull(legacyParsed)
        assertNull(legacyParsed!!.stampValue)
    }

    @Test
    fun stampedLinkRequestAndFullLxmf132ResourceDeliveryAnd2HopHeader2Routing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val stampStoreA = object : DestinationStampStore {
            private val map = HashMap<String, ByteArray>()
            override fun loadStamp(destHashHex: String): ByteArray? = map[destHashHex]
            override fun saveStamp(destHashHex: String, stamp14: ByteArray, value: Double) {
                map[destHashHex] = stamp14.copyOf()
            }
        }
        val testConfig = RnsStampConfig(
            stampDestinations = true,
            destinationTargetValue = 10.0,
            destinationLinkCost = RnsConstants.DEFAULT_LR_COST,
            stampLinkRequests = true,
            alwaysStampLinkRequests = true,
            defaultLinkRequestCost = RnsConstants.DEFAULT_LR_COST,
            stampPathRequests = true,
            pathRequestValue = RnsConstants.DEFAULT_PR_VALUE,
            enforceInboundStamps = true,
            inboundDestinationMinCost = 10.0,
        )
        val tA = RnsTransport(scope = scope, stampConfig = testConfig, stampStore = stampStoreA)
        val tB = RnsTransport(scope = scope, stampConfig = testConfig)
        val ifA = LocalMemoryIface("a")
        val ifB = LocalMemoryIface("b")
        pair(ifA, ifB)
        tA.registerInterface(ifA)
        tB.registerInterface(ifB)

        val idA = RnsIdentity.generate()
        val idB = RnsIdentity.generate()
        val routerA = LxmfRouter(tA, idA, displayName = "Alpha", stampCost = 8).apply { start() }
        val routerB = LxmfRouter(tB, idB, displayName = "Bravo", stampCost = 9).apply { start() }

        try {
            val waitAnn = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
            assertTrue(routerB.announce())
            val annEvt = withTimeout(5_000L) { waitAnn.await() }
            assertEquals(1, annEvt.announce.hops)
            assertEquals(12.5, annEvt.announce.linkRequestCost!!, 1e-6)
            assertEquals(12.5, tA.pathTable.recallLinkCost(routerB.deliveryDestHash)!!, 1e-6)

            // Record peer's LXMF stamp cost (normally handled by app/service)
            val metaB = LxmaUriCodec.decodeAnnounceAppData(annEvt.announce.appData)
            assertEquals("Bravo", metaB.displayName)
            assertEquals(9, metaB.stampCost)
            tA.pathTable.rememberLxmfStampCost(routerB.deliveryDestHash, metaB.stampCost!!)
            tB.pathTable.rememberIdentity(routerA.deliveryDestHash, idA)

            // Verify generated LINKREQUEST carries valid keystamp at production LR_COST = 12.5
            val t0 = System.currentTimeMillis()
            val payloadBytes = ByteArray(18_000) { (it * 13).toByte() }
            val waitMsg = async(start = CoroutineStart.UNDISPATCHED) { routerB.inboundMessages.first() }
            val result = routerA.sendMessage(
                destinationHash16 = routerB.deliveryDestHash,
                content = "",
                fields = LxmfAttachmentsCodec.encodeFields(
                    image = LxmfAttachmentsCodec.ImageAttachment("jpg", payloadBytes),
                ),
            )
            val elapsedMs = System.currentTimeMillis() - t0
            assertEquals(LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT, result.outcome)
            assertTrue("Expected fast stamped link + resource delivery, got ${elapsedMs}ms", elapsedMs < 15_000L)

            val lrPkt = ifA.sentFrames
                .mapNotNull { RnsPacket.unpack(it) }
                .firstOrNull { it.packetType == RnsConstants.PKT_LINKREQUEST }
            assertNotNull("Expected LINKREQUEST packet", lrPkt)
            val ephXPub = lrPkt!!.data.copyOfRange(0, 32)
            val ephEdPub = lrPkt.data.copyOfRange(32, 64)
            val lrMaterial = routerB.deliveryDestHash + ephEdPub
            assertTrue(
                "LINKREQUEST keystamp must satisfy production LR_COST=12.5",
                RnsStamps.stampValid(ephXPub, 12.5, lrMaterial),
            )

            val received = withTimeout(5_000L) { waitMsg.await() }
            assertNotNull(received.stamp)
            assertEquals(RnsConstants.LXMF_STAMP_LENGTH, received.stamp!!.size)
            assertTrue(RnsStamps.stampValid(received.stamp!!, 9.0, received.messageHash!!))
            assertTrue(received.signatureValid)
            val att = LxmfAttachmentsCodec.decodeFields(received.fields)
            assertArrayEquals(payloadBytes, att.image!!.bytes)

            // Verify 2-hop relay path fix: announce arriving with hops=1 (relayed by hub)
            // increments to hops=2 in handleRawInbound so subsequent packets use HEADER_2 + nextHop!
            val hubTransportId = RelaisCryptoPrimitives.hexToBytes("00112233445566778899aabbccddeeff")
            val idC = RnsIdentity.generate()
            val cNameHash = RnsDestination.nameHash(LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val cDest = RnsDestination.destinationHash(cNameHash, idC.identityHash)
            val cStamp = RnsStamps.generateStamp(
                RnsDestination.destinationStampMaterial(cDest, idC.publicKey, cNameHash),
                targetCost = 10.0,
            )!!.stamp
            val cAnnounceRaw = RnsDestination.buildAnnouncePacket(
                identity = idC,
                appName = LxmfConstants.APP_NAME,
                LxmfConstants.ASPECT_DELIVERY,
                appData = LxmaUriCodec.encodeAnnounceAppData("Charlie"),
                destinationStamp14 = cStamp,
            ).copy(
                headerType = RnsConstants.HEADER_2,
                propagationType = RnsConstants.PROPAGATION_TRANSPORT,
                transportId = hubTransportId,
                hops = 1,
            ).pack()
            tA.handleRawInbound(cAnnounceRaw, "tcp_hub")
            val pathC = tA.pathTable.getPath(cDest)
            assertNotNull(pathC)
            assertEquals(2, pathC!!.hops)
            assertArrayEquals(hubTransportId, pathC.nextHop)

            ifA.sentFrames.clear()
            tA.sendPacket(
                RnsPacket(
                    destinationType = RnsConstants.DEST_SINGLE,
                    packetType = RnsConstants.PKT_DATA,
                    destinationHash = cDest,
                    data = byteArrayOf(1, 2, 3),
                ),
            )
            delay(50L)
            val routed = RnsPacket.unpack(ifA.sentFrames.last())!!
            assertEquals(RnsConstants.HEADER_2, routed.headerType)
            assertArrayEquals(hubTransportId, routed.transportId)
        } finally {
            routerA.stop()
            routerB.stop()
            tA.shutdown()
            tB.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun pathRequest162StampedWireFormat64Bytes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val localTid = RelaisCryptoPrimitives.hexToBytes("aabbccddeeff00112233445566778899")
        val iface = LocalMemoryIface("tcp")
        val t = RnsTransport(
            scope = scope,
            stampConfig = RnsStampConfig.RETICULUM_1_6_2,
            localTransportIdHash = localTid,
        )
        t.registerInterface(iface)
        try {
            val targetDest = RelaisCryptoPrimitives.hexToBytes("11223344556677889900aabbccddeeff")
            t.requestPath(targetDest)
            delay(50L)
            assertFalse(iface.sentFrames.isEmpty())
            val pkt = RnsPacket.unpack(iface.sentFrames.last())!!
            assertEquals(RnsConstants.DEST_PLAIN, pkt.destinationType)
            assertEquals(RnsConstants.PR_STAMPED_LENGTH, pkt.data.size)
            assertArrayEquals(targetDest, pkt.data.copyOfRange(0, 16))
            assertArrayEquals(localTid, pkt.data.copyOfRange(16, 32))
            val tag = pkt.data.copyOfRange(32, 48)
            assertEquals(RnsConstants.EXT_PAYLOAD_MARKER, pkt.data[48].toInt() and 0xFF)
            assertEquals(0x00, pkt.data[49].toInt() and 0xFF)
            val prStamp = pkt.data.copyOfRange(50, 64)
            assertTrue(RnsStamps.stampValid(prStamp, RnsConstants.DEFAULT_PR_VALUE, targetDest + tag))
        } finally {
            t.shutdown()
            scope.cancel()
        }
    }
}
