package com.cubaselive.mini

import android.Manifest
import android.content.Intent
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cubaselive.mini.audio.PlaybackCaptureService
import com.cubaselive.mini.ui.settings.SettingsScreen
import com.cubaselive.mini.ui.settings.SettingsViewModel
import com.cubaselive.mini.ui.shareRecording
import com.cubaselive.mini.ui.studio.StudioScreen
import com.cubaselive.mini.ui.studio.StudioViewModel
import com.cubaselive.mini.ui.theme.StudioTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    private val studioViewModel: StudioViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val micGranted = result[Manifest.permission.RECORD_AUDIO] == true || hasMicPermission()
        val permanentlyDenied = !micGranted &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        studioViewModel.onPermissionResult(micGranted, permanentlyDenied)
    }

    private var inPip by mutableStateOf(false)

    /** True while this app itself opens another screen (permission, share, consent), so that is not mistaken for the user leaving. */
    private var suppressPip = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            PlaybackCaptureService.start(this, result.resultCode, data)
        } else {
            (application as CubaseLiveApp).capture.idle()
        }
    }

    /** The system consent dialog is shown by itself once per launch, the first time the mic goes live. */
    private var autoCaptureAsked = false

    private var pendingSfxSlot = -1

    private val sfxPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = pendingSfxSlot
        pendingSfxSlot = -1
        if (uri != null && slot >= 0) studioViewModel.importSfx(slot, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addOnPictureInPictureModeChangedListener { info -> inPip = info.isInPictureInPictureMode }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (savedInstanceState == null && !hasMicPermission()) requestAudioPermissions()
        if (savedInstanceState == null) openSharedLink(intent)

        val settings = (application as CubaseLiveApp).settings
        setContent {
            val lowEnd by settings.lowEnd.collectAsStateWithLifecycle()
            StudioTheme(lowEnd = lowEnd) {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showSettings) { showSettings = false }

                val engineActive by remember {
                    studioViewModel.state.map { it.isEngineActive }.distinctUntilChanged()
                }.collectAsStateWithLifecycle(initialValue = false)
                LaunchedEffect(engineActive) {
                    if (engineActive) startListeningToMusicOnce()
                }

                Crossfade(
                    targetState = showSettings,
                    animationSpec = if (lowEnd) snap<Float>() else tween<Float>(durationMillis = 180),
                    label = "screen",
                ) { settingsVisible ->
                    if (settingsVisible) {
                        SettingsScreen(
                            vm = viewModel<SettingsViewModel>(),
                            onBack = { showSettings = false },
                        )
                    } else {
                        StudioScreen(
                            vm = studioViewModel,
                            onRequestPermission = { requestAudioPermissions() },
                            onOpenAppSettings = { openAppSettings() },
                            onOpenSettings = { showSettings = true },
                            onShareRecording = { file ->
                                suppressPip = true
                                shareRecording(this@MainActivity, file)
                            },
                            onToggleCapture = { toggleCapture() },
                            onEnterPip = if (pipSupported()) ({ enterPip() }) else null,
                            onPickSfx = { slot ->
                                pendingSfxSlot = slot
                                suppressPip = true
                                sfxPicker.launch(arrayOf("audio/*"))
                            },
                            pipMode = inPip,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openSharedLink(intent)
    }

    /** "Share" from the YouTube app opens that video here. */
    private fun openSharedLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        (application as CubaseLiveApp).youtube.openPasted(text)
    }

    override fun onResume() {
        super.onResume()
        suppressPip = false
        studioViewModel.refreshPermissions()
        studioViewModel.rescan()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val state = studioViewModel.state.value
        if (!suppressPip && state.autoPip && state.isEngineActive && !state.miniPlayer && pipSupported()) enterPip()
    }

    private fun pipSupported(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun enterPip() {
        if (isInPictureInPictureMode) return
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()
        runCatching { enterPictureInPictureMode(params) }
    }

    /** Auto-Tune follows the key of the music, so the first time the mic goes live the app asks to hear the player. */
    private fun startListeningToMusicOnce() {
        if (autoCaptureAsked) return
        val hub = (application as CubaseLiveApp).capture
        if (hub.state.value.isOn || !PlaybackCaptureService.isSupported || !hasMicPermission()) return
        if (!studioViewModel.state.value.followKey) return
        autoCaptureAsked = true
        toggleCapture()
    }

    /** Starts or stops listening to the player's audio. Android asks the user for consent every time it starts. */
    private fun toggleCapture() {
        val hub = (application as CubaseLiveApp).capture
        if (hub.state.value.isOn) {
            PlaybackCaptureService.stop(this)
            hub.idle()
            return
        }
        if (!PlaybackCaptureService.isSupported) {
            hub.failed(PlaybackCaptureService.MESSAGE_NEEDS_Q)
            return
        }
        if (!hasMicPermission()) {
            requestAudioPermissions()
            return
        }
        hub.starting()
        suppressPip = true
        val manager = getSystemService(MediaProjectionManager::class.java)
        try {
            captureLauncher.launch(manager.createScreenCaptureIntent())
        } catch (e: Exception) {
            hub.failed("Không mở được hộp thoại cấp quyền: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Microphone is required; notifications and Bluetooth are asked together so the user sees one round of prompts. */
    private fun requestAudioPermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            suppressPip = true
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun openAppSettings() {
        suppressPip = true
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}
