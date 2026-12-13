package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.runtime.Composable
import fr.sakemaer.relais.shared.ui.screens.SharedChangelogScreen

@Composable
fun ChangelogScreen(
    onBack: () -> Unit,
) = SharedChangelogScreen(onBack = onBack)
