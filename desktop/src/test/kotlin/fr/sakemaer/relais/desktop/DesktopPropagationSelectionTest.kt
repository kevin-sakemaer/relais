package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.delay
import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedRuntimeSnapshot
import fr.sakemaer.relais.shared.ui.screens.SharedPropagationPane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalTestApi::class)
class DesktopPropagationSelectionTest {

    private data class TestNode(
        val db: DesktopDatabase,
        val idDao: DesktopIdentityNetworkDao,
        val contactsDao: DesktopContactsGroupsDao,
        val msgsDao: DesktopMessagesDao,
        val engine: DesktopNodeEngine,
    )

    private class MemCable(
        override val id: String,
    ) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        override var isOnline: Boolean = false; private set
        override var txBytes: Long = 0L; private set
        override var rxBytes: Long = 0L; private set
        private val inbound = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = inbound.asSharedFlow()
        var peer: MemCable? = null

        override suspend fun start() { isOnline = true }
        override suspend fun stop() { isOnline = false }
        override suspend fun sendFrame(frame: ByteArray): Boolean {
            if (!isOnline) return false
            val target = peer ?: return false
            if (!target.isOnline) return false
            txBytes += frame.size
            target.rxBytes += frame.size
            return target.inbound.tryEmit(frame.copyOf())
        }
    }

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("relais-desktop-prop-sel").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun createNode(subDir: String, displayName: String): TestNode {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = File(tempDir, subDir).path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        val platform = DesktopPlatformActions(dirs)
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)
        val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
        val audio = DesktopAudioPipeline()
        val inbound = DesktopInboundHandler(idDao, contactsDao, msgsDao, vault, platform)
        idDao.resolveOrCreateIdentity(displayName, onboardingDone = true)
        val engine = DesktopNodeEngine(idDao, contactsDao, msgsDao, vault, audio, inbound, enableNetworkSockets = false)
        return TestNode(db, idDao, contactsDao, msgsDao, engine)
    }

    private fun registerPropHandler(
        transport: RnsTransport,
        pnIdentity: RnsIdentity,
        rejectAllRequests: Boolean,
        storedByTid: ConcurrentHashMap<String, Pair<String, ByteArray>> = ConcurrentHashMap(),
    ): Pair<ByteArray, String> {
        val destHash = RnsDestination.destinationHash(pnIdentity, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION)
        val destHex = RelaisCryptoPrimitives.toHexLower(destHash)
        transport.registerLocalDestination(
            RnsTransport.LocalDestinationHandler(
                destHash = destHash,
                identity = pnIdentity,
                onData = {},
                onLinkRequest = { reqPkt, ifaceId ->
                    RnsLink.acceptInbound(transport, reqPkt, pnIdentity, ifaceId) { link ->
                        var requesterHex: String? = null
                        link.onRemoteIdentified = { id ->
                            requesterHex = RelaisCryptoPrimitives.toHexLower(
                                RnsDestination.destinationHash(id, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY),
                            )
                        }
                        link.onRequest = { _, _, reqData ->
                            if (rejectAllRequests) {
                                0xF3
                            } else {
                                val reqList = reqData as? List<*>
                                val wants = reqList?.getOrNull(0) as? List<*>
                                val haves = reqList?.getOrNull(1) as? List<*>
                                when {
                                    wants == null && haves == null -> {
                                        val dst = requesterHex.orEmpty()
                                        storedByTid.entries
                                            .filter { it.value.first == dst }
                                            .map { e -> listOf<Any>(RelaisCryptoPrimitives.hexToBytes(e.key), e.value.second.size) }
                                    }
                                    wants == null && haves != null -> {
                                        haves.mapNotNull { it as? ByteArray }.forEach {
                                            storedByTid.remove(RelaisCryptoPrimitives.toHexLower(it))
                                        }
                                        0
                                    }
                                    wants != null -> wants.mapNotNull { w ->
                                        (w as? ByteArray)?.let { storedByTid[RelaisCryptoPrimitives.toHexLower(it)]?.second }
                                    }
                                    else -> 0
                                }
                            }
                        }
                    }
                },
            ),
        )
        return destHash to destHex
    }

    @Test
    fun autoModeUpgradesOffLegacyHighHopNodeToClosestAnnounce() = runBlocking {
        val node = createNode("upgrade", "Desktop")
        try {
            val staleId = RnsIdentity.generate()
            val closerId = RnsIdentity.generate()
            val staleHex = RelaisCryptoPrimitives.toHexLower(
                RnsDestination.destinationHash(staleId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION),
            )
            val closerHex = RelaisCryptoPrimitives.toHexLower(
                RnsDestination.destinationHash(closerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_PROPAGATION),
            )
            // Legacy DB row with only selected_propagation_node (4 hops) and no propagation_mode setting
            node.idDao.putSetting("selected_propagation_node", staleHex)
            node.idDao.upsertAnnounce(
                SharedAnnounce(staleHex, staleId.hexHash, RelaisCryptoPrimitives.toHexLower(staleId.publicKey), "StalePN", "lxmf.propagation", 4, "tcp_1", 1_000L),
            )
            node.idDao.upsertAnnounce(
                SharedAnnounce(closerHex, closerId.hexHash, RelaisCryptoPrimitives.toHexLower(closerId.publicKey), "CloserPN", "lxmf.propagation", 2, "tcp_2", 2_000L),
            )

            node.engine.startIfReady()
            assertEquals("auto", node.idDao.loadAppSettings().propagationMode)
            assertEquals(closerHex, node.engine.activePropagationHex())
            assertEquals(closerHex, RelaisCryptoPrimitives.toHexLower(node.engine.router!!.propagationNodeDestHash!!))
        } finally {
            node.engine.shutdown()
            node.db.close()
        }
    }

    @Test
    fun autoModeFailsOverAfterConsecutiveSyncFailuresAndFetchesOfflineMessage() = runBlocking {
        val bob = createNode("bob-failover", "BobDesktop")
        val relayTransport = RnsTransport()
        try {
            val deadPnId = RnsIdentity.generate()
            val healthyPnId = RnsIdentity.generate()
            val (deadPnDest, deadPnHex) = registerPropHandler(relayTransport, deadPnId, rejectAllRequests = true)
            val stored = ConcurrentHashMap<String, Pair<String, ByteArray>>()
            val (healthyPnDest, healthyPnHex) = registerPropHandler(relayTransport, healthyPnId, rejectAllRequests = false, storedByTid = stored)

            bob.idDao.upsertAnnounce(
                SharedAnnounce(deadPnHex, deadPnId.hexHash, RelaisCryptoPrimitives.toHexLower(deadPnId.publicKey), "DeadPN", "lxmf.propagation", 1, "bob-wire", 3_000L),
            )
            bob.idDao.upsertAnnounce(
                SharedAnnounce(healthyPnHex, healthyPnId.hexHash, RelaisCryptoPrimitives.toHexLower(healthyPnId.publicKey), "HealthyPN", "lxmf.propagation", 2, "bob-wire", 3_000L),
            )

            bob.engine.startIfReady()
            assertEquals(deadPnHex, bob.engine.activePropagationHex())
            val bobT = bob.engine.transport!!
            val bobId = bob.engine.localIdentity!!
            val bobDest = bob.engine.router!!.deliveryDestHash
            val bobDestHex = RelaisCryptoPrimitives.toHexLower(bobDest)

            val wireBob = MemCable("bob-wire")
            val wirePn = MemCable("pn-wire")
            wireBob.peer = wirePn; wirePn.peer = wireBob
            wireBob.start(); wirePn.start()
            bobT.registerInterface(wireBob)
            relayTransport.registerInterface(wirePn)

            // Store an offline LXMF message from Alice on healthyPn addressed to BobDesktop
            val aliceId = RnsIdentity.generate()
            val aliceDest = RnsDestination.destinationHash(aliceId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
            val aliceHex = RelaisCryptoPrimitives.toHexLower(aliceDest)
            bob.contactsDao.upsertContact(aliceHex, "AliceMobile", aliceId.hexHash, RelaisCryptoPrimitives.toHexLower(aliceId.publicKey), "TRUSTED")
            bobT.pathTable.rememberIdentity(aliceDest, aliceId)

            val packedDirect = LxmfCodec.packDirect(
                LxmfMessage(
                    destinationHash = bobDest,
                    sourceHash = aliceDest,
                    timestampSeconds = System.currentTimeMillis() / 1000.0,
                    title = "",
                    content = "offline msg from 22:47",
                ),
                aliceId,
            )
            val lxmWithoutDest = packedDirect.fullBytes.copyOfRange(16, packedDirect.fullBytes.size)
            val encrypted = bobId.encrypt(lxmWithoutDest)
            val blob = ByteArray(16 + encrypted.size).apply {
                System.arraycopy(bobDest, 0, this, 0, 16)
                System.arraycopy(encrypted, 0, this, 16, encrypted.size)
            }
            val tidHex = RelaisCryptoPrimitives.toHexLower(RelaisCryptoPrimitives.sha256(blob))
            stored[tidHex] = bobDestHex to blob

            bobT.pathTable.updatePath(deadPnDest, null, 1, wireBob.id)
            bobT.pathTable.updatePath(healthyPnDest, null, 2, wireBob.id)

            // Failure #1 stays on DeadPN; failure #2 cools down DeadPN, switches to HealthyPN, and immediately fetches message
            bob.engine.syncPropagationNow()
            assertEquals(deadPnHex, bob.engine.activePropagationHex())
            assertTrue(bob.msgsDao.listMessages(aliceHex).isEmpty())

            bob.engine.syncPropagationNow()
            assertEquals(healthyPnHex, bob.engine.activePropagationHex())
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && bob.msgsDao.listMessages(aliceHex).isEmpty()) {
                delay(25L)
            }
            val msgs = bob.msgsDao.listMessages(aliceHex)
            assertEquals(1, msgs.size)
            assertEquals("offline msg from 22:47", msgs.single().body)
        } finally {
            relayTransport.shutdown()
            bob.engine.shutdown()
            bob.db.close()
        }
    }

    @Test
    fun manualModePinsChosenNodePreseedsIdentityAndNeverFailsOver() = runBlocking {
        val node = createNode("manual-pin", "ManualDesktop")
        val relayTransport = RnsTransport()
        try {
            node.engine.startIfReady()
            val t = node.engine.transport!!
            val wireNode = MemCable("node-wire")
            val wirePn = MemCable("pn-wire")
            wireNode.peer = wirePn; wirePn.peer = wireNode
            wireNode.start(); wirePn.start()
            t.registerInterface(wireNode)
            relayTransport.registerInterface(wirePn)

            val deadPnId = RnsIdentity.generate()
            val healthyPnId = RnsIdentity.generate()
            val (deadPnDest, deadPnHex) = registerPropHandler(relayTransport, deadPnId, rejectAllRequests = true)
            val (_, healthyPnHex) = registerPropHandler(relayTransport, healthyPnId, rejectAllRequests = false)

            node.idDao.upsertAnnounce(
                SharedAnnounce(deadPnHex, deadPnId.hexHash, RelaisCryptoPrimitives.toHexLower(deadPnId.publicKey), "PinnedPN", "lxmf.propagation", 1, wireNode.id, 3_000L),
            )
            node.idDao.upsertAnnounce(
                SharedAnnounce(healthyPnHex, healthyPnId.hexHash, RelaisCryptoPrimitives.toHexLower(healthyPnId.publicKey), "OtherPN", "lxmf.propagation", 2, wireNode.id, 3_000L),
            )
            t.pathTable.updatePath(deadPnDest, null, 1, wireNode.id)

            node.engine.setPropagationConfig("manual", deadPnHex)
            assertEquals("manual", node.idDao.getSetting("propagation_mode"))
            assertEquals(deadPnHex, node.idDao.getSetting("selected_propagation_node"))
            assertNotNull(t.pathTable.recallIdentity(deadPnDest))

            repeat(3) {
                node.engine.syncPropagationNow()
                assertEquals(deadPnHex, node.engine.activePropagationHex())
            }
        } finally {
            relayTransport.shutdown()
            node.engine.shutdown()
            node.db.close()
        }
    }

    @Test
    fun sharedPropagationPaneSupportsAutoManualHashEntryAndRelayList() {
        val configs = mutableListOf<Pair<String, String>>()
        var syncClicks = 0
        val relay1 = "aa".repeat(16)
        val relay2 = "bb".repeat(16)
        val manualTyped = "cc".repeat(16)

        DesktopComposeUiTest(width = 760, height = 1280, density = Density(2f)).runTest {
            setContent {
                var modeState by remember { mutableStateOf("manual") }
                var manualState by remember { mutableStateOf(relay1) }
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedPropagationPane(
                            mode = modeState,
                            manualNodeHex = manualState,
                            runtime = SharedRuntimeSnapshot(
                                activePropagationNodeHex = manualState,
                                lastSyncSummary = "Synced 0 msgs",
                            ),
                            announces = listOf(
                                SharedAnnounce(relay1, "id1", "pk1", "SAKEMAER", "lxmf.propagation", 1, "tcp_1", 2_000L),
                                SharedAnnounce(relay2, "id2", "pk2", "PublicRelay", "lxmf.propagation", 2, "tcp_2", 1_000L),
                            ),
                            onSetPropagationConfig = { m, h ->
                                configs += m to h
                                modeState = m
                                if (h.length == 32) manualState = h
                            },
                            onSyncPropagationNow = { syncClicks++ },
                            onCopyText = {},
                            onBack = {},
                        )
                    }
                }
            }
            waitForIdle()
            onNodeWithText("Automatic (closest announce)").performClick()
            waitForIdle()
            onNodeWithText("Manual node").performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextReplacement(manualTyped)
            waitForIdle()
            onNodeWithText("Apply").performClick()
            waitForIdle()
            onNodeWithText("PublicRelay").performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Sync now").performClick()
            waitForIdle()

            assertTrue("configs=$configs", configs.any { it.first == "auto" })
            assertTrue("configs=$configs", configs.any { it == ("manual" to manualTyped) })
            assertTrue("configs=$configs", configs.any { it == ("manual" to relay2) })
            assertEquals(1, syncClicks)
        }
    }
}
