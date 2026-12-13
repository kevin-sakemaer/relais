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
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallMode
import fr.sakemaer.relais.R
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

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            if (pendingAutoAnswer) {
                pendingAutoAnswer = false
                viewModel.answerCall()
            }
        } else {
            pendingAutoAnswer = false
            if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                Toast.makeText(this, getString(R.string.perm_open_settings_toast), Toast.LENGTH_LONG).show()
                RelaisMediaPickerHelper.openAppLocationSettings(this)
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
            LaunchedEffect(snap.state) {
                if (snap.state == LxstCallEngine.CallState.IDLE || snap.state == LxstCallEngine.CallState.ENDED) {
                    if (snap.state == LxstCallEngine.CallState.IDLE) finishAndRemoveTask()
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
                    isMuted = isMuted,
                    isSpeakerOn = isSpeakerOn,
                    isBluetoothOn = isBluetoothOn,
                    onAnswer = { answerWithPermissionCheck() },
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

    private fun answerWithPermissionCheck() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.answerCall()
        } else {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                km.requestDismissKeyguard(this, null)
            }
            pendingAutoAnswer = true
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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
    }

    companion object {
        const val EXTRA_CALLER_LABEL = "caller_label"
        const val EXTRA_UNKNOWN_CALLER = "unknown_caller"
        const val EXTRA_AUTO_ANSWER = "auto_answer"
    }
}
