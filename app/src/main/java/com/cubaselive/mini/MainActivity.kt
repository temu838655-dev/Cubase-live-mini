package com.cubaselive.mini

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cubaselive.mini.ui.settings.SettingsScreen
import com.cubaselive.mini.ui.settings.SettingsViewModel
import com.cubaselive.mini.ui.shareRecording
import com.cubaselive.mini.ui.studio.StudioScreen
import com.cubaselive.mini.ui.studio.StudioViewModel
import com.cubaselive.mini.ui.theme.StudioTheme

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (savedInstanceState == null && !hasMicPermission()) requestAudioPermissions()

        val settings = (application as CubaseLiveApp).settings
        setContent {
            val lowEnd by settings.lowEnd.collectAsStateWithLifecycle()
            StudioTheme(lowEnd = lowEnd) {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showSettings) { showSettings = false }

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
                            onShareRecording = { file -> shareRecording(this@MainActivity, file) },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        studioViewModel.refreshPermissions()
        studioViewModel.rescan()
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
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    private fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
    }
}
