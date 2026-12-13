package fr.sakemaer.relais.features.settings.presentation

import androidx.compose.runtime.Composable
import fr.sakemaer.relais.shared.ui.screens.SharedBackupScreen

@Composable
fun BackupScreen(
    onExportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    onImportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    onBack: () -> Unit,
) = SharedBackupScreen(
    onExportBackup = onExportBackup,
    onImportBackup = onImportBackup,
    onBack = onBack,
)
