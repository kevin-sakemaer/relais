package fr.sakemaer.relais.ui.navigation

import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RelaisAdaptiveLayoutPolicyTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        return dir ?: error("Unable to locate repo root")
    }

    @Test
    fun windowModeBreakpointsClassifyPhoneTabletAndExpandedDesktop() {
        assertEquals(RelaisWindowMode.COMPACT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(411))
        assertEquals(RelaisWindowMode.COMPACT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(839))
        assertFalse(RelaisAdaptiveLayoutPolicy.isSplitLayout(RelaisWindowMode.COMPACT))

        assertEquals(RelaisWindowMode.MEDIUM_SPLIT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(840))
        assertEquals(RelaisWindowMode.MEDIUM_SPLIT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(1099))
        assertTrue(RelaisAdaptiveLayoutPolicy.isSplitLayout(RelaisWindowMode.MEDIUM_SPLIT))

        assertEquals(RelaisWindowMode.EXPANDED_SPLIT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(1100))
        assertEquals(RelaisWindowMode.EXPANDED_SPLIT, RelaisAdaptiveLayoutPolicy.resolveWindowMode(1440))
        assertTrue(RelaisAdaptiveLayoutPolicy.isSplitLayout(RelaisWindowMode.EXPANDED_SPLIT))
    }

    @Test
    fun splitDetailContentAndInspectorPlacementAdaptCleanly() {
        val convNav = RelaisNavState(activeConversation = ActiveConversation("alice", isGroup = false))
        val profileConvNav = convNav.copy(overlay = RelaisOverlayDestination.ContactProfile("alice"))
        val settingsNav = convNav.copy(overlay = RelaisOverlayDestination.Settings())
        val advNav = convNav.copy(overlay = RelaisOverlayDestination.Advanced(AdvancedSubRoute.HUB))
        val emptyNav = RelaisNavState()

        assertEquals(
            SplitDetailContent.EMPTY_PLACEHOLDER,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT, emptyNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        assertEquals(
            SplitDetailContent.CONVERSATION,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.MEDIUM_SPLIT, convNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        // Expanded split keeps conversation visible while inspector opens on the right
        assertEquals(
            SplitDetailContent.CONVERSATION,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT, profileConvNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        assertTrue(
            RelaisAdaptiveLayoutPolicy.showInspectorBesideConversation(
                RelaisWindowMode.EXPANDED_SPLIT, profileConvNav.overlay, hasActiveConversation = true,
            ),
        )
        // Medium split renders inspector in detail pane so conversation doesn't squeeze
        assertEquals(
            SplitDetailContent.INSPECTOR_ONLY,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.MEDIUM_SPLIT, profileConvNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        assertFalse(
            RelaisAdaptiveLayoutPolicy.showInspectorBesideConversation(
                RelaisWindowMode.MEDIUM_SPLIT, profileConvNav.overlay, hasActiveConversation = true,
            ),
        )
        // Global overlays take full detail pane on all split sizes
        assertEquals(
            SplitDetailContent.GLOBAL_OVERLAY,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT, settingsNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        assertEquals(
            SplitDetailContent.GLOBAL_OVERLAY,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT, advNav, LxstCallEngine.CallState.IDLE, showCallInDetail = false,
            ),
        )
        // Ongoing call prioritizes embedded call pane when showCallInDetail is true
        assertEquals(
            SplitDetailContent.ACTIVE_CALL,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT, convNav, LxstCallEngine.CallState.ACTIVE, showCallInDetail = true,
            ),
        )
        assertFalse(
            RelaisAdaptiveLayoutPolicy.shouldShowCompactReturnToCallBanner(
                LxstCallEngine.CallState.ACTIVE, SplitDetailContent.ACTIVE_CALL,
            ),
        )
        // When user switches back to conversation during an ongoing call, show return banner
        assertTrue(
            RelaisAdaptiveLayoutPolicy.shouldShowCompactReturnToCallBanner(
                LxstCallEngine.CallState.ACTIVE, SplitDetailContent.CONVERSATION,
            ),
        )
    }

    @Test
    fun toggleHeaderInfoAndSeparateCallActivityPolicy() {
        val convNav = RelaisNavState(activeConversation = ActiveConversation("alice", isGroup = false))
        val opened = RelaisAdaptiveLayoutPolicy.toggleHeaderInfo(
            convNav, "alice", isGroup = false, isSelfNote = false, mode = RelaisWindowMode.EXPANDED_SPLIT,
        )
        assertEquals(RelaisOverlayDestination.ContactProfile("alice"), opened.overlay)

        // Tapping Info again on Expanded closes side inspector
        val closed = RelaisAdaptiveLayoutPolicy.toggleHeaderInfo(
            opened, "alice", isGroup = false, isSelfNote = false, mode = RelaisWindowMode.EXPANDED_SPLIT,
        )
        assertEquals(RelaisOverlayDestination.None, closed.overlay)

        // Foreground split layout embeds call pane instead of launching separate activity
        assertFalse(RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(isSplitLayoutForeground = true, isAppInForeground = true))
        assertTrue(RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(isSplitLayoutForeground = true, isAppInForeground = false))
        assertTrue(RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity(isSplitLayoutForeground = false, isAppInForeground = true))
    }

    @Test
    fun splitLayoutWiringInvariantsHold() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val rootAppSrc = File(mainSrc, "ui/RelaisRootApp.kt").readText()
        val splitShellSrc = File(mainSrc, "ui/RelaisSplitShell.kt").readText()
        val splitRailSrc = File(mainSrc, "ui/RelaisSplitNavigationRail.kt").readText()
        val callPaneSrc = File(mainSrc, "features/calls/presentation/RelaisEmbeddedCallPane.kt").readText()
        val callCoordSrc = File(mainSrc, "features/calls/data/RelaisCallCoordinator.kt").readText()
        val chatsSrc = File(mainSrc, "features/messaging/presentation/ChatsListScreen.kt").readText()
        val convSrc = File(mainSrc, "features/messaging/presentation/ConversationScreen.kt").readText()

        assertTrue(rootAppSrc.contains("BoxWithConstraints"))
        assertTrue(rootAppSrc.contains("RelaisAdaptiveLayoutPolicy.resolveWindowMode"))
        assertTrue(rootAppSrc.contains("RelaisSplitShell("))
        assertTrue(rootAppSrc.contains("RelaisRuntimeState.isSplitLayoutActive"))

        assertTrue(splitShellSrc.contains("RelaisSplitNavigationRail("))
        assertTrue(splitShellSrc.contains("SplitMasterListPane("))
        assertTrue(splitShellSrc.contains("RelaisEmbeddedCallPane("))
        assertTrue(splitShellSrc.contains("ActiveCallReturnBanner("))
        assertTrue(splitShellSrc.contains("showBackButton = false"))

        val sharedChromeSrc = File(findRepoRoot(), "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/shell/SharedSplitChrome.kt").readText()
        assertTrue(splitRailSrc.contains("SharedSplitNavigationRail("))
        assertTrue(sharedChromeSrc.contains("NavigationRail("))
        assertTrue(sharedChromeSrc.contains("SharedMainTab.MESSAGES"))
        assertTrue(sharedChromeSrc.contains("SharedMainTab.CALLS"))

        assertTrue(callPaneSrc.contains("RelaisCallScreen("))
        assertTrue(callCoordSrc.contains("RelaisAdaptiveLayoutPolicy.shouldLaunchSeparateCallActivity"))
        assertTrue(chatsSrc.contains("selectedConversationId"))
        assertTrue(convSrc.contains("showBackButton"))
    }

    @Test
    fun onboardingCardModeAppliesOnlyOnWideScreensAndIsWiredInBothScreens() {
        assertFalse(RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard(411))
        assertFalse(RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard(599))
        assertTrue(RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard(600))
        assertTrue(RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard(1280))

        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val onboardSrc = File(mainSrc, "features/onboarding/presentation/OnboardingScreen.kt").readText()
        val permSrc = File(mainSrc, "features/onboarding/presentation/OnboardingPermissionScreen.kt").readText()

        assertTrue(onboardSrc.contains("RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard"))
        assertTrue(onboardSrc.contains("RelaisAdaptiveLayoutPolicy.ONBOARDING_CONTENT_MAX_WIDTH_DP"))
        assertTrue(permSrc.contains("RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard"))
        assertTrue(permSrc.contains("RelaisAdaptiveLayoutPolicy.ONBOARDING_CONTENT_MAX_WIDTH_DP"))
    }

    @Test
    fun rightSideInspectorUsesTrailingCloseButtonInExpandedSplit() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val splitShellSrc = File(mainSrc, "ui/RelaisSplitShell.kt").readText()
        val overlayHostSrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()
        val profileOverlaySrc = File(mainSrc, "ui/ContactProfileLocationOverlay.kt").readText()
        val sharedMediaSrc = File(mainSrc, "features/media/presentation/SharedMediaScreen.kt").readText()
        val contactProfileSrc = File(mainSrc, "features/contacts/presentation/ContactProfileScreen.kt").readText()
        val groupInfoSrc = File(mainSrc, "features/groups/presentation/GroupInfoScreen.kt").readText()

        assertTrue(splitShellSrc.contains("isSideInspectorPanel = asSideInspector"))
        assertTrue(splitShellSrc.contains("renderOverlayHost(false)"))
        assertTrue(splitShellSrc.contains("renderOverlayHost(true)"))
        assertTrue(overlayHostSrc.contains("isSideInspectorPanel: Boolean = false"))
        assertTrue(overlayHostSrc.contains("useTrailingCloseButton = isSideInspectorPanel && overlay.isSelfNote"))
        assertTrue(profileOverlaySrc.contains("useTrailingCloseButton = isSideInspectorPanel"))

        val sharedProfileSrc = File(
            findRepoRoot(),
            "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/screens/SharedContactProfileScreen.kt",
        ).readText()
        assertTrue(contactProfileSrc.contains("useTrailingCloseButton: Boolean = false"))
        assertTrue(contactProfileSrc.contains("SharedContactProfileScreen("))
        for (screenSrc in listOf(sharedMediaSrc, sharedProfileSrc, groupInfoSrc)) {
            assertTrue(screenSrc.contains("useTrailingCloseButton: Boolean = false"))
            assertTrue(screenSrc.contains("Icons.Default.Close"))
        }
    }

    @Test
    fun settingsTakesFullSplitWorkspaceWithRailOnlyAndHidesRootBack() {
        assertTrue(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Settings()))
        assertTrue(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Advanced()))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.None))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.ContactProfile("alice")))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.GroupInfo("g1")))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.SharedMedia("alice", false)))
        assertTrue(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Qr()))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.ContactsPicker()))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.Requests))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.ArchivedChats))
        assertFalse(RelaisAdaptiveLayoutPolicy.isFullWorkspaceOverlay(RelaisOverlayDestination.CreateGroup))

        val inSettings = RelaisNavState(
            selectedTab = RelaisMainTab.MESSAGES,
            activeConversation = ActiveConversation("alice", isGroup = false),
            overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN),
            showSearch = true,
        )
        val afterCallsClick = RelaisAdaptiveLayoutPolicy.selectSplitRailTab(inSettings, RelaisMainTab.CALLS)
        assertEquals(RelaisMainTab.CALLS, afterCallsClick.selectedTab)
        assertEquals(RelaisOverlayDestination.None, afterCallsClick.overlay)
        assertFalse(afterCallsClick.showSearch)

        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val splitShellSrc = File(mainSrc, "ui/RelaisSplitShell.kt").readText()
        val settingsSrc = File(mainSrc, "features/settings/presentation/SettingsScreen.kt").readText()
        assertTrue(splitShellSrc.contains("if (!showFullWorkspace)"))
        assertTrue(splitShellSrc.contains("isSettingsSelected = isSettingsWorkspace"))
        assertTrue(splitShellSrc.contains("isQrSelected = isQrWorkspace"))
        assertTrue(splitShellSrc.contains("hideSettingsRootBack = !asSideInspector && showFullWorkspace"))
        assertTrue(settingsSrc.contains("showBackButton: Boolean = true"))
    }

    @Test
    fun qrWorkspaceAndCompactScannerSizingInvariants() {
        assertTrue(RelaisAdaptiveLayoutPolicy.isQrOverlay(RelaisOverlayDestination.Qr()))
        assertFalse(RelaisAdaptiveLayoutPolicy.isQrOverlay(RelaisOverlayDestination.Settings()))
        assertTrue(RelaisAdaptiveLayoutPolicy.isSettingsOverlay(RelaisOverlayDestination.Settings()))
        assertTrue(RelaisAdaptiveLayoutPolicy.isSettingsOverlay(RelaisOverlayDestination.Advanced()))
        assertFalse(RelaisAdaptiveLayoutPolicy.isSettingsOverlay(RelaisOverlayDestination.Qr()))

        assertEquals(360, RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(1200, 688))
        assertEquals(280, RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(900, 500))
        assertEquals(240, RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(900, 360))
        assertEquals(320, RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(360, 640))
        assertEquals(360, RelaisAdaptiveLayoutPolicy.qrScannerMaxSideDp(412, 730))

        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val railSrc = File(mainSrc, "ui/RelaisSplitNavigationRail.kt").readText()
        val overlayHostSrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()
        val qrSheetSrc = File(mainSrc, "features/contacts/presentation/QrCodeSheet.kt").readText()

        assertTrue(railSrc.contains("isQrSelected: Boolean = false"))
        assertTrue(overlayHostSrc.contains("showCloseButton = !hideSettingsRootBack"))
        assertTrue(qrSheetSrc.contains("showCloseButton: Boolean = true"))
        assertTrue(qrSheetSrc.contains("qrScannerMaxSideDp("))
        assertTrue(qrSheetSrc.contains("QR_CONTENT_MAX_WIDTH_DP"))
    }

    @Test
    fun switchingSplitRailTabsResetsStateAndHidesConversationOnCalls() {
        // 1. Messages -> Calls resets conversation, inspector, and search, showing empty placeholder
        val inConv = RelaisNavState(
            selectedTab = RelaisMainTab.MESSAGES,
            activeConversation = ActiveConversation("alice", isGroup = false),
            overlay = RelaisOverlayDestination.ContactProfile("alice"),
            showSearch = true,
        )
        val afterSwitchToCalls = RelaisAdaptiveLayoutPolicy.selectSplitRailTab(inConv, RelaisMainTab.CALLS)
        assertEquals(RelaisNavState(selectedTab = RelaisMainTab.CALLS), afterSwitchToCalls)
        assertEquals(
            SplitDetailContent.EMPTY_PLACEHOLDER,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT,
                afterSwitchToCalls,
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )

        // 2. Full-workspace overlay (Settings/QR) -> Messages resets activeConversation & overlay
        val inSettingsWithConv = RelaisNavState(
            selectedTab = RelaisMainTab.MESSAGES,
            activeConversation = ActiveConversation("alice", isGroup = false),
            overlay = RelaisOverlayDestination.Settings(SettingsSubRoute.MAIN),
        )
        assertEquals(
            RelaisNavState(selectedTab = RelaisMainTab.MESSAGES),
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(inSettingsWithConv, RelaisMainTab.MESSAGES),
        )
        val inQrWithConv = inSettingsWithConv.copy(overlay = RelaisOverlayDestination.Qr(1))
        assertEquals(
            RelaisNavState(selectedTab = RelaisMainTab.MESSAGES),
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(inQrWithConv, RelaisMainTab.MESSAGES),
        )

        // 3. Calls with picker overlay -> Messages resets everything
        val inCallsWithPicker = RelaisNavState(
            selectedTab = RelaisMainTab.CALLS,
            overlay = RelaisOverlayDestination.ContactsPicker(forCall = true),
        )
        assertEquals(
            RelaisNavState(selectedTab = RelaisMainTab.MESSAGES),
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(inCallsWithPicker, RelaisMainTab.MESSAGES),
        )

        // 4. Already on Messages with active conversation -> preserves conversation
        val plainConv = RelaisNavState(
            selectedTab = RelaisMainTab.MESSAGES,
            activeConversation = ActiveConversation("alice", isGroup = false),
        )
        assertEquals(
            plainConv,
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(plainConv, RelaisMainTab.MESSAGES),
        )

        // 5. Already on Messages with side inspector -> preserves conversation & side inspector
        val convWithInspector = plainConv.copy(overlay = RelaisOverlayDestination.ContactProfile("alice"))
        assertEquals(
            convWithInspector,
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(convWithInspector, RelaisMainTab.MESSAGES),
        )

        // 6. Already on Messages with ArchivedChats overlay & search -> preserves conversation, clears search & overlay
        val convWithArchivedAndSearch = plainConv.copy(
            overlay = RelaisOverlayDestination.ArchivedChats,
            showSearch = true,
        )
        assertEquals(
            plainConv,
            RelaisAdaptiveLayoutPolicy.selectSplitRailTab(convWithArchivedAndSearch, RelaisMainTab.MESSAGES),
        )

        // 7. Defense-in-depth: Calls tab never renders a conversation in detail pane
        val staleCallsWithConv = RelaisNavState(
            selectedTab = RelaisMainTab.CALLS,
            activeConversation = ActiveConversation("alice", isGroup = false),
        )
        assertEquals(
            SplitDetailContent.EMPTY_PLACEHOLDER,
            RelaisAdaptiveLayoutPolicy.resolveSplitDetailContent(
                RelaisWindowMode.EXPANDED_SPLIT,
                staleCallsWithConv,
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
    }

    @Test
    fun splitOverlaysAndSearchUseTrailingCloseWithoutBackArrow() {
        val mainSrc = File(findRepoRoot(), "app/src/main/kotlin/fr/sakemaer/relais")
        val splitShellSrc = File(mainSrc, "ui/RelaisSplitShell.kt").readText()
        val splitPanesSrc = File(mainSrc, "ui/RelaisSplitPanes.kt").readText()
        val rootAppSrc = File(mainSrc, "ui/RelaisRootApp.kt").readText()
        val overlayHostSrc = File(mainSrc, "ui/RelaisOverlayHost.kt").readText()

        assertTrue(splitShellSrc.contains("isSplitLayout = true"))
        assertTrue(splitPanesSrc.contains("useTrailingCloseButton = true"))
        assertTrue(rootAppSrc.contains("useTrailingCloseButton = isSplitLayout"))
        assertTrue(overlayHostSrc.contains("isSplitLayout: Boolean = false"))
        assertTrue(overlayHostSrc.contains("val useTrailingClose = isSplitLayout || isSideInspectorPanel"))
        assertTrue(overlayHostSrc.contains("useTrailingCloseButton = useTrailingClose"))

        val sharedTopBarSrc = File(findRepoRoot(), "relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/ui/components/RelaisSharedComponents.kt").readText()
        assertTrue("Missing Icons.Default.Close in SharedOverlayTopBar", sharedTopBarSrc.contains("Icons.Default.Close"))

        val trailingScreens = listOf(
            "features/contacts/presentation/ContactProfileScreen.kt" to false,
            "features/groups/presentation/GroupInfoScreen.kt" to true,
            "features/contacts/presentation/ContactsPickerSheet.kt" to false,
            "features/messaging/presentation/ChatsSearchScreen.kt" to true,
            "features/groups/presentation/CreateGroupScreen.kt" to false,
            "features/privacy/presentation/MessageRequestsScreen.kt" to false,
            "features/messaging/presentation/ArchivedChatsScreen.kt" to true,
        )
        for ((rel, localCloseIcon) in trailingScreens) {
            val src = File(mainSrc, rel).readText()
            assertTrue("Missing useTrailingCloseButton in $rel", src.contains("useTrailingCloseButton: Boolean = false"))
            if (localCloseIcon) {
                assertTrue("Missing Icons.Default.Close in $rel", src.contains("Icons.Default.Close"))
            } else {
                assertTrue("Missing shared pane delegation in $rel", src.contains("Shared"))
            }
        }
    }

    @Test
    fun resolveVisibleConversationMatchesPhoneAndSplitVisibilityRules() {
        val convNav = RelaisNavState(activeConversation = ActiveConversation("alice", isGroup = false))
        assertEquals(
            ActiveConversation("alice", isGroup = false),
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.COMPACT,
                convNav,
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
        assertNull(
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.COMPACT,
                convNav.copy(overlay = RelaisOverlayDestination.ContactProfile("alice")),
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
        assertNull(
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.MEDIUM_SPLIT,
                convNav.copy(overlay = RelaisOverlayDestination.ContactProfile("alice")),
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
        assertEquals(
            ActiveConversation("alice", isGroup = false),
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.EXPANDED_SPLIT,
                convNav.copy(overlay = RelaisOverlayDestination.ContactProfile("alice")),
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
        assertNull(
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.EXPANDED_SPLIT,
                convNav.copy(overlay = RelaisOverlayDestination.Settings()),
                LxstCallEngine.CallState.IDLE,
                showCallInDetail = false,
            ),
        )
        assertNull(
            RelaisAdaptiveLayoutPolicy.resolveVisibleConversation(
                RelaisWindowMode.EXPANDED_SPLIT,
                convNav,
                LxstCallEngine.CallState.ACTIVE,
                showCallInDetail = true,
            ),
        )
    }
}
