package fr.sakemaer.relais.desktop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.engine.DesktopMediaSendHelper
import fr.sakemaer.relais.desktop.engine.DesktopRouteTracker
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.media.domain.MediaQualityTier
import fr.sakemaer.relais.features.media.domain.MediaResolutionReason
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.RnsInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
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
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class DesktopLinkProbeBeforeMediaTest {

    private class MemoryTcpInterface(override val id: String) : RnsInterface {
        override val name: String = id
        override val kind: RnsInterface.Kind = RnsInterface.Kind.TCP_CLIENT
        override val bitrateBps: Long = 10_000_000L
        var peer: MemoryTcpInterface? = null
        private val online = AtomicBoolean(true)
        override val isOnline: Boolean get() = online.get()
        override val txBytes: Long get() = 0L
        override val rxBytes: Long get() = 0L
        private val flow = MutableSharedFlow<ByteArray>(extraBufferCapacity = 256)
        override val incomingFrames: Flow<ByteArray> = flow.asSharedFlow()
        override suspend fun start() = Unit
        override suspend fun stop() { online.set(false) }
        override suspend fun sendFrame(frame: ByteArray): Boolean = online.get() && peer?.flow?.tryEmit(frame) == true
    }

    @Test
    fun coldTcpRouteUpgradesTo4kBeforeVeryFirstMediaTransfer() = runBlocking {
        val tmp = Files.createTempDirectory("relais-desktop-probe").toFile()
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tmp.path, osName = "Linux")
        val db = DesktopDatabase(dirs)
        val vault = DesktopVault(dirs, DesktopSecretStore(dirs, useOsBackend = false))
        val idDao = DesktopIdentityNetworkDao(db, vault)
        val contactsDao = DesktopContactsGroupsDao(db, vault)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val cA = MemoryTcpInterface("tcp_a")
        val cB = MemoryTcpInterface("tcp_b")
        cA.peer = cB; cB.peer = cA
        val alice = idDao.resolveOrCreateIdentity("Alice", onboardingDone = true)
        val bob = RnsIdentity.generate()
        val tA = RnsTransport(scope = scope, stampConfig = RnsStampConfig.DISABLED, localTransportIdHash = alice.identityHash).apply { registerInterface(cA) }
        val tB = RnsTransport(scope = scope, stampConfig = RnsStampConfig.DISABLED, localTransportIdHash = bob.identityHash).apply { registerInterface(cB) }
        val rA = LxmfRouter(tA, alice, "Alice").apply { spoolDir = File(tmp, "ra").apply { mkdirs() }; start() }
        val rB = LxmfRouter(tB, bob, "Bob").apply { spoolDir = File(tmp, "rb").apply { mkdirs() }; start() }

        val bobDest = RnsDestination.destinationHash(bob, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        val bobHex = RelaisCryptoPrimitives.toHexLower(bobDest)
        val aliceHex = RelaisCryptoPrimitives.toHexLower(rA.deliveryDestHash)
        contactsDao.upsertContact(bobHex, "Bob", bob.hexHash, RelaisCryptoPrimitives.toHexLower(bob.publicKey), "TRUSTED")

        try {
            val waitBob = async(start = CoroutineStart.UNDISPATCHED) { tA.announces.first() }
            rB.announce()
            withTimeout(3_000L) { waitBob.await() }

            val tracker = DesktopRouteTracker()
            val ifaces = idDao.getInterfaces().map { it.copy(isOnline = it.type == "TCP_CLIENT") }
            val coldRoute = tracker.resolvePeerRoute(bobHex, tA, idDao)
            val coldProfile = DesktopMediaSendHelper.resolveEffectiveProfile(bobHex, false, coldRoute, ifaces, idDao, tA)
            assertEquals(MediaQualityTier.HD_1080P, coldProfile.tier)
            assertEquals(MediaResolutionReason.AUTO_TCP_COLD_DEFAULT, coldProfile.resolutionReason)

            // Probe right before sending the first photo/video: immediately unlocks 4K & records responder metrics
            tracker.ensurePeerLinkMetricsBeforeMedia(bobHex, false, tA, contactsDao, idDao, alice, timeoutMs = 4_000L)
            val probedProfile = DesktopMediaSendHelper.resolveEffectiveProfile(bobHex, false, coldRoute, ifaces, idDao, tA)
            assertEquals(MediaQualityTier.ULTRA_4K, probedProfile.tier)
            assertEquals(MediaResolutionReason.AUTO_TCP_FAST_LINK, probedProfile.resolutionReason)
            assertNotNull(probedProfile.observedMtu)
            withTimeout(3_000L) {
                while (tB.linkMetrics.get(aliceHex) == null) delay(20)
            }
            assertNotNull(tB.linkMetrics.get(aliceHex))
        } finally {
            rA.stop(); rB.stop()
            tA.shutdown(); tB.shutdown()
            scope.cancel()
            runCatching { db.close() }
            tmp.deleteRecursively()
        }
    }
}
