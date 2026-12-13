package fr.sakemaer.relais.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.ui.components.RelaisAnimatedBrandLogo
import fr.sakemaer.relais.ui.components.RelaisAvatar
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
) {
    val hasRailOverlaySelected = isSettingsSelected || isQrSelected
    NavigationRail(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        windowInsets = NavigationRailDefaults.windowInsets,
        header = {
            RelaisAnimatedBrandLogo(
                inboundMessagePulseSeq = inboundMessageSeq,
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
            )
        },
    ) {
        NavigationRailItem(
            selected = !hasRailOverlaySelected && selectedTab == RelaisMainTab.MESSAGES,
            onClick = { onSelectTab(RelaisMainTab.MESSAGES) },
            icon = {
                BadgedBox(
                    badge = {
                        if (totalUnread > 0) {
                            Badge { Text(totalUnread.toString()) }
                        }
                    },
                ) {
                    Icon(Icons.Default.ChatBubble, contentDescription = stringResource(R.string.tab_messages))
                }
            },
            label = {
                Text(
                    text = stringResource(R.string.tab_messages),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        Spacer(Modifier.height(6.dp))
        NavigationRailItem(
            selected = !hasRailOverlaySelected && selectedTab == RelaisMainTab.CALLS,
            onClick = { onSelectTab(RelaisMainTab.CALLS) },
            icon = {
                BadgedBox(
                    badge = {
                        when {
                            hasOngoingCall -> Badge(
                                containerColor = Color(0xFF1F9D55),
                                modifier = Modifier.size(10.dp),
                            )
                            missedCallsCount > 0 -> Badge { Text(missedCallsCount.toString()) }
                        }
                    },
                ) {
                    Icon(Icons.Default.Call, contentDescription = stringResource(R.string.tab_calls))
                }
            },
            label = {
                Text(
                    text = stringResource(R.string.tab_calls),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = isQrSelected,
            onClick = onOpenQr,
            icon = {
                Icon(Icons.Default.QrCodeScanner, contentDescription = stringResource(R.string.contacts_scan_qr))
            },
        )
        Spacer(Modifier.height(6.dp))
        NavigationRailItem(
            selected = isSettingsSelected,
            onClick = onOpenSettings,
            icon = {
                RelaisAvatar(
                    name = userDisplayName.ifBlank { "R" },
                    idHint = userDestHex.ifBlank { "local" },
                    size = 32.dp,
                )
            },
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
}
