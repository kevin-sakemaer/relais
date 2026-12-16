package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.di.desktopModule
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryDisplayState
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files

class DesktopSharedDomainParityTest {

    private lateinit var tempDir: File
    private lateinit var db: DesktopDatabase
    private lateinit var engine: DesktopNodeEngine
    private lateinit var controller: DesktopAppController
    private lateinit var handler: DesktopInboundHandler
    private lateinit var contactsDao: DesktopContactsGroupsDao
    private lateinit var identityDao: DesktopIdentityNetworkDao
    private lateinit var messagesDao: DesktopMessagesDao

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-desktop-parity").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempDir.path, osName = "Linux")
        val app = startKoin { modules(desktopModule(dirs, useOsSecretBackend = false, enableNetworkSockets = false)) }
        db = app.koin.get()
        engine = app.koin.get()
        controller = app.koin.get()
        handler = app.koin.get()
        contactsDao = app.koin.get()
        identityDao = app.koin.get()
        messagesDao = app.koin.get()
    }

    @After
    fun tearDown() {
        runCatching { controller.shutdown() }
        runCatching { engine.shutdown() }
        runCatching { db.close() }
        runCatching { stopKoin() }
        tempDir.deleteRecursively()
    }

    @Test
    fun desktopInboundHandlerDelegatesToSharedUseCaseAndDeactivatesLeftGroupMembers() {
        val localId = RnsIdentity.generate()
        val transport = RnsTransport()
        val router = LxmfRouter(transport, localId)
        try {
        val myDestBytes = RnsDestination.destinationHash(localId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)

        val unknownId = RnsIdentity.generate()
        val unknownDestBytes = RnsDestination.destinationHash(unknownId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val unknownDestHex = RelaisCryptoPrimitives.toHexLower(unknownDestBytes)

        // Default privacy (OFF): text-only DMs from unknowns route to Message Requests (NOT main inbox), while media-only stays dropped
        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                unknownDestBytes,
                1749999.0,
                "",
                "",
                fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2, 3))),
                messageHash = ByteArray(32) { 0x01 },
            ),
            router,
        ) {}
        assertTrue(messagesDao.listMessages(unknownDestHex).isEmpty())
        assertTrue(messagesDao.listPendingRequests().isEmpty())

        handler.handleInboundLxmf(
            LxmfMessage(myDestBytes, unknownDestBytes, 1749999.5, "", "Salut", messageHash = ByteArray(32) { 0x03 }),
            router,
        ) {}
        assertEquals(1, messagesDao.listPendingRequests().size)
        assertEquals(unknownDestHex, messagesDao.listPendingRequests().first().contact.destHash)
        assertFalse(messagesDao.listPendingRequests().first().hadHiddenMedia)
        assertTrue(messagesDao.listConversations(includePendingRequests = false).none { it.id == unknownDestHex })

        // With unknown messages enabled, attachment-only messages from strangers are still dropped silently; captions store text-only and appear in inbox
        controller.setPrivacy("allow_unknown_messages", true)
        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                unknownDestBytes,
                1750000.0,
                "",
                "",
                fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2, 3))),
                messageHash = ByteArray(32) { 0x02 },
            ),
            router,
        ) {}
        assertEquals(1, messagesDao.listMessages(unknownDestHex).size)

        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                unknownDestBytes,
                1750000.5,
                "",
                "Bonjour",
                fields = LxmfAttachmentsCodec.encodeFields(image = LxmfAttachmentsCodec.ImageAttachment("png", byteArrayOf(1, 2, 3))),
                messageHash = ByteArray(32) { 0x09 },
            ),
            router,
        ) {}
        val reqMsgs = messagesDao.listMessages(unknownDestHex)
        assertEquals(2, reqMsgs.size)
        assertTrue(reqMsgs.all { it.kind == SharedMessageKind.TEXT && it.attachmentPath.isBlank() })
        assertEquals("Bonjour", reqMsgs[1].body)
        assertTrue(messagesDao.listConversations(includePendingRequests = true).any { it.id == unknownDestHex })

        // Trusted peer: direct text, read receipt, reaction, contact card, typing, group leave
        val aliceId = RnsIdentity.generate()
        val aliceDestBytes = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val aliceDest = RelaisCryptoPrimitives.toHexLower(aliceDestBytes)
        contactsDao.upsertContact(aliceDest, "Alice", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")

        val outMsgHash = RelaisCryptoPrimitives.toHexLower(ByteArray(32) { 0x55 })
        messagesDao.upsertMessage(
            SharedMessage(
                messageHash = outMsgHash,
                conversationId = aliceDest,
                isGroup = false,
                senderDestHash = router.deliveryDestHex,
                outgoing = true,
                body = "ping",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1750000_000L,
            ),
        )

        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                aliceDestBytes,
                1750001.0,
                "",
                "",
                fields = LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(outMsgHash), 1750002_000L),
                messageHash = ByteArray(32) { 0x03 },
            ),
            router,
        ) {}
        assertTrue((messagesDao.getMessage(outMsgHash)?.peerReadAtMs ?: 0L) > 0L)

        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                aliceDestBytes,
                1750002.0,
                "",
                "👍",
                fields = LxmfInteractionCodec.encodeReactionFields(outMsgHash, "👍"),
                messageHash = ByteArray(32) { 0x04 },
            ),
            router,
        ) {}
        assertEquals(
            listOf("👍"),
            messagesDao.listMessages(aliceDest).first { it.messageHash == outMsgHash }.reactions.map { it.emoji },
        )

        val carolId = RnsIdentity.generate()
        val carolDest = RelaisCryptoPrimitives.toHexLower(
            RnsDestination.destinationHash(carolId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
        )
        val carolPk = RelaisCryptoPrimitives.toHexLower(carolId.publicKey)
        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                aliceDestBytes,
                1750003.0,
                "",
                "",
                fields = LxmfContactCardCodec.encodeFields(LxmfContactCardCodec.ContactCardPayload(carolDest, "Carol", carolPk)),
                messageHash = ByteArray(32) { 0x05 },
            ),
            router,
        ) {}
        assertEquals(SharedMessageKind.CONTACT_CARD, messagesDao.listMessages(aliceDest).last().kind)

        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                aliceDestBytes,
                1750004.0,
                "",
                "",
                fields = LxmfTypingCodec.encodeTypingFields(LxmfTypingCodec.TypingActivity.TEXT),
                messageHash = ByteArray(32) { 0x06 },
            ),
            router,
        ) {}
        assertEquals(SharedTypingActivity.TEXT, handler.getTypingSummary(aliceDest, isGroup = false) { "Alice" }?.primaryActivity)

        // Group leave calls deactivateGroupMember via DesktopInboundStorageAdapter
        val gid = "aa".repeat(16)
        contactsDao.upsertGroup(gid, "Team", "ACTIVE", aliceDest)
        contactsDao.addGroupMember(gid, aliceDest, "Alice", RelaisCryptoPrimitives.toHexLower(aliceId.publicKey))
        assertEquals(1, contactsDao.listGroupMembers(gid).size)

        handler.handleInboundLxmf(
            LxmfMessage(
                myDestBytes,
                aliceDestBytes,
                1750005.0,
                "",
                "",
                fields = LxmfGroupCodec.encodeFields(LxmfGroupCodec.GroupEnvelope(gid, LxmfGroupCodec.GroupAction.MEMBER_LEAVE)),
                messageHash = ByteArray(32) { 0x07 },
            ),
            router,
        ) {}
        assertTrue(contactsDao.listGroupMembers(gid).isEmpty())
        } finally {
            runCatching { router.stop() }
            runCatching { transport.shutdown() }
        }
    }

    @Test
    fun desktopOpenTelemetryUsesCanonical17SensorsOutlierFilteringAnd24hExpiry() {
        val peerDest = "bb".repeat(16)
        contactsDao.upsertContact(peerDest, "SensorNode", trustState = "TRUSTED")
        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L

        // Expired sample > 24h must be excluded
        val expiredTs = nowMs - ContactLocationTrack.LAST_24_HOURS_MS - 120_000L
        contactsDao.insertTelemetrySample(
            "expired_1",
            peerDest,
            """{"lat":45.0,"lon":2.0,"acc":5.0,"ts":${expiredTs / 1000L},"batt":10}""",
            expiredTs,
        )
        controller.openTelemetry(peerDest)
        val expiredOnly = controller.state.value.telemetryDialog
        assertNotNull(expiredOnly)
        assertEquals(ContactTelemetryDisplayState.EMPTY, expiredOnly!!.overview.resolveDisplayState(true))

        // Insert recent trajectory + middle glitch spike + all 17 sensors
        val t1 = nowMs - 100_000L
        val t2 = nowMs - 80_000L
        val t3 = nowMs - 60_000L
        contactsDao.insertTelemetrySample(
            "s1",
            peerDest,
            """{"lat":43.6000,"lon":1.4400,"acc":8.0,"ts":${nowSec - 100},"live":true,"batt":84,"chg":true,"btemp":29.5,"spd":1.2,"brg":90.0,"pres":1013.2,"temp":21.5,"hum":48.0,"lux":450.0}""",
            t1,
        )
        contactsDao.insertTelemetrySample(
            "s2_spike",
            peerDest,
            """{"lat":48.8566,"lon":2.3522,"acc":15.0,"ts":${nowSec - 80}}""",
            t2,
        )
        contactsDao.insertTelemetrySample(
            "s3",
            peerDest,
            """{"lat":43.6002,"lon":1.4402,"acc":8.0,"ts":${nowSec - 60},"rssi":-70.0,"snr":10.5,"lq":96.0,"cpu":15.0,"ram":38.0,"nvm":52.0,"info":"Gateway OK","custom":{"fw":"0.3.2"}}""",
            t3,
        )

        controller.openTelemetry(peerDest)
        val dialog = controller.state.value.telemetryDialog
        assertNotNull(dialog)
        val overview = dialog!!.overview
        assertEquals(ContactTelemetryDisplayState.MAP, overview.resolveDisplayState(true))
        assertEquals(2, overview.track.pointsChronological.size) // glitch spike & >24h expired point excluded
        val extras = overview.latestReading?.extras
        assertNotNull(extras)
        assertEquals(84, overview.effectiveBatteryPercent)
        assertEquals(true, overview.effectiveBatteryCharging)
        assertEquals(29.5, extras!!.batteryTempC!!, 0.01)
        assertEquals(1.2, extras.speedMps!!, 0.01)
        assertEquals(90.0, extras.bearingDeg!!, 0.01)
        assertEquals(1013.2, extras.pressureHpa!!, 0.01)
        assertEquals(21.5, extras.temperatureC!!, 0.01)
        assertEquals(48.0, extras.humidityPct!!, 0.01)
        assertEquals(450.0, extras.lightLux!!, 0.01)
        assertEquals(-70.0, extras.rssiDbm!!, 0.01)
        assertEquals(10.5, extras.snrDb!!, 0.01)
        assertEquals(96.0, extras.linkQualityPct!!, 0.01)
        assertEquals(15.0, extras.cpuLoadPct!!, 0.01)
        assertEquals(38.0, extras.ramUsedPct!!, 0.01)
        assertEquals(52.0, extras.nvmUsedPct!!, 0.01)
        assertEquals("Gateway OK", extras.information)
        assertEquals("0.3.2", extras.customFields["fw"])
    }
}
