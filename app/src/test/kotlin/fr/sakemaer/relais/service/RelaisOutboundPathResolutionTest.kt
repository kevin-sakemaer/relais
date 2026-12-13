package fr.sakemaer.relais.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisOutboundPathResolutionTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun resolveKnownPublicKeyHexPrefersContactThenAnnounce() {
        val pk1 = "a".repeat(128)
        val pk2 = "b".repeat(128)
        assertEquals(pk1, resolveKnownPublicKeyHex(pk1, pk2))
        assertEquals(pk2, resolveKnownPublicKeyHex("", pk2))
        assertEquals(pk2, resolveKnownPublicKeyHex("short", pk2))
        assertNull(resolveKnownPublicKeyHex("", "short"))
    }

    @Test
    fun awaitPathAndIdentityRequestsPathOnlyWhenMissing() = runBlocking {
        var requests = 0
        var pathKnown = false
        var idKnown = false

        awaitPathAndIdentity(
            hasPath = { pathKnown },
            hasIdentity = { idKnown },
            requestPath = {
                requests++
                pathKnown = true
                idKnown = true
            },
            timeoutMs = 500L,
            pollIntervalMs = 10L,
        )
        assertEquals(1, requests)

        // When both path and identity are already cached, no network request is sent
        awaitPathAndIdentity(
            hasPath = { true },
            hasIdentity = { true },
            requestPath = { requests++ },
            timeoutMs = 500L,
            pollIntervalMs = 10L,
        )
        assertEquals(1, requests)
    }

    @Test
    fun outboundDispatcherRequestsMissingPathBeforeSending() {
        val src = File(
            findRepoRoot(),
            "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundDispatcher.kt",
        ).readText()
        assertTrue("RelaisOutboundDispatcher must invoke transport.requestPath", src.contains("requestPath("))
    }

    @Test
    fun largeFileDispatchIsDeduplicatedErrorGuardedAndLargeHeapEnabled() {
        val root = findRepoRoot()
        val dispatcherSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisOutboundDispatcher.kt").readText()
        val coordinatorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeEngineCoordinator.kt").readText()
        val manifestSrc = File(root, "app/src/main/AndroidManifest.xml").readText()

        assertTrue("Dispatcher must deduplicate in-flight messages", dispatcherSrc.contains("inFlightMessages"))
        assertTrue("Dispatcher must rethrow CancellationException", dispatcherSrc.contains("catch (ce: CancellationException)"))
        assertTrue("Dispatcher must catch throwables and mark FAILED", dispatcherSrc.contains("DeliveryState.FAILED"))
        assertTrue("Node coordinator must attach CoroutineExceptionHandler", coordinatorSrc.contains("CoroutineExceptionHandler"))
        assertTrue("Manifest must enable android:largeHeap=\"true\"", manifestSrc.contains("android:largeHeap=\"true\""))
    }

    @Test
    fun lanPeerDiscoveryWiresImmediatePreferredInterfaceAnnounce() {
        val root = findRepoRoot()
        val driversSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisDriversManager.kt").readText()
        val coordinatorSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNodeEngineCoordinator.kt").readText()

        assertTrue(driversSrc.contains("onLanPeerDiscovered"))
        assertTrue(coordinatorSrc.contains("driversManager.onLanPeerDiscovered"))
        assertTrue(coordinatorSrc.contains("r.announce(preferredInterfaceId = ifaceId)"))
    }
}
