package com.cubaselive.mini.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cubaselive.mini.ui.components.Glyph
import com.cubaselive.mini.ui.components.StatePlaceholder
import com.cubaselive.mini.ui.components.StudioSkeleton
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText
import com.cubaselive.mini.ui.youtube.YoutubeFullscreen
import com.cubaselive.mini.ui.youtube.YoutubePipPlayer
import com.cubaselive.mini.ui.youtube.YoutubePlayerSection
import java.io.File

@Composable
fun StudioScreen(
    vm: StudioViewModel,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onEnterPip: (() -> Unit)?,
    onPickSfx: (Int) -> Unit,
    pipMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    // A live singer should not have the screen lock mid-song.
    val view = LocalView.current
    val keepAwake = state.isEngineActive
    DisposableEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    if (pipMode) {
        YoutubePipPlayer(vm.youtube, modifier)
        return
    }

    val fullscreen by vm.youtube.fullscreen.collectAsStateWithLifecycle()

    Box(
        modifier
            .fillMaxSize()
            .background(Studio.Bg),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            StudioHeader(status = state.status, onOpenSettings = onOpenSettings)
            when (state.phase) {
                StudioPhase.Loading -> StudioSkeleton()

                StudioPhase.FatalError -> StatePlaceholder(
                    glyph = Glyph.Warning,
                    title = UiText.FATAL_TITLE,
                    message = listOfNotNull(UiText.FATAL_MESSAGE, state.engineLoadError).joinToString("\n\n"),
                    actionLabel = UiText.EXPORT_LOG,
                    onAction = onOpenSettings,
                    tint = Studio.Danger,
                )

                StudioPhase.NeedPermission -> StatePlaceholder(
                    glyph = if (state.micPermanentlyDenied) Glyph.Lock else Glyph.Mic,
                    title = UiText.PERM_TITLE,
                    message = if (state.micPermanentlyDenied) UiText.PERM_DENIED_MESSAGE else UiText.PERM_MESSAGE,
                    actionLabel = if (state.micPermanentlyDenied) UiText.PERM_OPEN_SETTINGS else UiText.PERM_GRANT,
                    onAction = if (state.micPermanentlyDenied) onOpenAppSettings else onRequestPermission,
                )

                StudioPhase.NoInput -> StatePlaceholder(
                    glyph = Glyph.MicOff,
                    title = UiText.NO_INPUT_TITLE,
                    message = UiText.NO_INPUT_MESSAGE,
                    actionLabel = UiText.RESCAN,
                    onAction = { vm.rescan() },
                )

                StudioPhase.Ready -> StudioContent(
                    vm = vm,
                    state = state,
                    onShareRecording = onShareRecording,
                    onToggleCapture = onToggleCapture,
                    onEnterPip = onEnterPip,
                    onPickSfx = onPickSfx,
                )
            }
        }
        val video = fullscreen
        if (video != null) {
            YoutubeFullscreen(vm.youtube, video) {
                FullscreenBar(
                    status = state.status,
                    busy = state.busy,
                    tuner = state.tuner,
                    followKey = state.followKey,
                    keyWaiting = state.keyWaiting,
                    keyShift = state.keyShift,
                    meters = vm.meters,
                    onTogglePower = { togglePower(vm, state.status) },
                    onTranspose = { vm.transposeKey(it) },
                    onExit = { vm.youtube.exitFullscreen() },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .padding(top = 8.dp),
                )
                if (state.isRunning) {
                    FullscreenPads(
                        onTrigger = { vm.triggerSfx(it) },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .windowInsetsPadding(WindowInsets.displayCutout)
                            .padding(end = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioContent(
    vm: StudioViewModel,
    state: StudioUiState,
    onShareRecording: (File) -> Unit,
    onToggleCapture: () -> Unit,
    onEnterPip: (() -> Unit)?,
    onPickSfx: (Int) -> Unit,
) {
    val youtube by vm.youtube.ui.collectAsStateWithLifecycle()
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val open = featureByName(openName)

    BackHandler(enabled = youtube.canGoBack && !state.miniPlayer) { vm.youtube.goBack() }
    BackHandler(enabled = open != null) { openName = null }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullHeight = maxHeight
        if (maxWidth > fullHeight) {
            Row(Modifier.fillMaxSize()) {
                YoutubePlayerSection(
                    session = vm.youtube,
                    mini = false,
                    browseHeight = fullHeight,
                    watchHeight = fullHeight,
                    fill = true,
                    onToggleMini = { vm.setMiniPlayer(!state.miniPlayer) },
                    onPip = onEnterPip,
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight(),
                )
                Column(
                    Modifier
                        .weight(0.45f)
                        .fillMaxHeight(),
                ) {
                    StudioStrip(
                        vm = vm,
                        state = state,
                        onOpenAuto = { openName = Feature.Auto.name },
                        modifier = Modifier.padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                    )
                    if (open == null) {
                        StudioPads(
                            vm = vm,
                            state = state,
                            onOpenAll = { openName = Feature.Sfx.name },
                            modifier = Modifier.padding(start = 8.dp, end = 12.dp, bottom = 4.dp),
                        )
                    }
                    StudioHome(
                        vm = vm,
                        state = state,
                        open = open,
                        onOpenChange = { openName = it?.name },
                        onShareRecording = onShareRecording,
                        onToggleCapture = onToggleCapture,
                        onPickSfx = onPickSfx,
                        pipAvailable = onEnterPip != null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            val watchHeight = (maxWidth * 9f / 16f).coerceAtMost(maxHeight * 0.5f)
            val browseHeight = (maxHeight * 0.4f).coerceAtLeast(watchHeight)
            Column(Modifier.fillMaxSize()) {
                YoutubePlayerSection(
                    session = vm.youtube,
                    mini = state.miniPlayer,
                    browseHeight = browseHeight,
                    watchHeight = watchHeight,
                    fill = false,
                    onToggleMini = { vm.setMiniPlayer(!state.miniPlayer) },
                    onPip = onEnterPip,
                )
                StudioStrip(
                    vm = vm,
                    state = state,
                    onOpenAuto = { openName = Feature.Auto.name },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                if (open == null) {
                    StudioPads(
                        vm = vm,
                        state = state,
                        onOpenAll = { openName = Feature.Sfx.name },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                    )
                }
                StudioHome(
                    vm = vm,
                    state = state,
                    open = open,
                    onOpenChange = { openName = it?.name },
                    onShareRecording = onShareRecording,
                    onToggleCapture = onToggleCapture,
                    onPickSfx = onPickSfx,
                    pipAvailable = onEnterPip != null,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StudioStrip(
    vm: StudioViewModel,
    state: StudioUiState,
    onOpenAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KaraokeStrip(
        status = state.status,
        busy = state.busy,
        tuner = state.tuner,
        followKey = state.followKey,
        keyWaiting = state.keyWaiting,
        keyShift = state.keyShift,
        meters = vm.meters,
        micHealth = vm.micHealth,
        onTogglePower = { togglePower(vm, state.status) },
        onTranspose = { vm.transposeKey(it) },
        onOpenAuto = onOpenAuto,
        modifier = modifier,
    )
}

@Composable
private fun StudioPads(
    vm: StudioViewModel,
    state: StudioUiState,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LivePadRow(
        enabled = state.isRunning,
        busy = state.busy,
        onTrigger = { vm.triggerSfx(it) },
        onStop = { vm.stopSfx() },
        onOpenAll = onOpenAll,
        onEnable = { togglePower(vm, state.status) },
        modifier = modifier,
    )
}
