package fr.sakemaer.relais.features.onboarding.presentation

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionFlowPolicy
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun OnboardingFlowHost(
    permissionEpoch: Int,
    showRestoreDialog: Boolean,
    onShowRestoreDialog: () -> Unit,
    onDismissRestoreDialog: () -> Unit,
    onPrepareNewIdentity: suspend (displayName: String) -> Boolean,
    onRestoreBackup: (passphrase: String, onDone: (ok: Boolean, restoredName: String) -> Unit) -> Unit,
    onRequestPermissionStep: (step: OnboardingPermissionStep, onStepFinished: () -> Unit) -> Unit,
    onFinishOnboarding: (displayName: String, restoredFromBackup: Boolean) -> Unit,
    permissionStatusReader: PermissionStatusReader = koinInject(),
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var inPermissionSteps by remember { mutableStateOf(false) }
    var pendingDisplayName by remember { mutableStateOf("") }
    var restoredFromBackup by remember { mutableStateOf(false) }
    var dismissedSteps by remember { mutableStateOf(emptySet<OnboardingPermissionStep>()) }
    var requestInFlight by remember { mutableStateOf(false) }
    var finishedDispatched by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(permissionStatusReader.captureOnboardingSnapshot()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = permissionStatusReader.captureOnboardingSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(permissionEpoch) {
        snapshot = permissionStatusReader.captureOnboardingSnapshot()
    }

    val progress = if (inPermissionSteps) {
        OnboardingPermissionFlowPolicy.currentProgress(snapshot, dismissedSteps)
    } else {
        null
    }

    LaunchedEffect(inPermissionSteps, progress) {
        if (inPermissionSteps && progress == null && !finishedDispatched) {
            finishedDispatched = true
            onFinishOnboarding(pendingDisplayName, restoredFromBackup)
        }
    }

    BackHandler(enabled = inPermissionSteps && !restoredFromBackup && !requestInFlight) {
        inPermissionSteps = false
        dismissedSteps = emptySet()
    }

    if (!inPermissionSteps) {
        OnboardingScreen(
            onStart = { rawName ->
                val clean = rawName.trim()
                scope.launch {
                    val prepared = withContext(Dispatchers.IO) { onPrepareNewIdentity(clean) }
                    if (prepared) {
                        val freshSnapshot = permissionStatusReader.captureOnboardingSnapshot()
                        snapshot = freshSnapshot
                        pendingDisplayName = clean
                        restoredFromBackup = false
                        dismissedSteps = emptySet()
                        if (OnboardingPermissionFlowPolicy.currentProgress(freshSnapshot, emptySet()) != null) {
                            inPermissionSteps = true
                        } else if (!finishedDispatched) {
                            finishedDispatched = true
                            onFinishOnboarding(clean, false)
                        }
                    }
                }
            },
            onRestoreBackup = onShowRestoreDialog,
        )
        if (showRestoreDialog) {
            OnboardingRestoreDialog(
                onDismiss = onDismissRestoreDialog,
                onConfirm = { pass ->
                    onDismissRestoreDialog()
                    onRestoreBackup(pass) { ok, restoredName ->
                        if (ok) {
                            val freshSnapshot = permissionStatusReader.captureOnboardingSnapshot()
                            snapshot = freshSnapshot
                            pendingDisplayName = restoredName
                            restoredFromBackup = true
                            dismissedSteps = emptySet()
                            if (OnboardingPermissionFlowPolicy.currentProgress(freshSnapshot, emptySet()) != null) {
                                inPermissionSteps = true
                            } else if (!finishedDispatched) {
                                finishedDispatched = true
                                onFinishOnboarding(restoredName, true)
                            }
                        }
                    }
                },
            )
        }
    } else if (progress != null) {
        val currentStep = progress.step
        OnboardingPermissionScreen(
            progress = progress,
            opensSettingsHint = OnboardingPermissionFlowPolicy.opensAndroidSettings(currentStep, Build.VERSION.SDK_INT),
            requestInFlight = requestInFlight,
            onAccept = {
                if (requestInFlight) return@OnboardingPermissionScreen
                requestInFlight = true
                onRequestPermissionStep(currentStep) {
                    scope.launch {
                        if (currentStep == OnboardingPermissionStep.BATTERY_OPTIMIZATION ||
                            currentStep == OnboardingPermissionStep.FULL_SCREEN_CALLS ||
                            currentStep == OnboardingPermissionStep.CALL_OVERLAY ||
                            currentStep == OnboardingPermissionStep.BACKGROUND_LOCATION
                        ) {
                            delay(250L)
                        }
                        snapshot = permissionStatusReader.captureOnboardingSnapshot()
                        dismissedSteps = dismissedSteps + currentStep
                        requestInFlight = false
                    }
                }
            },
            onSkip = {
                if (!requestInFlight) {
                    dismissedSteps = dismissedSteps + currentStep
                }
            },
        )
    }
}
