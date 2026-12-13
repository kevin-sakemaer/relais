package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.runtime.Composable
import fr.sakemaer.relais.features.settings.domain.model.OpenSourceNotices
import fr.sakemaer.relais.shared.ui.screens.SharedOpenSourceLicensesScreen

@Composable
fun OpenSourceLicensesScreen(
    onBack: () -> Unit,
) = SharedOpenSourceLicensesScreen(
    libraries = OpenSourceNotices.libraries,
    onBack = onBack,
)
