package fr.sakemaer.relais.shared.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAnimatedBrandLogo
import fr.sakemaer.relais.shared.ui.components.SharedRelaisAvatar
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedSplitNavigationRail(
    selectedTab: SharedMainTab,
    totalUnread: Int,
    missedCallsCount: Int,
    hasOngoingCall: Boolean,
    userDisplayName: String,
    userDestHex: String,
    inboundMessageSeq: Long,
    onSelectTab: (SharedMainTab) -> Unit,
    onOpenQr: () -> Unit,
    onOpenSettings: () -> Unit,
    isSettingsSelected: Boolean = false,
    isQrSelected: Boolean = false,
    modifier: Modifier = Modifier,
    headerLogo: @Composable () -> Unit = {
        SharedRelaisAnimatedBrandLogo(
            inboundMessagePulseSeq = inboundMessageSeq,
            modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
        )
    },
) {
    val hasOverlaySelected = isSettingsSelected || isQrSelected
    NavigationRail(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        windowInsets = NavigationRailDefaults.windowInsets,
        header = { headerLogo() },
    ) {
        NavigationRailItem(
            selected = !hasOverlaySelected && selectedTab == SharedMainTab.MESSAGES,
            onClick = { onSelectTab(SharedMainTab.MESSAGES) },
            modifier = Modifier.handCursor(),
            icon = {
                BadgedBox(
                    badge = { if (totalUnread > 0) Badge { Text(totalUnread.toString()) } },
                ) {
                    Icon(Icons.Default.ChatBubble, contentDescription = tr("tab_messages"))
                }
            },
            label = {
                Text(text = tr("tab_messages"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
        )
        Spacer(Modifier.height(6.dp))
        NavigationRailItem(
            selected = !hasOverlaySelected && selectedTab == SharedMainTab.CALLS,
            onClick = { onSelectTab(SharedMainTab.CALLS) },
            modifier = Modifier.handCursor(),
            icon = {
                BadgedBox(
                    badge = {
                        when {
                            hasOngoingCall -> Badge(containerColor = Color(0xFF1F9D55), modifier = Modifier.size(10.dp))
                            missedCallsCount > 0 -> Badge { Text(missedCallsCount.toString()) }
                        }
                    },
                ) {
                    Icon(Icons.Default.Call, contentDescription = tr("tab_calls"))
                }
            },
            label = {
                Text(text = tr("tab_calls"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
        )
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = isQrSelected,
            onClick = onOpenQr,
            modifier = Modifier.handCursor(),
            icon = {
                Icon(Icons.Default.QrCodeScanner, contentDescription = tr("contacts_scan_qr"))
            },
        )
        Spacer(Modifier.height(6.dp))
        NavigationRailItem(
            selected = isSettingsSelected,
            onClick = onOpenSettings,
            icon = {
                SharedRelaisAvatar(
                    name = userDisplayName.ifBlank { "R" },
                    idHint = userDestHex.ifBlank { "local" },
                    size = 32.dp,
                )
            },
            modifier = Modifier.padding(bottom = 8.dp).handCursor(),
        )
    }
}

@Composable
fun SharedSplitEmptyPlaceholder(
    selectedTab: SharedMainTab,
    inboundMessageSeq: Long,
    onPrimaryAction: () -> Unit,
    brandLogo: @Composable () -> Unit = { SharedRelaisAnimatedBrandLogo(inboundMessagePulseSeq = inboundMessageSeq) },
) {
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            brandLogo()
            Spacer(Modifier.height(16.dp))
            Text(
                text = tr(if (selectedTab == SharedMainTab.CALLS) "tab_calls" else "split_empty_title"),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = tr(if (selectedTab == SharedMainTab.MESSAGES) "split_empty_subtitle" else "split_empty_calls_subtitle"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            FilledTonalButton(onClick = onPrimaryAction, modifier = Modifier.handCursor()) {
                Text(tr(if (selectedTab == SharedMainTab.MESSAGES) "contacts_new_chat" else "calls_new_call"))
            }
        }
    }
}
