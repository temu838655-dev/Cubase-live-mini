package com.cubaselive.mini.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.cubaselive.mini.data.AppLog
import com.cubaselive.mini.ui.theme.UiText
import java.io.File

/** Opens the system share sheet for a finished recording. */
fun shareRecording(context: Context, file: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = if (file.extension.equals("m4a", ignoreCase = true)) "audio/mp4" else "audio/wav"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, UiText.SHARE))
    } catch (e: IllegalArgumentException) {
        AppLog.e("Share", "File is outside the FileProvider paths: ${file.absolutePath}", e)
    } catch (e: ActivityNotFoundException) {
        AppLog.e("Share", "No app can share ${file.name}", e)
    }
}
