package com.cubaselive.mini.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.cubaselive.mini.data.AppLog
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class DeviceScan(
    val inputs: List<AudioDeviceItem>,
    val outputs: List<AudioDeviceItem>,
)

enum class RoutingAdvice {
    /** Phone speaker + phone mic in the same room: monitoring will howl. */
    SpeakerFeedback,

    /** Bluetooth A2DP output adds 100-300 ms: fine for playback, not for singing live. */
    BluetoothLatency,
}

/** Scans audio devices, follows hot-plug events and sets up the Bluetooth communication route. */
class AudioDeviceRepository(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var infoById: Map<Int, AudioDeviceInfo> = emptyMap()
    private var communicationRouteActive = false

    fun scan(): DeviceScan {
        val inputInfos = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in INPUT_TYPES }
        val outputInfos = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in OUTPUT_TYPES }
        infoById = (inputInfos + outputInfos).associateBy { it.id }

        val result = DeviceScan(
            inputs = inputInfos.map { toItem(it, isInput = true) }.sortedBy { priority(it) },
            outputs = outputInfos.map { toItem(it, isInput = false) }.sortedBy { priority(it) },
        )
        AppLog.i(
            "Devices",
            "inputs=[${result.inputs.joinToString { "${it.id}:${it.name}" }}] " +
                "outputs=[${result.outputs.joinToString { "${it.id}:${it.name}" }}]",
        )
        return result
    }

    /** Emits once immediately and again whenever a device is plugged in or removed. */
    fun deviceChanges(): Flow<Unit> = callbackFlow {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                AppLog.i("Devices", "added: ${describe(addedDevices)}")
                trySend(Unit)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                AppLog.i("Devices", "removed: ${describe(removedDevices)}")
                trySend(Unit)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        trySend(Unit)
        awaitClose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    private fun describe(devices: Array<out AudioDeviceInfo>?): String =
        devices?.joinToString { "${it.id}:type${it.type}:${it.productName}${if (it.isSink) ":out" else ":in"}" } ?: "none"

    /** Best automatic choice: wired / USB first, then Bluetooth, then the phone's own mic and speaker. */
    fun recommend(scan: DeviceScan): Pair<AudioDeviceItem?, AudioDeviceItem?> {
        val input = scan.inputs.firstOrNull { !it.isCommunication } ?: scan.inputs.firstOrNull()
        val output = scan.outputs.firstOrNull { it.kind != DeviceKind.Bluetooth } ?: scan.outputs.firstOrNull()
        return input to output
    }

    fun advice(input: AudioDeviceItem?, output: AudioDeviceItem?): List<RoutingAdvice> = buildList {
        if (output != null && output.kind == DeviceKind.Bluetooth && !output.isCommunication) add(RoutingAdvice.BluetoothLatency)
        val outputIsSpeaker = output == null || output.isBuiltInSpeaker || output.id == 0
        val inputIsBuiltIn = input == null || input.isBuiltInMic || input.id == 0
        if (outputIsSpeaker && inputIsBuiltIn) add(RoutingAdvice.SpeakerFeedback)
    }

    /** Routes the mic through the Bluetooth headset when needed, otherwise restores normal routing. */
    fun applyInputRoute(input: AudioDeviceItem?) {
        val info = input?.let { infoById[it.id] }
        if (input != null && input.isCommunication && info != null) {
            try {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val ok = audioManager.setCommunicationDevice(info)
                    AppLog.i("Route", "setCommunicationDevice(${input.name}) -> $ok")
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.startBluetoothSco()
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = true
                    AppLog.i("Route", "startBluetoothSco for ${input.name}")
                }
                communicationRouteActive = true
            } catch (e: SecurityException) {
                AppLog.e("Route", "Missing BLUETOOTH_CONNECT permission for ${input.name}", e)
            }
        } else {
            clearInputRoute()
        }
    }

    fun clearInputRoute() {
        if (!communicationRouteActive) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (e: SecurityException) {
            AppLog.e("Route", "Could not clear communication route", e)
        }
        communicationRouteActive = false
    }

    private fun toItem(info: AudioDeviceInfo, isInput: Boolean): AudioDeviceItem {
        val product = info.productName?.toString()?.trim().orEmpty()
        val type = info.type
        val isBuiltInMic = type == AudioDeviceInfo.TYPE_BUILTIN_MIC
        val isBuiltInSpeaker = type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        val isCommunication = type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_BLE_HEADSET

        val label = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Mic điện thoại"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Loa ngoài"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> if (isInput) "Mic tai nghe dây" else "Tai nghe dây (có mic)"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Tai nghe dây"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB ${product.ifBlank { "audio" }}"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO ${product}".trim()
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE ${product}".trim()
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth ${product}".trim()
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth LE loa ${product}".trim()
            AudioDeviceInfo.TYPE_HEARING_AID -> "Máy trợ thính"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            else -> product.ifBlank { "Thiết bị ${info.id}" }
        }

        val kind = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> DeviceKind.BuiltIn
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> DeviceKind.Wired
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> DeviceKind.Usb
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            -> DeviceKind.Bluetooth
            else -> DeviceKind.Other
        }

        return AudioDeviceItem(
            id = info.id,
            name = label,
            kind = kind,
            isCommunication = isCommunication,
            isBuiltInSpeaker = isBuiltInSpeaker,
            isBuiltInMic = isBuiltInMic,
        )
    }

    /** Lower sorts first: wired / USB beat the phone's own hardware, Bluetooth comes last. */
    private fun priority(item: AudioDeviceItem): Int = when (item.kind) {
        DeviceKind.Wired -> 0
        DeviceKind.Usb -> 1
        DeviceKind.BuiltIn -> 2
        DeviceKind.Other -> 3
        DeviceKind.Bluetooth -> 4
    }

    private companion object {
        val INPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        val OUTPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_HDMI,
        )
    }
}
