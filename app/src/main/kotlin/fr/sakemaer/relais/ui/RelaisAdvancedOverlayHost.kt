package fr.sakemaer.relais.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.presentation.AdvancedAnnouncesScreen
import fr.sakemaer.relais.features.advanced.presentation.AdvancedCallAudioScreen
import fr.sakemaer.relais.features.advanced.presentation.AdvancedHubScreen
import fr.sakemaer.relais.features.advanced.presentation.AdvancedInterfacesScreen
import fr.sakemaer.relais.features.advanced.presentation.AdvancedNetworkViewModel
import fr.sakemaer.relais.features.advanced.presentation.AdvancedPropagationScreen
import fr.sakemaer.relais.features.advanced.presentation.AdvancedSubRoute
import fr.sakemaer.relais.features.advanced.presentation.AdvancedTechnicalIdentityScreen
import fr.sakemaer.relais.features.advanced.presentation.NomadNetBrowserScreen
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.service.RelaisRuntimeState
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun RelaisAdvancedOverlayHost(
    context: Context,
    advSub: AdvancedSubRoute,
    runtime: RelaisRuntimeState.Snapshot,
    onSetAdvSub: (AdvancedSubRoute) -> Unit,
    onOpenConv: (id: String, isGroup: Boolean) -> Unit,
    onCloseAdvanced: () -> Unit,
    onRequestBlePermissions: () -> Unit,
    onCopyText: (String, String) -> Unit,
    viewModel: AdvancedNetworkViewModel = koinViewModel(),
) {
    val scope = rememberCoroutineScope()
    val interfaces by viewModel.interfaces.collectAsStateWithLifecycle()
    val interfaceStatuses by viewModel.interfaceStatuses.collectAsStateWithLifecycle()
    val announces by viewModel.announces.collectAsStateWithLifecycle()
    val trustedContacts by viewModel.trustedContacts.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val nomadState by viewModel.nomadState.collectAsStateWithLifecycle()

    var initialNomadAddress by remember { mutableStateOf("") }
    val trustedDests = remember(trustedContacts) {
        trustedContacts.map { it.destHash.lowercase() }.toSet()
    }

    when (advSub) {
        AdvancedSubRoute.NONE,
        AdvancedSubRoute.IDENTITY_AUDIO,
        AdvancedSubRoute.HUB -> AdvancedHubScreen(
            onNavigate = onSetAdvSub,
            onBack = onCloseAdvanced,
        )

        AdvancedSubRoute.INTERFACES -> AdvancedInterfacesScreen(
            interfaces = interfaces,
            runtimeStatuses = interfaceStatuses,
            mediaQualityMode = settings.mediaQualityMode,
            onSwitchMediaQualityToAuto = { viewModel.setMediaQualityMode(fr.sakemaer.relais.features.media.domain.MediaQualityMode.AUTO) },
            onUpsertInterface = { viewModel.upsertInterface(it) },
            onDeleteInterface = { viewModel.deleteInterface(it) },
            onRequestBlePermissions = onRequestBlePermissions,
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )

        AdvancedSubRoute.PROPAGATION -> AdvancedPropagationScreen(
            mode = settings.propagationMode,
            manualNodeHex = settings.propagationNode,
            activePropagationHex = runtime.activePropagationHex,
            lastSyncMs = runtime.lastSyncMs,
            onSetModeAndNode = { mode, nodeHex -> viewModel.setPropagationConfig(mode, nodeHex) },
            onSyncNow = {
                viewModel.syncPropagationNow()
                Toast.makeText(context, context.getString(R.string.adv_prop_syncing), Toast.LENGTH_SHORT).show()
            },
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )

        AdvancedSubRoute.ANNOUNCES -> AdvancedAnnouncesScreen(
            announces = announces,
            trustedContactDests = trustedDests,
            activePropagationHex = runtime.activePropagationHex,
            onAddAsContact = { a ->
                scope.launch {
                    if (viewModel.addAnnounceAsContact(a)) {
                        Toast.makeText(context, context.getString(R.string.adv_announce_contact_added), Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onOpenContactChat = { destHex -> onOpenConv(destHex.lowercase(), false) },
            onUseAsPropagation = { hex ->
                viewModel.selectManualPropagationNode(hex)
                Toast.makeText(context, context.getString(R.string.adv_announce_prop_selected), Toast.LENGTH_SHORT).show()
            },
            onOpenNomadNet = { hex ->
                initialNomadAddress = "$hex:/page/index.mu"
                onSetAdvSub(AdvancedSubRoute.NOMADNET)
            },
            onAnnounceNow = {
                viewModel.announceNow()
                Toast.makeText(context, context.getString(R.string.adv_announces_sent_toast), Toast.LENGTH_SHORT).show()
            },
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )

        AdvancedSubRoute.CALL_AUDIO -> AdvancedCallAudioScreen(
            selectedMode = LxstCallMode.fromId(settings.callModeId) ?: LxstCallMode.DEFAULT,
            selectedProfile = LxstCallProfile.fromId(settings.callProfileId) ?: LxstCallProfile.DEFAULT,
            onSelectMode = { mode -> viewModel.setCallMode(mode.id) },
            onSelectProfile = { prof -> viewModel.setCallProfile(prof.id) },
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )

        AdvancedSubRoute.NOMADNET -> NomadNetBrowserScreen(
            initialAddress = initialNomadAddress,
            nomadState = nomadState,
            nomadAnnounces = announces.filter { it.aspect == "nomadnetwork.node" },
            onAddressChange = { viewModel.setNomadAddressInput(it) },
            onLoadPage = { rawAddr, fields -> viewModel.loadNomadPage(rawAddr, fields) },
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )

        AdvancedSubRoute.TECHNICAL_ID -> AdvancedTechnicalIdentityScreen(
            displayName = runtime.displayName,
            lxmfDestHex = runtime.lxmfDestHex,
            identityHashHex = runtime.identityHash,
            publicKeyHex = runtime.publicKeyHex,
            onCopy = { txt -> onCopyText(txt, context.getString(R.string.action_copy)) },
            onBack = { onSetAdvSub(AdvancedSubRoute.HUB) },
        )
    }
}
