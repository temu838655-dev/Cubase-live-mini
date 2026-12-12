package com.cubaselive.mini.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CapturePhase { Idle, Starting, Active, Failed }

data class CaptureState(
    val phase: CapturePhase = CapturePhase.Idle,
    val message: String? = null,
) {
    val isOn: Boolean get() = phase == CapturePhase.Starting || phase == CapturePhase.Active
}

/** Shared between [PlaybackCaptureService] (writer) and the UI (reader). */
class PlaybackCaptureHub {
    private val _state = MutableStateFlow(CaptureState())
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    private val _level = MutableStateFlow(0f)

    /** Peak of the captured audio, 0..1, ~10 Hz. */
    val level: StateFlow<Float> = _level.asStateFlow()

    fun starting() {
        _state.value = CaptureState(CapturePhase.Starting)
    }

    fun active() {
        _state.value = CaptureState(CapturePhase.Active)
    }

    fun idle() {
        _state.value = CaptureState()
        _level.value = 0f
    }

    fun failed(message: String) {
        _state.value = CaptureState(CapturePhase.Failed, message)
        _level.value = 0f
    }

    fun setLevel(peak: Float) {
        _level.value = peak
    }
}
