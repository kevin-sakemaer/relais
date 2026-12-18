package fr.sakemaer.relais.features.calls.presentation

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.calls.domain.VideoCallSessionPolicy
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.ui.RelaisMediaPickerHelper
import fr.sakemaer.relais.ui.theme.RelaisTheme
import fr.sakemaer.relais.ui.theme.ThemeMode
import org.koin.androidx.viewmodel.ext.android.viewModel

class RelaisCallActivity : ComponentActivity() {

    private val viewModel: CallActivityViewModel by viewModel()

    private var callerLabel by mutableStateOf("")
    private var isUnknownCaller by mutableStateOf(false)
    private var isMuted by mutableStateOf(false)
    private var isSpeakerOn by mutableStateOf(false)
    private var isBluetoothOn by mutableStateOf(false)
    private var pendingAutoAnswer = false
    private var pendingAutoAnswerVideo = false
    private var pendingEnableVideoAfterPerm = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (pendingAutoAnswer) {
                val withVid = pendingAutoAnswerVideo
                pendingAutoAnswer = false
                pendingAutoAnswerVideo = false
                if (withVid) answerVideoWithCameraCheck() else viewModel.answerCall(false)
            }
        } else {
            pendingAutoAnswer = false
            pendingAutoAnswerVideo = false
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                Toast.makeText(this, getString(R.string.perm_open_settings_toast), Toast.LENGTH_LONG).show()
                RelaisMediaPickerHelper.openAppLocationSettings(this)
            }
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (pendingEnableVideoAfterPerm) {
            pendingEnableVideoAfterPerm = false
            if (granted) {
                if (viewModel.callSnapshot.value.state == LxstCallEngine.CallState.INCOMING_RINGING) {
                    viewModel.answerCall(withVideo = true)
                } else {
                    viewModel.setLocalVideoEnabled(true)
                }
            } else if (viewModel.callSnapshot.value.state == LxstCallEngine.CallState.INCOMING_RINGING) {
                viewModel.answerCall(withVideo = false)
            }
        }
    }

    private val btConnectPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            isBluetoothOn = true
            isSpeakerOn = false
            applyAudioRouting()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            Toast.makeText(this, getString(R.string.perm_open_settings_toast), Toast.LENGTH_LONG).show()
            RelaisMediaPickerHelper.openAppLocationSettings(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockScreenPresentation()
        enableEdgeToEdge()
        readIntent(intent)
        setContent {
            val snap by viewModel.callSnapshot.collectAsStateWithLifecycle()
            val videoSnap by viewModel.videoSnapshot.collectAsStateWithLifecycle()
            var selectedVideoMode by remember { mutableStateOf(viewModel.readVideoQualityMode()) }
            var autoSpeakerApplied by remember { mutableStateOf(false) }

            LaunchedEffect(snap.state) {
                if (snap.state == LxstCallEngine.CallState.IDLE) finishAndRemoveTask()
                if (snap.state == LxstCallEngine.CallState.ACTIVE && (isSpeakerOn || isBluetoothOn)) {
                    applyAudioRouting()
                }
            }
            LaunchedEffect(snap.state, videoSnap.localVideoEnabled, videoSnap.remoteVideoEnabled) {
                val vidActive = snap.state == LxstCallEngine.CallState.ACTIVE &&
                    (videoSnap.localVideoEnabled || videoSnap.remoteVideoEnabled)
                if (vidActive && !autoSpeakerApplied && !isBluetoothOn && !isWiredHeadsetConnected()) {
                    if (VideoCallSessionPolicy.shouldAutoEnableSpeaker(true, isBluetoothOn, false)) {
                        isSpeakerOn = true
                        applyAudioRouting()
                        autoSpeakerApplied = true
                    }
                }
            }
            RelaisTheme(
                themeMode = ThemeMode.fromCode(viewModel.themeModeCode()),
                dynamicColor = viewModel.isDynamicColorsEnabled(),
            ) {
                RelaisCallScreen(
                    callerLabel = callerLabel.ifBlank { "Relais" },
                    isUnknownCaller = isUnknownCaller,
                    callSnapshot = snap,
                    videoSnapshot = videoSnap,
                    selectedVideoQualityMode = selectedVideoMode,
                    isMuted = isMuted,
                    isSpeakerOn = isSpeakerOn,
                    isBluetoothOn = isBluetoothOn,
                    onAnswer = { withVideo -> answerWithPermissionCheck(withVideo) },
                    onDecline = {
                        viewModel.hangupCall()
                        finishAndRemoveTask()
                    },
                    onHangup = {
                        viewModel.hangupCall()
                        finishAndRemoveTask()
                    },
                    onToggleMute = {
                        isMuted = !isMuted
                        viewModel.setMuted(isMuted)
                    },
                    onToggleSpeaker = {
                        isSpeakerOn = !isSpeakerOn
                        if (isSpeakerOn) isBluetoothOn = false
                        applyAudioRouting()
                    },
                    onToggleBluetooth = {
                        if (!isBluetoothOn && !viewModel.hasBluetoothConnectPermission()) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                btConnectPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                            }
                        } else {
                            isBluetoothOn = !isBluetoothOn
                            if (isBluetoothOn) isSpeakerOn = false
                            applyAudioRouting()
                        }
                    },
                    onTogglePttMode = {
                        val nextMode = if (snap.activeMode == LxstCallMode.HALF_DUPLEX) {
                            LxstCallMode.FULL_DUPLEX
                        } else {
                            LxstCallMode.HALF_DUPLEX
                        }
                        viewModel.switchMode(nextMode)
                    },
                    onPttPressedChanged = { pressed ->
                        viewModel.setPttTalking(pressed)
                    },
                    onSelectProfile = { profile ->
                        viewModel.switchProfile(profile)
                    },
                    onToggleLocalVideo = {
                        if (videoSnap.localVideoEnabled) {
                            viewModel.setLocalVideoEnabled(false)
                        } else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            viewModel.setLocalVideoEnabled(true)
                        } else {
                            pendingEnableVideoAfterPerm = true
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    onSwitchCamera = { viewModel.switchCamera() },
                    onSelectVideoQualityMode = { mode ->
                        selectedVideoMode = mode
                        viewModel.selectVideoQualityMode(mode)
                    },
                    onAttachRemoteSurface = { s: Surface? -> viewModel.attachRemoteVideoSurface(s) },
                    onAttachLocalPreviewSurface = { s: Surface? -> viewModel.attachLocalPreviewSurface(s) },
                    onMinimize = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent?) {
        callerLabel = intent?.getStringExtra(EXTRA_CALLER_LABEL).orEmpty()
        isUnknownCaller = intent?.getBooleanExtra(EXTRA_UNKNOWN_CALLER, false) == true
        if (intent?.getBooleanExtra(EXTRA_AUTO_ANSWER, false) == true) {
            answerWithPermissionCheck()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureLockScreenPresentation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun answerWithPermissionCheck(withVideo: Boolean = false) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (withVideo) answerVideoWithCameraCheck() else viewModel.answerCall(false)
        } else {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                km.requestDismissKeyguard(this, null)
            }
            pendingAutoAnswer = true
            pendingAutoAnswerVideo = withVideo
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun answerVideoWithCameraCheck() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            viewModel.answerCall(withVideo = true)
        } else {
            pendingEnableVideoAfterPerm = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun isWiredHeadsetConnected(): Boolean {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
    }

    @Suppress("DEPRECATION")
    private fun applyAudioRouting() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wantedType = when {
                isBluetoothOn -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                isSpeakerOn -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                else -> AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            }
            val dev = am.availableCommunicationDevices.firstOrNull { it.type == wantedType }
            if (dev != null) am.setCommunicationDevice(dev)
        } else {
            am.isBluetoothScoOn = isBluetoothOn
            am.isSpeakerphoneOn = isSpeakerOn
        }
        viewModel.setSpeakerphoneActive(isSpeakerOn && !isBluetoothOn)
    }

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.setSpeakerphoneActive(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.clearCommunicationDevice() }
            }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CALLER_LABEL = "caller_label"
        const val EXTRA_UNKNOWN_CALLER = "unknown_caller"
        const val EXTRA_AUTO_ANSWER = "auto_answer"
    }
}
