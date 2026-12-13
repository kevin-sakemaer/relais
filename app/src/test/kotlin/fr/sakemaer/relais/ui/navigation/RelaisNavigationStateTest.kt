package fr.sakemaer.relais.ui.navigation

import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisNavigationStateTest {

    @Test
    fun defaultStateCannotNavigateBackAndStaysImmutable() {
        val root = RelaisNavState()
        assertFalse(root.canNavigateBack)
        assertEquals(root, root.navigateBack())
    }

    @Test
    fun advancedSettingsOverlayUnwindsStepByStep() {
        val start = RelaisNavState(
            activeConversation = ActiveConversation("peer1", isGroup = false),
            overlay = RelaisOverlayDestination.Advanced(AdvancedSubRoute.NOMADNET),
        )
        assertTrue(start.canNavigateBack)

        val toHub = start.navigateBack()
        assertEquals(RelaisOverlayDestination.Advanced(AdvancedSubRoute.HUB), toHub.overlay)

        val toSettingsMain = toHub.navigateBack()
        assertEquals(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN), toSettingsMain.overlay)

        val toConv = toSettingsMain.navigateBack()
        assertEquals(RelaisOverlayDestination.None, toConv.overlay)
        assertEquals(ActiveConversation("peer1", false), toConv.activeConversation)

        val toRoot = toConv.navigateBack()
        assertNull(toRoot.activeConversation)
        assertFalse(toRoot.canNavigateBack)
    }

    @Test
    fun settingsSubRouteAndSharedMediaBackTransitionsRespectHierarchy() {
        val sub = RelaisNavState(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.PRIVACY))
        assertEquals(RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN), sub.navigateBack().overlay)
        assertEquals(RelaisOverlayDestination.None, sub.navigateBack().navigateBack().overlay)

        val peerMedia = RelaisNavState(
            overlay = RelaisOverlayDestination.SharedMedia(targetId = "peer42", isSelfNote = false),
        )
        assertEquals(RelaisOverlayDestination.ContactProfile("peer42"), peerMedia.navigateBack().overlay)
        assertEquals(RelaisOverlayDestination.None, peerMedia.navigateBack().navigateBack().overlay)

        val selfMedia = RelaisNavState(
            overlay = RelaisOverlayDestination.SharedMedia(targetId = "relais_self_notes", isSelfNote = true),
        )
        assertEquals(RelaisOverlayDestination.None, selfMedia.navigateBack().overlay)
    }

    @Test
    fun openHeaderInfoAndConversationClearOverlayAndSearch() {
        val base = RelaisNavState(
            selectedTab = RelaisMainTab.CALLS,
            showSearch = true,
            overlay = RelaisOverlayDestination.Requests,
        )
        val opened = base.openConversation("grp99", isGroup = true)
        assertEquals(ActiveConversation("grp99", true), opened.activeConversation)
        assertEquals(RelaisOverlayDestination.None, opened.overlay)
        assertFalse(opened.showSearch)

        assertEquals(
            RelaisOverlayDestination.GroupInfo("grp99"),
            opened.openHeaderInfo("grp99", isGroup = true, isSelfNote = false).overlay,
        )
        assertEquals(
            RelaisOverlayDestination.SharedMedia("relais_self_notes", isSelfNote = true),
            opened.openHeaderInfo("relais_self_notes", isGroup = false, isSelfNote = true).overlay,
        )
        assertEquals(
            RelaisOverlayDestination.ContactProfile("peer77"),
            opened.openHeaderInfo("peer77", isGroup = false, isSelfNote = false).overlay,
        )

        val searchOnly = RelaisNavState(selectedTab = RelaisMainTab.CALLS, showSearch = true)
        val clearedSearch = searchOnly.navigateBack()
        assertFalse(clearedSearch.showSearch)
        assertEquals(RelaisMainTab.CALLS, clearedSearch.selectedTab)
        val backHome = clearedSearch.navigateBack()
        assertEquals(RelaisMainTab.MESSAGES, backHome.selectedTab)
        assertEquals(RelaisOverlayDestination.None, opened.openOverlay(RelaisOverlayDestination.ArchivedChats).closeOverlay().overlay)
    }

    @Test
    fun transitionPolicyClassifiesForwardBackModalAndDepthCleanly() {
        val home = RelaisNavTransitionPolicy.routeOf(RelaisNavState())
        val search = RelaisNavTransitionPolicy.routeOf(RelaisNavState(showSearch = true))
        val conv = RelaisNavTransitionPolicy.routeOf(RelaisNavState(activeConversation = ActiveConversation("p1", false)))
        val profile = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.ContactProfile("p1")))
        val groupInfo = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.GroupInfo("g1")))
        val media = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.SharedMedia("p1", isSelfNote = false)))
        val selfMedia = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.SharedMedia("s", isSelfNote = true)))
        val settingsMain = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN)))
        val settingsPriv = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.PRIVACY)))
        val advHub = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.Advanced(AdvancedSubRoute.HUB)))
        val advNomad = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.Advanced(AdvancedSubRoute.NOMADNET)))
        val qrModal = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.Qr(0)))
        val pickerModal = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.ContactsPicker(false)))
        val groupModal = RelaisNavTransitionPolicy.routeOf(RelaisNavState(overlay = RelaisOverlayDestination.CreateGroup))

        assertEquals(0, RelaisNavTransitionPolicy.screenDepth(home))
        assertEquals(1, RelaisNavTransitionPolicy.screenDepth(search))
        assertEquals(1, RelaisNavTransitionPolicy.screenDepth(conv))
        assertEquals(1, RelaisNavTransitionPolicy.screenDepth(settingsMain))
        assertEquals(2, RelaisNavTransitionPolicy.screenDepth(profile))
        assertEquals(2, RelaisNavTransitionPolicy.screenDepth(groupInfo))
        assertEquals(2, RelaisNavTransitionPolicy.screenDepth(selfMedia))
        assertEquals(2, RelaisNavTransitionPolicy.screenDepth(settingsPriv))
        assertEquals(2, RelaisNavTransitionPolicy.screenDepth(advHub))
        assertEquals(3, RelaisNavTransitionPolicy.screenDepth(media))
        assertEquals(3, RelaisNavTransitionPolicy.screenDepth(advNomad))

        assertEquals(NavTransitionStyle.NONE, RelaisNavTransitionPolicy.classifyRouteTransition(home, home))
        assertEquals(NavTransitionStyle.FORWARD, RelaisNavTransitionPolicy.classifyRouteTransition(home, conv))
        assertEquals(NavTransitionStyle.FORWARD, RelaisNavTransitionPolicy.classifyRouteTransition(conv, profile))
        assertEquals(NavTransitionStyle.FORWARD, RelaisNavTransitionPolicy.classifyRouteTransition(profile, media))
        assertEquals(NavTransitionStyle.BACK, RelaisNavTransitionPolicy.classifyRouteTransition(media, profile))
        assertEquals(NavTransitionStyle.BACK, RelaisNavTransitionPolicy.classifyRouteTransition(profile, conv))
        assertEquals(NavTransitionStyle.BACK, RelaisNavTransitionPolicy.classifyRouteTransition(conv, home))
        assertEquals(NavTransitionStyle.FORWARD, RelaisNavTransitionPolicy.classifyRouteTransition(settingsPriv, advHub))
        assertEquals(NavTransitionStyle.FORWARD, RelaisNavTransitionPolicy.classifyRouteTransition(advHub, advNomad))

        assertEquals(NavTransitionStyle.MODAL_OPEN, RelaisNavTransitionPolicy.classifyRouteTransition(home, qrModal))
        assertEquals(NavTransitionStyle.MODAL_OPEN, RelaisNavTransitionPolicy.classifyRouteTransition(home, pickerModal))
        assertEquals(NavTransitionStyle.MODAL_OPEN, RelaisNavTransitionPolicy.classifyRouteTransition(home, groupModal))
        assertEquals(NavTransitionStyle.MODAL_CLOSE, RelaisNavTransitionPolicy.classifyRouteTransition(qrModal, home))
    }

    @Test
    fun predictiveBackVisualsFollowSmoothBoundsAndSwipeDirection() {
        val atZero = RelaisNavTransitionPolicy.computePredictiveBackVisuals(-0.2f, swipeFromRightEdge = false)
        assertEquals(1f, atZero.topScale, 0.001f)
        assertEquals(0f, atZero.topCornerRadiusDp, 0.001f)
        assertEquals(0f, atZero.topTranslationXFraction, 0.001f)
        assertEquals(0.96f, atZero.underScale, 0.001f)
        assertEquals(0.18f, atZero.underScrimAlpha, 0.001f)

        val midLeft = RelaisNavTransitionPolicy.computePredictiveBackVisuals(0.5f, swipeFromRightEdge = false)
        assertTrue(midLeft.topScale < 1f && midLeft.topScale > 0.88f)
        assertTrue(midLeft.topTranslationXFraction > 0f)
        assertTrue(midLeft.topCornerRadiusDp > 0f)

        val fullRight = RelaisNavTransitionPolicy.computePredictiveBackVisuals(1.4f, swipeFromRightEdge = true)
        assertEquals(0.88f, fullRight.topScale, 0.001f)
        assertEquals(28f, fullRight.topCornerRadiusDp, 0.001f)
        assertEquals(-0.06f, fullRight.topTranslationXFraction, 0.001f)
        assertEquals(1f, fullRight.underScale, 0.001f)
        assertEquals(0f, fullRight.underScrimAlpha, 0.001f)
    }

    @Test
    fun manifestPredictiveBackHeroAndLightboxWiringInvariants() {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        val root = dir ?: error("Unable to locate repo root")
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        val host = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/navigation/RelaisPredictiveBackHost.kt").readText()
        val rootApp = File(root, "app/src/main/kotlin/fr/sakemaer/relais/ui/RelaisRootApp.kt").readText()
        val chatsList = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ChatsListScreen.kt").readText()
        val convScreen = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/ConversationScreen.kt").readText()
        val profile = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/contacts/presentation/ContactProfileScreen.kt").readText()
        val groupInfo = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/groups/presentation/GroupInfoScreen.kt").readText()
        val lightbox = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/ImageLightboxDialog.kt").readText()
        val mediaContent = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/messaging/presentation/MessageMediaContent.kt").readText()
        val sharedMedia = File(root, "app/src/main/kotlin/fr/sakemaer/relais/features/media/presentation/SharedMediaScreen.kt").readText()

        assertTrue(manifest.contains("android:enableOnBackInvokedCallback=\"true\""))
        assertTrue(host.contains("PredictiveBackHandler"))
        assertTrue(host.contains("SharedTransitionLayout"))
        assertTrue(host.contains("AnimatedContent"))
        assertTrue(rootApp.contains("RelaisPredictiveBackHost"))

        for (src in listOf(chatsList, convScreen, profile, groupInfo)) {
            assertTrue(src.contains("relaisSharedAvatar("))
            assertTrue(src.contains("relaisSharedTitle("))
        }

        assertTrue(lightbox.contains("RelaisImageLightboxHost"))
        assertTrue(lightbox.contains("RelaisHeroImageThumbnail"))
        assertTrue(lightbox.contains("PredictiveBackHandler"))
        assertTrue(convScreen.contains("RelaisImageLightboxHost"))
        assertTrue(sharedMedia.contains("RelaisImageLightboxHost"))
        assertTrue(mediaContent.contains("RelaisHeroImageThumbnail"))
    }
}
