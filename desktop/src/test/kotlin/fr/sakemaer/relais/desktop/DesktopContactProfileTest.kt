package fr.sakemaer.relais.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopContactProfileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedContact
import fr.sakemaer.relais.shared.core.SharedDeliveryState
import fr.sakemaer.relais.shared.core.SharedMessage
import fr.sakemaer.relais.shared.core.SharedMessageKind
import fr.sakemaer.relais.shared.ui.screens.SharedContactProfilePane
import fr.sakemaer.relais.shared.ui.theme.RelaisSharedTheme
import fr.sakemaer.relais.shared.ui.theme.SharedThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalTestApi::class)
class DesktopContactProfileTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun contactProfileShowsCopiableAddressUnderNameAndRemovesVerifySecurityCode() {
        val dest = "11".repeat(16)
        var copyCount = 0

        DesktopComposeUiTest(width = 760, height = 960, density = Density(2f)).runTest {
            val alice = SharedContact(
                destHash = dest,
                displayName = "Alice",
                announcedName = "Alice",
                customName = "",
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.LIGHT, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedContactProfilePane(
                            contact = alice,
                            trustedContacts = listOf(alice),
                            useTrailingCloseButton = true,
                            onRename = {},
                            onCopyHash = { copyCount++ },
                            onSeeTelemetry = {},
                            onOpenSharedMedia = {},
                            onBlockContact = {},
                            onDeleteContact = {},
                            onClose = {},
                        )
                    }
                }
            }
            waitForIdle()

            val nameBounds = onNodeWithText("Alice").getUnclippedBoundsInRoot()
            val addressBounds = onNodeWithText(dest).getUnclippedBoundsInRoot()
            val telemetryBounds = onNodeWithText("Telemetry").getUnclippedBoundsInRoot()

            assertTrue("Address must sit directly under contact name", addressBounds.top >= nameBounds.bottom)
            assertTrue("Address must sit above Telemetry quick-action button", addressBounds.bottom <= telemetryBounds.top)
            onNodeWithText("Call").assertDoesNotExist()
            onNodeWithText("Published name: Alice").assertDoesNotExist()
            onNodeWithText("Verify security code").assertDoesNotExist()

            onNodeWithText(dest).performClick()
            assertEquals(1, copyCount)
        }
    }

    @Test
    fun contactProfileShowsAddressUnderPublishedNameAndSharesCanonicalDialogsAndActions() {
        val aliceDest = "11".repeat(16)
        val bobDest = "22".repeat(16)
        var clearedCustomName = false
        var deleted = false
        var introduced: Pair<String, String>? = null
        var accepted = false

        DesktopComposeUiTest(width = 760, height = 960, density = Density(2f)).runTest {
            val alice = SharedContact(
                destHash = aliceDest,
                displayName = "Alice Bureau",
                announcedName = "Alice",
                customName = "Alice Bureau",
                isTrusted = false,
            )
            val bob = SharedContact(
                destHash = bobDest,
                displayName = "Bob",
                announcedName = "Bob",
                isTrusted = true,
            )
            setContent {
                RelaisSharedTheme(themeMode = SharedThemeMode.DARK, languageTag = "en") {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        SharedContactProfilePane(
                            contact = alice,
                            trustedContacts = listOf(bob),
                            useTrailingCloseButton = true,
                            onRename = {},
                            onClearCustomName = { clearedCustomName = true },
                            onCopyHash = {},
                            onSeeTelemetry = {},
                            onOpenSharedMedia = {},
                            onIntroduceTo = { other, note -> introduced = other to note },
                            onBlockContact = {},
                            onDeleteContact = { deleted = true },
                            onClose = {},
                            sharedMediaCount = 3,
                            onAddToContacts = { accepted = true },
                        )
                    }
                }
            }
            waitForIdle()

            val nameBounds = onNodeWithText("Alice Bureau").getUnclippedBoundsInRoot()
            val publishedBounds = onNodeWithText("Published name: Alice").getUnclippedBoundsInRoot()
            val addressBounds = onNodeWithText(aliceDest).getUnclippedBoundsInRoot()
            val telemetryBounds = onNodeWithText("Telemetry").getUnclippedBoundsInRoot()

            assertTrue("Published name must sit under custom name", publishedBounds.top >= nameBounds.bottom)
            assertTrue("Address must sit directly under Published name", addressBounds.top >= publishedBounds.bottom)
            assertTrue("Address must sit above Telemetry quick-action button", addressBounds.bottom <= telemetryBounds.top)
            onNodeWithText("Call").assertDoesNotExist()
            onNodeWithText("3 items").assertExists()
            onNodeWithText("Verify security code").assertDoesNotExist()

            // TopAppBar Rename + Clear custom name
            onNodeWithContentDescription("Rename contact").performClick()
            waitForIdle()
            onNodeWithContentDescription("Clear").performClick()
            waitForIdle()
            onNodeWithText("Save").performClick()
            waitForIdle()
            assertTrue(clearedCustomName)

            // Introduce with note
            onNodeWithText("Introduce to…").performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Optional note (e.g. Meet my friend!)").performTextInput("Meet my friend")
            onNodeWithText("Bob").performClick()
            waitForIdle()
            onNodeWithText("Send").performClick()
            waitForIdle()
            assertEquals(bobDest to "Meet my friend", introduced)

            // Add to contacts when not trusted
            onNodeWithText("Add to contacts").performScrollTo().performClick()
            waitForIdle()
            assertTrue(accepted)

            // Delete requires confirmation dialog before deleting
            onNodeWithText("Delete").performScrollTo().performClick()
            waitForIdle()
            assertTrue(!deleted)
            onNodeWithText("Remove this contact and delete local messages?").assertExists()
            onAllNodesWithText("Delete").onLast().performClick()
            waitForIdle()
            assertTrue(deleted)
        }
    }

    @Test
    fun desktopDaoPreservesAnnouncedNameAcrossRenameAndCountsSharedMedia() {
        val dirs = DesktopOsPaths.resolveAppDirs(overrideDir = tempFolder.root.path, osName = "Linux")
        val secrets = DesktopSecretStore(dirs, useOsBackend = false)
        val vault = DesktopVault(dirs, secrets)
        val db = DesktopDatabase(dirs)
        try {
            val contactsDao = DesktopContactsGroupsDao(db, vault)
            val msgsDao = DesktopMessagesDao(db, vault, contactsDao)
            val dest = "11".repeat(16)

            contactsDao.upsertContact(dest, "Alice", "22".repeat(16), "33".repeat(64), "TRUSTED")
            contactsDao.renameContact(dest, "Alice Bureau")

            val renamed = contactsDao.getContact(dest)!!
            assertEquals("Alice Bureau", renamed.displayName)
            assertEquals("Alice", renamed.announcedName)
            assertEquals("Alice Bureau", renamed.customName)

            // Inbound announce updates announcedName while keeping customName intact
            contactsDao.upsertContact(dest, "Alice v2", "22".repeat(16), "33".repeat(64), "TRUSTED")
            val updated = contactsDao.getContact(dest)!!
            assertEquals("Alice Bureau", updated.displayName)
            assertEquals("Alice v2", updated.announcedName)
            assertEquals("Alice Bureau", updated.customName)

            // Clearing custom name restores published/announced name
            contactsDao.renameContact(dest, "")
            val cleared = contactsDao.getContact(dest)!!
            assertEquals("Alice v2", cleared.displayName)
            assertEquals("Alice v2", cleared.announcedName)
            assertEquals("", cleared.customName)

            val baseMsg = SharedMessage(
                messageHash = "m0",
                conversationId = dest,
                isGroup = false,
                senderDestHash = dest,
                outgoing = false,
                body = "hi",
                kind = SharedMessageKind.TEXT,
                deliveryState = SharedDeliveryState.DELIVERED,
                timestampMs = 1_000L,
            )
            msgsDao.upsertMessage(baseMsg.copy(messageHash = "m_text", kind = SharedMessageKind.TEXT))
            msgsDao.upsertMessage(baseMsg.copy(messageHash = "m_img", kind = SharedMessageKind.IMAGE))
            msgsDao.upsertMessage(baseMsg.copy(messageHash = "m_vid", kind = SharedMessageKind.VIDEO))
            msgsDao.upsertMessage(baseMsg.copy(messageHash = "m_file", kind = SharedMessageKind.FILE))
            assertEquals(3, msgsDao.countSharedMedia(dest))

            val meta = DesktopContactProfileHelper.loadContactProfileMeta(
                destHash = dest,
                contactsDao = contactsDao,
                messagesDao = msgsDao,
                announces = listOf(SharedAnnounce(dest, "22".repeat(16), "33".repeat(64), "Alice Live", "lxmf.delivery", 1, "tcp", 2_000L)),
            )
            assertEquals(3, meta.sharedMediaCount)
            assertEquals("Alice Live", meta.latestAnnouncedName)
        } finally {
            db.close()
        }
    }
}
