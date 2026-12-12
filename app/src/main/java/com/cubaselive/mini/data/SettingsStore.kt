package com.cubaselive.mini.data

import android.content.Context
import com.cubaselive.mini.audio.RecordFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small persisted app settings (SharedPreferences). No UI or audio code in here. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _lowEnd = MutableStateFlow(prefs.getBoolean(KEY_LOW_END, false))

    /** Observable so every screen and the engine follow the same switch. */
    val lowEnd: StateFlow<Boolean> = _lowEnd.asStateFlow()

    var lowEndMode: Boolean
        get() = _lowEnd.value
        set(value) {
            prefs.edit().putBoolean(KEY_LOW_END, value).apply()
            _lowEnd.value = value
        }

    var recordFormat: RecordFormat
        get() = RecordFormat.entries.firstOrNull { it.name == prefs.getString(KEY_FORMAT, null) } ?: RecordFormat.Wav16
        set(value) = prefs.edit().putString(KEY_FORMAT, value.name).apply()

    /** JSON of the last rack (see PresetCodec.encodeRack), restored on the next launch. */
    var lastRack: String?
        get() = prefs.getString(KEY_RACK, null)
        set(value) = prefs.edit().putString(KEY_RACK, value).apply()

    private companion object {
        const val KEY_LOW_END = "low_end"
        const val KEY_FORMAT = "record_format"
        const val KEY_RACK = "last_rack"
    }
}
