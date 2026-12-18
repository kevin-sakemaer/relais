package fr.sakemaer.relais.ui

/**
 * Activity-scoped launcher & system permission bridge passed into Compose UI screens.
 */
data class RelaisActivityBridge(
    val onPickPhotoOrVideo: (conversationId: String, isGroup: Boolean, allowVideo: Boolean) -> Unit,
    val onTakePhoto: (conversationId: String, isGroup: Boolean) -> Unit,
    val onPickFile: (conversationId: String, isGroup: Boolean) -> Unit,
    val onRequestRecordAudioPermission: (onGranted: () -> Unit) -> Unit,
    val onRequestLocationPermission: (onGranted: () -> Unit) -> Unit,
    val onRequestBackgroundLocationPermission: () -> Unit,
    val onExportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    val onImportBackup: (passphrase: String, onResult: (Boolean) -> Unit) -> Unit,
    val onOpenBatterySettings: () -> Unit,
    val onRequestNotificationPermission: () -> Unit = {},
    val onStartVideoCall: (destHash: String, label: String) -> Unit = { _, _ -> },
    val onRequestCameraPermission: (onGranted: () -> Unit) -> Unit = {},
)
