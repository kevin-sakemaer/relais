package fr.sakemaer.relais

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.features.backup.data.RelaisBackupManager
import fr.sakemaer.relais.features.contacts.domain.usecase.AcceptMessageRequestUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.IntroduceTwoContactsUseCase
import fr.sakemaer.relais.features.onboarding.domain.usecase.CompleteOnboardingUseCase
import fr.sakemaer.relais.features.onboarding.presentation.OnboardingFlowHost
import fr.sakemaer.relais.service.RelaisNodeEngineCoordinator
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisOutboundGateway
import fr.sakemaer.relais.service.RelaisRuntimeState
import fr.sakemaer.relais.service.RelaisStartupReceiver
import fr.sakemaer.relais.ui.PendingAndroidAttachmentStore
import fr.sakemaer.relais.ui.RelaisActivityBridge
import fr.sakemaer.relais.ui.RelaisMediaPickerHelper
import fr.sakemaer.relais.ui.RelaisPermissionCoordinator
import fr.sakemaer.relais.ui.RelaisRootApp
import fr.sakemaer.relais.ui.SharedPayload
import fr.sakemaer.relais.ui.theme.RelaisTheme
import fr.sakemaer.relais.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.io.File

class RelaisMainActivity : ComponentActivity() {

    private val db: RelaisDatabase by inject()
    private val identityDao: IdentityAndSettingsDao by inject()
    private val contactsDao: ContactsAndGroupsDao by inject()
    private val messagesDao: MessagesAndQueueDao by inject()
    private val networkDao: NetworkAndCallsDao by inject()
    private val completeOnboarding: CompleteOnboardingUseCase by inject()
    private val addContactUseCase: AddOrUpdateContactUseCase by inject()
    private val acceptRequestUseCase: AcceptMessageRequestUseCase by inject()
    private val introduceContactsUseCase: IntroduceTwoContactsUseCase by inject()
    private val backupManager: RelaisBackupManager by inject()
    private val outboundGateway: RelaisOutboundGateway by inject()
    private val engineCoordinator: RelaisNodeEngineCoordinator by inject()

    private var permissionEpoch by mutableIntStateOf(0)
    private var onboardingDone by mutableStateOf(false)
    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var dynamicColors by mutableStateOf(true)
    private var isPreparingMedia by mutableStateOf(false)
    private var pendingDeepLinkUri by mutableStateOf<String?>(null)
    private var pendingOpenConvId by mutableStateOf<String?>(null)
    private var pendingSharedPayload by mutableStateOf<SharedPayload?>(null)
    private var showOnboardingRestoreDialog by mutableStateOf(false)

    private data class BackupAction(
        val passphrase: String,
        val markOnboarded: Boolean,
        val onResult: (Boolean, String) -> Unit,
    )

    private var pendingTargetConv: Pair<String, Boolean>? = null
    private var pendingCameraFile: File? = null
    private var pendingBackupAction: BackupAction? = null

    private val permissionCoordinator = RelaisPermissionCoordinator(
        activity = this,
        onEpochBump = { permissionEpoch++ },
        onOpenAppSettings = { RelaisMediaPickerHelper.openAppLocationSettings(this) },
    )

    private val visualMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val target = pendingTargetConv ?: return@registerForActivityResult
        uri ?: return@registerForActivityResult
        stageMediaUri(uri, target.first, target.second, isDocumentFile = false)
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val target = pendingTargetConv
        val file = pendingCameraFile
        pendingCameraFile = null
        if (!ok || target == null || file == null || !file.isFile) {
            file?.delete()
            return@registerForActivityResult
        }
        stageMediaUri(Uri.fromFile(file), target.first, target.second, isDocumentFile = false, deleteSourceFile = file)
    }

    private val openFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val target = pendingTargetConv ?: return@registerForActivityResult
        uri ?: return@registerForActivityResult
        stageMediaUri(uri, target.first, target.second, isDocumentFile = true)
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val action = pendingBackupAction
        pendingBackupAction = null
        if (uri == null || action == null) {
            action?.onResult?.invoke(false, "")
            return@registerForActivityResult
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = backupManager.exportEncrypted(action.passphrase.toCharArray())
            val ok = if (bytes != null) {
                runCatching { contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }.isSuccess
            } else false
            withContext(Dispatchers.Main) { action.onResult(ok, "") }
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val action = pendingBackupAction
        pendingBackupAction = null
        if (uri == null || action == null) {
            action?.onResult?.invoke(false, "")
            return@registerForActivityResult
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            val ok = if (bytes != null) {
                backupManager.importEncrypted(bytes, action.passphrase.toCharArray(), markOnboarded = action.markOnboarded)
            } else false
            val restoredName = if (ok) identityDao.getLocalIdentityRow()?.displayName.orEmpty() else ""
            withContext(Dispatchers.Main) {
                if (ok && action.markOnboarded) {
                    onboardingDone = true
                    RelaisStartupReceiver.scheduleWatchdog(this@RelaisMainActivity)
                    RelaisNodeService.sendAction(this@RelaisMainActivity, RelaisNodeService.ACTION_RESTART_NODE)
                }
                action.onResult(ok, restoredName)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onboardingDone = identityDao.isOnboardingDone()
        themeMode = identityDao.getThemeMode()
        dynamicColors = identityDao.isDynamicColorsEnabled()
        handleIncomingIntent(intent)

        if (onboardingDone) {
            RelaisStartupReceiver.scheduleWatchdog(this)
            RelaisNodeService.ensureRunning(this)
        }

        val bridge = buildActivityBridge()

        setContent {
            val runtime by RelaisRuntimeState.snapshot.collectAsState()
            val dbChanges by db.changes.collectAsState(initial = "")

            LaunchedEffect(dbChanges) {
                themeMode = identityDao.getThemeMode()
                dynamicColors = identityDao.isDynamicColorsEnabled()
                onboardingDone = identityDao.isOnboardingDone()
            }

            RelaisTheme(themeMode = themeMode, dynamicColor = dynamicColors) {
                if (!onboardingDone) {
                    OnboardingFlowHost(
                        permissionEpoch = permissionEpoch,
                        showRestoreDialog = showOnboardingRestoreDialog,
                        onShowRestoreDialog = { showOnboardingRestoreDialog = true },
                        onDismissRestoreDialog = { showOnboardingRestoreDialog = false },
                        onPrepareNewIdentity = { name -> completeOnboarding.prepareIdentity(name) },
                        onRestoreBackup = { pass, onDone ->
                            pendingBackupAction = BackupAction(pass, markOnboarded = false) { ok, restoredName ->
                                val msgRes = if (ok) R.string.backup_import_ok else R.string.backup_import_fail
                                Toast.makeText(this@RelaisMainActivity, getString(msgRes), Toast.LENGTH_SHORT).show()
                                onDone(ok, restoredName)
                            }
                            importBackupLauncher.launch(arrayOf("*/*"))
                        },
                        onRequestPermissionStep = { step, onDone -> permissionCoordinator.launchOnboardingStep(step, onDone) },
                        onFinishOnboarding = { name, restored -> finishOnboarding(name, restored) },
                    )
                } else {
                    RelaisRootApp(
                        runtime = runtime,
                        permissionEpoch = permissionEpoch,
                        hasCameraPermission = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
                        isPreparingMedia = isPreparingMedia,
                        pendingDeepLinkUri = pendingDeepLinkUri, pendingOpenConvId = pendingOpenConvId,
                        pendingSharedPayload = pendingSharedPayload, activityBridge = bridge,
                        onClearDeepLink = { pendingDeepLinkUri = null }, onClearOpenConvId = { pendingOpenConvId = null },
                        onConsumeSharedPayload = { cid, isGrp, payload ->
                            pendingSharedPayload = null
                            if (payload.streamUri != null) {
                                stageMediaUri(payload.streamUri, cid, isGrp, isDocumentFile = false, prefillText = payload.text)
                            } else if (!payload.text.isNullOrBlank()) {
                                lifecycleScope.launch(Dispatchers.IO) { outboundGateway.sendTextMessage(cid, isGrp, payload.text) }
                            }
                        },
                        onDismissSharedPayload = { pendingSharedPayload = null },
                        onRequestCameraPermission = { permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.CAMERA)) },
                        onRequestBlePermissions = { permissionCoordinator.requestBlePermissions() },
                        onCopyText = { txt, msg -> RelaisMediaPickerHelper.copyToClipboard(this, txt, msg) },
                        onShareText = { txt -> RelaisMediaPickerHelper.sharePlainText(this, txt) },
                        onAddScannedContact = { parsed ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                addContactUseCase.executeFromQrOrUri(
                                    LxmaUriCodec.formatUri(parsed.destHashHex, parsed.displayName, parsed.publicKeyHex),
                                    verifiedAtMs = System.currentTimeMillis(),
                                )
                            }
                        },
                        onAcceptRequest = { acceptRequestUseCase.accept(it) },
                        onDeleteRequest = { acceptRequestUseCase.delete(it) },
                        onBlockContact = { acceptRequestUseCase.block(it) },
                        onIntroduceTwoContacts = { a, b, note -> introduceContacts(a, b, note) },
                        onStartCall = { dest, label -> startCallWithPermission(dest, label) },
                    )
                }
            }
        }
    }

    private fun buildActivityBridge() = RelaisActivityBridge(
        onPickPhotoOrVideo = { cid, isGrp, allowVideo ->
            pendingTargetConv = cid to isGrp
            val mediaType = if (allowVideo) {
                ActivityResultContracts.PickVisualMedia.ImageAndVideo
            } else {
                ActivityResultContracts.PickVisualMedia.ImageOnly
            }
            visualMediaLauncher.launch(PickVisualMediaRequest(mediaType))
        },
        onTakePhoto = { cid, isGrp ->
            val launchCam = {
                pendingTargetConv = cid to isGrp
                val dir = File(cacheDir, "relais_export").apply { mkdirs() }
                val photoFile = File(dir, "cam_${System.currentTimeMillis()}.jpg")
                pendingCameraFile = photoFile
                val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", photoFile)
                takePictureLauncher.launch(uri)
            }
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.CAMERA), onGranted = launchCam)
            } else launchCam()
        },
        onPickFile = { cid, isGrp ->
            pendingTargetConv = cid to isGrp
            openFileLauncher.launch(arrayOf("*/*"))
        },
        onRequestRecordAudioPermission = { onGranted ->
            permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.RECORD_AUDIO), onGranted = onGranted)
        },
        onRequestLocationPermission = { onGranted ->
            permissionCoordinator.launchRuntime(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                onGranted = onGranted,
            )
        },
        onRequestBackgroundLocationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                permissionCoordinator.launchRuntime(
                    arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                    isBackgroundLocation = true,
                )
            }
        },
        onExportBackup = { pass, cb ->
            pendingBackupAction = BackupAction(pass, markOnboarded = true) { ok, _ -> cb(ok) }
            exportBackupLauncher.launch("relais-backup.relbak")
        },
        onImportBackup = { pass, cb ->
            pendingBackupAction = BackupAction(pass, markOnboarded = true) { ok, _ -> cb(ok) }
            importBackupLauncher.launch(arrayOf("*/*"))
        },
        onOpenBatterySettings = { RelaisMediaPickerHelper.openBatterySettings(this) },
        onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        },
        onStartVideoCall = { dest, label -> startCallWithPermission(dest, label, withVideo = true) },
        onRequestCameraPermission = { onGranted -> permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.CAMERA), onGranted = onGranted) },
    )

    private fun stageMediaUri(uri: Uri, cid: String, isGrp: Boolean, isDocumentFile: Boolean, deleteSourceFile: File? = null, prefillText: String? = null) {
        PendingAndroidAttachmentStore.setPreparing(cid, true)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (PendingAndroidAttachmentStore.stageFromUri(this@RelaisMainActivity, uri, cid, isGrp, isDocumentFile, db, deleteSourceFile) && !prefillText.isNullOrBlank()) {
                    PendingAndroidAttachmentStore.queuePrefillDraft(cid, prefillText)
                }
            } finally {
                PendingAndroidAttachmentStore.setPreparing(cid, false)
            }
        }
    }

    private fun finishOnboarding(name: String, restoredFromBackup: Boolean) {
        lifecycleScope.launch(Dispatchers.IO) {
            val done = if (restoredFromBackup) {
                val display = identityDao.getLocalIdentityRow()?.displayName ?: name
                identityDao.updateProfile(displayName = display, markOnboarded = true)
                true
            } else {
                completeOnboarding.execute(name)
            }
            if (done) {
                withContext(Dispatchers.Main) {
                    onboardingDone = true
                    RelaisStartupReceiver.scheduleWatchdog(this@RelaisMainActivity)
                    if (restoredFromBackup) {
                        RelaisNodeService.sendAction(this@RelaisMainActivity, RelaisNodeService.ACTION_RESTART_NODE)
                    } else {
                        RelaisNodeService.ensureRunning(this@RelaisMainActivity)
                    }
                }
            }
        }
    }

    private fun startCallWithPermission(dest: String, label: String, withVideo: Boolean = false) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.RECORD_AUDIO)) { startCallWithPermission(dest, label, withVideo) }
        } else if (withVideo && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionCoordinator.launchRuntime(arrayOf(Manifest.permission.CAMERA)) { startCallWithPermission(dest, label, true) }
        } else if (!outboundGateway.startOutboundCall(dest, label, withVideo = withVideo)) {
            Toast.makeText(this, getString(R.string.call_no_key_toast), Toast.LENGTH_LONG).show()
        }
    }

    private fun introduceContacts(a: String, b: String, note: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val res = introduceContactsUseCase.execute(a, b, note)
            if (res.sentToFirst || res.sentToSecond) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@RelaisMainActivity, getString(R.string.contact_introduce_sent), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionEpoch++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(RelaisNodeService.EXTRA_CONVERSATION_ID)?.takeIf { it.isNotBlank() }?.let { pendingOpenConvId = it }
        intent.dataString?.takeIf { it.startsWith("lxma://", ignoreCase = true) }?.let { pendingDeepLinkUri = it }
        RelaisMediaPickerHelper.parseShareIntent(intent)?.let { pendingSharedPayload = it }
    }
}
