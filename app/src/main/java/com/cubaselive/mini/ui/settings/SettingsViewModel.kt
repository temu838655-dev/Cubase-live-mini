package com.cubaselive.mini.ui.settings

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cubaselive.mini.CubaseLiveApp
import com.cubaselive.mini.data.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface LogUi {
    data object Loading : LogUi
    data object Empty : LogUi
    data object Failed : LogUi
    data class Loaded(val text: String) : LogUi
}

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CubaseLiveApp

    val lowEnd: StateFlow<Boolean> = app.settings.lowEnd
    val deviceInfo: String = AppLog.deviceSummary(app)

    private val _log = MutableStateFlow<LogUi>(LogUi.Loading)
    val log: StateFlow<LogUi> = _log.asStateFlow()

    private val _exporting = MutableStateFlow(false)
    val exporting: StateFlow<Boolean> = _exporting.asStateFlow()

    private val _exportFailed = MutableStateFlow(false)
    val exportFailed: StateFlow<Boolean> = _exportFailed.asStateFlow()

    private val shareChannel = Channel<Intent>(Channel.BUFFERED)

    /** Share-sheet intents ready to be started by the screen. */
    val shareIntents: Flow<Intent> = shareChannel.receiveAsFlow()

    init {
        refreshLog()
    }

    fun setLowEnd(on: Boolean) {
        app.settings.lowEndMode = on
    }

    fun refreshLog() {
        viewModelScope.launch {
            _log.value = LogUi.Loading
            _log.value = withContext(Dispatchers.IO) {
                runCatching { AppLog.readTail() }.fold(
                    onSuccess = { text -> if (text.isBlank()) LogUi.Empty else LogUi.Loaded(text) },
                    onFailure = { LogUi.Failed },
                )
            }
        }
    }

    fun exportLog() {
        if (_exporting.value) return
        viewModelScope.launch {
            _exporting.value = true
            _exportFailed.value = false
            val intent = withContext(Dispatchers.IO) {
                runCatching { AppLog.buildShareIntent(app) }
                    .onFailure { AppLog.e("Settings", "Log export failed", it) }
                    .getOrNull()
            }
            _exporting.value = false
            if (intent != null) shareChannel.send(intent) else _exportFailed.value = true
        }
    }
}
