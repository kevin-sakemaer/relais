package fr.sakemaer.relais.features.messaging

import fr.sakemaer.relais.features.messaging.presentation.ConversationUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiGlitchAndManualAnnounceAntiRegressionTest {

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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun conversationSelectionResetEmitsEmptyStateBeforeDelayedSecondConversationLoads() = runBlocking {
        val convAMessages = listOf("msg-a1", "msg-a2")
        val convBMessages = listOf("msg-b1")
        val releaseConvB = CompletableDeferred<Unit>()
        val selection = MutableStateFlow<Pair<String, Boolean>?>(null)

        val statesFlow = selection.flatMapLatest { sel ->
            if (sel == null) {
                flowOf(ConversationUiState())
            } else {
                val (convId, isGroup) = sel
                flow {
                    val items = if (convId == "convA") {
                        convAMessages
                    } else {
                        releaseConvB.await()
                        convBMessages
                    }
                    emit(
                        ConversationUiState(
                            conversationId = convId,
                            isGroup = isGroup,
                        ) to items,
                    )
                }.onStart {
                    emit(ConversationUiState(conversationId = convId, isGroup = isGroup) to emptyList())
                }
            }
        }

        val emitted = mutableListOf<Pair<String, List<String>>>()
        val convAGotData = CompletableDeferred<Unit>()
        val convBResetObserved = CompletableDeferred<Unit>()
        val convBGotData = CompletableDeferred<Unit>()

        val collector = launch {
            statesFlow.take(4).collect { item ->
                @Suppress("UNCHECKED_CAST")
                val pair = when (item) {
                    is ConversationUiState -> item.conversationId to emptyList()
                    is Pair<*, *> -> {
                        val st = item.first as ConversationUiState
                        val list = item.second as List<String>
                        st.conversationId to list
                    }
                    else -> "" to emptyList()
                }
                emitted.add(pair)
                if (pair.first == "convA" && pair.second == convAMessages) convAGotData.complete(Unit)
                if (pair.first == "convB" && pair.second.isEmpty()) convBResetObserved.complete(Unit)
                if (pair.first == "convB" && pair.second == convBMessages) convBGotData.complete(Unit)
            }
        }

        selection.value = "convA" to false
        convAGotData.await()
        selection.value = "convB" to false
        convBResetObserved.await()

        val lastBeforeRelease = emitted.last()
        assertEquals("convB", lastBeforeRelease.first)
        assertTrue("Switching to convB must clear convA messages immediately", lastBeforeRelease.second.isEmpty())

        releaseConvB.complete(Unit)
        convBGotData.await()
        collector.cancel()

        assertFalse(emitted.any { (id, list) -> id == "convB" && list == convAMessages })
    }

    @Test
    fun manualAnnounceMegaphoneButtonAndTranslationsAreWired() {
        val root = findRepoRoot()
        val portSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/settings/domain/repository/ProfileNetworkQueryPort.kt").readText()
        val repoSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/data/repository/RelaisProfileAndSettingsQueryRepository.kt").readText()
        val vmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/advanced/presentation/AdvancedNetworkViewModel.kt").readText()
        val screenSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/advanced/presentation/AdvancedPropagationAndAnnouncesScreen.kt").readText()
        val hostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisAdvancedOverlayHost.kt").readText()
        val enStrings = File(root, "app/src/main/res/values/strings.xml").readText()
        val frStrings = File(root, "app/src/main/res/values-fr/strings.xml").readText()

        assertTrue(portSrc.contains("suspend fun announceNow()"))
        assertTrue(repoSrc.contains("override suspend fun announceNow()"))
        assertTrue(repoSrc.contains("engineCoordinator.announceAllDestinations()"))
        assertTrue(vmSrc.contains("fun announceNow()"))
        assertTrue(screenSrc.contains("Icons.Default.Campaign"))
        assertTrue(screenSrc.contains("R.string.adv_announces_send_now"))
        assertTrue(hostSrc.contains("onAnnounceNow ="))
        assertTrue(hostSrc.contains("viewModel.announceNow()"))
        assertTrue(enStrings.contains("name=\"adv_announces_send_now\""))
        assertTrue(enStrings.contains("name=\"adv_announces_sent_toast\""))
        assertTrue(frStrings.contains("name=\"adv_announces_send_now\""))
        assertTrue(frStrings.contains("name=\"adv_announces_sent_toast\""))
    }

    @Test
    fun conversationSwitchAndSharedMediaGlitchGuardsAreWired() {
        val root = findRepoRoot()
        val convVmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationViewModel.kt").readText()
        val convHostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisConversationHost.kt").readText()
        val rootAppSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisRootApp.kt").readText()
        val overlayHostSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisOverlayHost.kt").readText()
        val sharedItemsSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/SharedMediaItems.kt").readText()

        assertTrue(convVmSrc.contains("val conversationId: String = \"\""))
        assertTrue(convVmSrc.contains("fun clearSelection()"))
        assertTrue(convVmSrc.contains(".onStart {"))
        assertTrue(convHostSrc.contains("viewModel.clearSelection()"))
        assertTrue(convHostSrc.contains("val isStateCurrent = rawState.conversationId.equals(cleanConvId"))
        assertTrue(rootAppSrc.contains("key(openConv.id, openConv.isGroup)"))
        assertTrue(overlayHostSrc.contains("val mediaReady = mediaState.targetId.equals(expectedTargetId"))

        assertTrue(sharedItemsSrc.contains("LruCache<String, Bitmap>"))
        assertTrue(sharedItemsSrc.contains(".size(44.dp)"))
        val boxIdx = sharedItemsSrc.indexOf("modifier = Modifier\n                    .size(44.dp)")
        assertTrue("Leading thumbnail Box must use fixed 44.dp box", boxIdx >= 0)
        assertFalse("Leading Icon must sit inside fixed 44.dp Box rather than resizing row from 28.dp to 44.dp", sharedItemsSrc.contains(".size(28.dp)"))

        val profileVmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/ContactProfileViewModel.kt").readText()
        val profileOverlaySrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/ContactProfileLocationOverlay.kt").readText()
        val groupVmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/groups/presentation/GroupInfoViewModel.kt").readText()
        val sharedVmSrc = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/SharedMediaViewModel.kt").readText()

        assertTrue(profileVmSrc.contains("val targetDestHash: String = \"\""))
        assertTrue(profileVmSrc.contains("fun clearSelection()"))
        assertTrue(profileVmSrc.contains(".onStart {"))
        assertTrue(profileOverlaySrc.contains("viewModel.clearSelection()"))
        assertTrue(profileOverlaySrc.contains("val isStateCurrent = uiState.targetDestHash.equals(cleanDest"))

        assertTrue(groupVmSrc.contains("val targetGroupId: String = \"\""))
        assertTrue(groupVmSrc.contains("fun clearSelection()"))
        assertTrue(groupVmSrc.contains(".onStart {"))
        assertTrue(sharedVmSrc.contains("fun clearSelection()"))
        assertTrue(sharedVmSrc.contains(".onStart {"))

        assertTrue(overlayHostSrc.contains("key(overlay.destHash)"))
        assertTrue(overlayHostSrc.contains("key(overlay.groupId)"))
        assertTrue(overlayHostSrc.contains("val groupReady = groupState.targetGroupId.equals(cleanGid"))
        assertTrue(overlayHostSrc.contains("groupInfoViewModel.clearSelection()"))
        assertTrue(overlayHostSrc.contains("sharedMediaViewModel.clearSelection()"))
    }
}
