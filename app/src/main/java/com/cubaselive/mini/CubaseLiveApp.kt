package com.cubaselive.mini

import android.app.Application
import com.cubaselive.mini.audio.AudioDeviceRepository
import com.cubaselive.mini.audio.AudioEngineController
import com.cubaselive.mini.data.AppLog
import com.cubaselive.mini.data.PresetRepository
import com.cubaselive.mini.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Process-wide singletons. The audio engine outlives any Activity (it keeps running in the background). */
class CubaseLiveApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var engine: AudioEngineController
        private set
    lateinit var devices: AudioDeviceRepository
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var presets: PresetRepository
        private set

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        settings = SettingsStore(this)
        presets = PresetRepository(this)
        devices = AudioDeviceRepository(this)
        engine = AudioEngineController(this, appScope)
        appScope.launch {
            settings.lowEnd.collect { engine.setLowEnd(it) }
        }
    }
}
