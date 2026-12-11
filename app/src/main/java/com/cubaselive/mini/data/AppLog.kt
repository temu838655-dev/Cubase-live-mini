package com.cubaselive.mini.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.cubaselive.mini.BuildConfig
import com.cubaselive.mini.audio.NativeBridge
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The hidden log file. Kotlin and C++ write to the same file (filesDir/logs/engine.log): the native
 * engine logs stream parameters, XRuns and Oboe state, Kotlin logs app events and crashes.
 * If the native library fails to load, Kotlin keeps logging to the file on its own.
 */
object AppLog {
    const val LEVEL_DEBUG = 0
    const val LEVEL_INFO = 1
    const val LEVEL_WARN = 2
    const val LEVEL_ERROR = 3

    private const val MAX_FALLBACK_BYTES = 1_500_000L

    private val lock = Any()
    private var logFile: File? = null
    private var nativeOk = false

    fun init(context: Context) {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        val file = File(dir, "engine.log")
        logFile = file

        nativeOk = try {
            NativeBridge.nInitLog(file.absolutePath)
            true
        } catch (e: UnsatisfiedLinkError) {
            Log.e("AppLog", "Native library missing", e)
            false
        }

        installCrashHandler()
        i("App", "==== ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ====")
        if (!nativeOk) e("App", "libcubaselive.so could not be loaded; audio engine unavailable")
        i("Device", deviceSummary(context).replace('\n', ' '))
    }

    fun d(tag: String, message: String) = write(LEVEL_DEBUG, tag, message)
    fun i(tag: String, message: String) = write(LEVEL_INFO, tag, message)
    fun w(tag: String, message: String) = write(LEVEL_WARN, tag, message)
    fun e(tag: String, message: String, error: Throwable? = null) {
        write(LEVEL_ERROR, tag, if (error == null) message else "$message\n${stackTrace(error)}")
    }

    private fun write(level: Int, tag: String, message: String) {
        if (nativeOk) {
            try {
                NativeBridge.nLog(level, tag, message)
                return
            } catch (_: UnsatisfiedLinkError) {
                nativeOk = false
            }
        }
        val priority = when (level) {
            LEVEL_DEBUG -> Log.DEBUG
            LEVEL_INFO -> Log.INFO
            LEVEL_WARN -> Log.WARN
            else -> Log.ERROR
        }
        Log.println(priority, tag, message)
        appendFallback(level, tag, message)
    }

    private fun appendFallback(level: Int, tag: String, message: String) {
        val file = logFile ?: return
        synchronized(lock) {
            try {
                if (file.length() > MAX_FALLBACK_BYTES) {
                    val backup = File(file.parentFile, file.name + ".1")
                    backup.delete()
                    file.renameTo(backup)
                }
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val lv = arrayOf("D", "I", "W", "E")[level.coerceIn(0, 3)]
                file.appendText("$stamp [$lv][$tag] $message\n")
            } catch (_: Exception) {
                // Logging must never crash the app.
            }
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                e("Crash", "Uncaught exception in thread '${thread.name}'", error)
                if (nativeOk) NativeBridge.nFlushLog()
            } catch (_: Throwable) {
                // ignore
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun stackTrace(error: Throwable): String {
        val writer = StringWriter()
        error.printStackTrace(PrintWriter(writer))
        return writer.toString().trimEnd()
    }

    fun deviceSummary(context: Context): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = context.packageManager
        return buildString {
            appendLine("Thiết bị: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("Native sample rate: ${am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)}")
            appendLine("Native frames/buffer: ${am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)}")
            appendLine("Feature low_latency: ${pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY)}")
            appendLine("Feature audio.pro: ${pm.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO)}")
            append("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        }
    }

    /** Last [maxBytes] of the log, for the in-app viewer. */
    fun readTail(maxBytes: Int = 24_000): String {
        val file = logFile ?: return ""
        if (nativeOk) {
            try {
                NativeBridge.nFlushLog()
            } catch (_: UnsatisfiedLinkError) {
                // fall through and read what is on disk
            }
        }
        return try {
            if (!file.exists()) return ""
            val length = file.length()
            file.inputStream().use { input ->
                if (length > maxBytes) input.skip(length - maxBytes)
                String(input.readBytes(), Charsets.UTF_8)
            }
        } catch (_: Exception) {
            ""
        }
    }

    /** Writes a single text file (device info + previous + current log) ready to be shared. */
    fun buildExportFile(context: Context): File {
        if (nativeOk) {
            try {
                NativeBridge.nFlushLog()
            } catch (_: UnsatisfiedLinkError) {
                // ignore
            }
        }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("cubase-live-log") }?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(dir, "cubase-live-log-$stamp.txt")

        val current = logFile
        val previous = current?.let { File(it.parentFile, it.name + ".1") }
        out.bufferedWriter().use { writer ->
            writer.appendLine("==== Cubase Live Mini log export $stamp ====")
            writer.appendLine(deviceSummary(context))
            writer.appendLine()
            if (previous != null && previous.exists()) {
                writer.appendLine("---- engine.log.1 (older) ----")
                previous.forEachLine { writer.appendLine(it) }
                writer.appendLine()
            }
            writer.appendLine("---- engine.log ----")
            if (current != null && current.exists()) current.forEachLine { writer.appendLine(it) }
        }
        return out
    }

    /** Share sheet intent for [buildExportFile]. */
    fun buildShareIntent(context: Context): Intent {
        val file = buildExportFile(context)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Cubase Live Mini - log lỗi")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Gửi log lỗi")
    }
}
