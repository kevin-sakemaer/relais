package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.runtime.Composable
import fr.sakemaer.relais.shared.ui.screens.SharedAdvancedHubScreen

@Composable
fun AdvancedHubScreen(
    onNavigate: (AdvancedSubRoute) -> Unit,
    onBack: () -> Unit,
) = SharedAdvancedHubScreen(
    onNavigate = onNavigate,
    onBack = onBack,
    splitIdentityAndAudio = true,
)
