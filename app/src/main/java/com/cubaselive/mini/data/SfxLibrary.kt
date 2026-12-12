package com.cubaselive.mini.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.cubaselive.mini.audio.DecodedSfx
import com.cubaselive.mini.audio.SfxDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** Files the user put on the custom pads (slots 8..15). Keeps a private copy so the original can move or vanish. */
class SfxLibrary(private val context: Context) {
    private val dir = File(context.filesDir, "sfx").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("sfx", Context.MODE_PRIVATE)

    private val _names = MutableStateFlow(readNames())

    /** Slot to display name, only for filled slots. */
    val names: StateFlow<Map<Int, String>> = _names.asStateFlow()

    private fun file(slot: Int) = File(dir, "slot$slot.bin")

    private fun readNames(): Map<Int, String> =
        CUSTOM_SLOTS.mapNotNull { slot ->
            val name = prefs.getString(key(slot), null)
            if (name != null && file(slot).exists()) slot to name else null
        }.toMap()

    /** Copies [uri] into private storage and decodes it. The slot is only changed when decoding worked. */
    suspend fun import(slot: Int, uri: Uri): Result<DecodedSfx> = withContext(Dispatchers.IO) {
        runCatching {
            require(slot in CUSTOM_SLOTS) { "Pad không hợp lệ" }
            val temp = File(dir, "slot$slot.tmp")
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Không mở được file")
                input.use { source ->
                    temp.outputStream().use { sink ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = source.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) throw IllegalArgumentException("File quá lớn (tối đa 25 MB)")
                            sink.write(buffer, 0, n)
                        }
                    }
                }
                val decoded = SfxDecoder.decode(temp.path).getOrThrow()
                if (!temp.renameTo(file(slot))) {
                    temp.copyTo(file(slot), overwrite = true)
                }
                prefs.edit().putString(key(slot), displayName(uri)).apply()
                _names.value = readNames()
                decoded
            } finally {
                temp.delete()
            }
        }
    }

    suspend fun remove(slot: Int) = withContext(Dispatchers.IO) {
        file(slot).delete()
        prefs.edit().remove(key(slot)).apply()
        _names.value = readNames()
    }

    /** Decodes a stored slot again, e.g. after the engine restarted at a different sample rate. */
    suspend fun load(slot: Int): DecodedSfx? = withContext(Dispatchers.IO) {
        val f = file(slot)
        if (!f.exists()) null else SfxDecoder.decode(f.path).getOrNull()
    }

    private fun displayName(uri: Uri): String {
        val raw = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment ?: "Âm thanh"
        return raw.substringBeforeLast('.').trim().ifEmpty { "Âm thanh" }.take(24)
    }

    private fun key(slot: Int) = "name_$slot"

    companion object {
        val CUSTOM_SLOTS = 8..15
        private const val MAX_BYTES = 25L * 1024 * 1024
    }
}
