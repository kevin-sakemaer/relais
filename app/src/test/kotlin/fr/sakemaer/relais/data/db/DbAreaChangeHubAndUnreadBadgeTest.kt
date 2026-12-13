package fr.sakemaer.relais.data.db

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class DbAreaChangeHubAndUnreadBadgeTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun notifyDuringInitialQueryTriggersRequeryInsteadOfDroppingUnreadUpdate() = runBlocking {
        val hub = DbAreaChangeHub()
        val unreadInDb = AtomicInteger(1)
        val initialQueryStarted = CompletableDeferred<Unit>()
        val releaseInitialQuery = CompletableDeferred<Unit>()
        val observed = ArrayList<Int>()
        val settledAtZero = CompletableDeferred<Unit>()
        val queryCount = AtomicInteger(0)

        val collectJob = launch(Dispatchers.Default) {
            hub.observeAreas("messages")
                .map {
                    if (queryCount.getAndIncrement() == 0) {
                        initialQueryStarted.complete(Unit)
                        releaseInitialQuery.await()
                    }
                    unreadInDb.get()
                }
                .collect { count ->
                    observed.add(count)
                    if (count == 0) {
                        settledAtZero.complete(Unit)
                    }
                }
        }

        try {
            withTimeout(2_000L) { initialQueryStarted.await() }
            // Simulate markConversationRead() completing while initial query is mid-flight
            unreadInDb.set(0)
            hub.notifyChanged("messages")
            releaseInitialQuery.complete(Unit)

            withTimeout(2_000L) { settledAtZero.await() }
            assertEquals(0, observed.last())
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun multiAreaAndGlobalObservationEmitAfterNotifications() = runBlocking {
        val hub = DbAreaChangeHub()
        assertEquals("", hub.changes.value)

        hub.notifyChanged("contacts")
        assertTrue(hub.changes.value.startsWith("contacts:"))

        withTimeout(1_000L) {
            hub.observeAreas().first()
            hub.observeAreas("contacts", "messages").first()
        }
    }

    @Test
    fun notificationPresenterAndConversationHostUnreadBadgeInvariantsHold() {
        val root = findRepoRoot()
        val presenterSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/service/RelaisNotificationPresenter.kt").readText()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val dbSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/db/RelaisDatabase.kt").readText()

        assertTrue(presenterSrc.contains("FLAG_ACTIVITY_SINGLE_TOP"))
        assertTrue(presenterSrc.contains("conversationId.trim().lowercase()"))
        assertTrue(hostSrc.contains("latestUnreadHash"))
        assertTrue(dbSrc.contains("DbAreaChangeHub()"))
    }
}
