package com.cubaselive.mini.data

import android.content.Context
import com.cubaselive.mini.audio.RackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import java.util.Locale

data class PresetInfo(val id: String, val name: String, val builtIn: Boolean)

/** User presets as JSON files in the app's private storage. No UI and no audio code in here. */
class PresetRepository(context: Context) {
    private val dir = File(context.filesDir, "presets")

    suspend fun list(): List<PresetInfo> = withContext(Dispatchers.IO) {
        val user = dir.listFiles { f -> f.isFile && f.extension == "json" }
            .orEmpty()
            .mapNotNull { file ->
                val name = runCatching {
                    PresetCodec.decode(file.readText(), RackState()).getOrNull()?.first
                }.getOrNull()
                if (name == null) null else PresetInfo(USER_PREFIX + file.nameWithoutExtension, name.ifBlank { file.nameWithoutExtension }, false)
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
        FactoryPresets.all.map { PresetInfo(it.id, it.name, true) } + user
    }

    suspend fun save(name: String, rack: RackState): Result<PresetInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = name.trim().take(MAX_NAME)
            require(clean.isNotEmpty()) { "empty name" }
            dir.mkdirs()
            val slug = slugOf(clean)
            val tmp = File(dir, "$slug.json.tmp")
            tmp.writeText(PresetCodec.encode(clean, rack))
            val target = File(dir, "$slug.json")
            if (!tmp.renameTo(target)) {
                target.delete()
                check(tmp.renameTo(target)) { "rename failed" }
            }
            PresetInfo(USER_PREFIX + slug, clean, false)
        }
    }

    suspend fun load(id: String, base: RackState): Result<RackState> = withContext(Dispatchers.IO) {
        runCatching {
            val factory = FactoryPresets.find(id)
            if (factory != null) {
                // Factory presets leave the mixer exactly as the user has it.
                factory.rack.copy(mixer = base.mixer)
            } else {
                val file = fileFor(id) ?: error("unknown preset")
                val (_, rack) = PresetCodec.decode(file.readText(), base).getOrThrow()
                rack.copy(mixer = rack.mixer.copy(monitorOn = base.mixer.monitorOn))
            }
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val file = fileFor(id) ?: return@withContext false
        file.delete()
    }

    private fun fileFor(id: String): File? {
        if (!id.startsWith(USER_PREFIX)) return null
        val slug = id.removePrefix(USER_PREFIX)
        if (slug.isEmpty() || slug.any { !(it.isLetterOrDigit() || it == '-' || it == '_') }) return null
        return File(dir, "$slug.json").takeIf { it.isFile }
    }

    private fun slugOf(name: String): String {
        val folded = Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .lowercase(Locale.ROOT)
        val slug = folded.map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-')
        return slug.ifEmpty { "preset" }.take(48)
    }

    companion object {
        const val USER_PREFIX = "user:"
        const val MAX_NAME = 40
    }
}
