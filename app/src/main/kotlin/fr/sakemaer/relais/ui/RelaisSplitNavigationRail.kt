package fr.sakemaer.relais.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.ui.shell.SharedSplitNavigationRail
import fr.sakemaer.relais.ui.components.RelaisAnimatedBrandLogo
import fr.sakemaer.relais.ui.navigation.RelaisMainTab

@Composable
fun RelaisSplitNavigationRail(
    selectedTab: RelaisMainTab,
    totalUnread: Int,
    missedCallsCount: Int,
    hasOngoingCall: Boolean,
    userDisplayName: String,
    userDestHex: String,
    inboundMessageSeq: Long,
    onSelectTab: (RelaisMainTab) -> Unit,
    onOpenQr: () -> Unit,
    onOpenSettings: () -> Unit,
    isSettingsSelected: Boolean = false,
    isQrSelected: Boolean = false,
    modifier: Modifier = Modifier,
) = SharedSplitNavigationRail(
    selectedTab = selectedTab,
    totalUnread = totalUnread,
    missedCallsCount = missedCallsCount,
    hasOngoingCall = hasOngoingCall,
    userDisplayName = userDisplayName,
    userDestHex = userDestHex,
    inboundMessageSeq = inboundMessageSeq,
    onSelectTab = onSelectTab,
    onOpenQr = onOpenQr,
    onOpenSettings = onOpenSettings,
    isSettingsSelected = isSettingsSelected,
    isQrSelected = isQrSelected,
    modifier = modifier,
    headerLogo = {
        RelaisAnimatedBrandLogo(
            inboundMessagePulseSeq = inboundMessageSeq,
            modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
        )
    },
)
