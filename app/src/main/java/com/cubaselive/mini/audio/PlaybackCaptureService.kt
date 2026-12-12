package com.cubaselive.mini.audio

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.cubaselive.mini.CubaseLiveApp
import com.cubaselive.mini.MainActivity
import com.cubaselive.mini.R
import com.cubaselive.mini.data.AppLog
import kotlin.math.abs
import kotlin.math.max

/**
 * Listens to what this app itself is playing (the embedded YouTube player) through Android's
 * playback-capture API and feeds it to the engine as the backing track. The engine uses it for
 * key detection and for the recording. Needs Android 10+ and the user's screen-capture consent,
 * which Android requires for any playback capture.
 */
class PlaybackCaptureService : Service() {

    @Volatile private var running = false
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.notif_capture_channel_name))
            .setDescription(getString(R.string.notif_capture_channel_desc))
            .build()
        NotificationManagerCompat.from(this).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val hub = (application as CubaseLiveApp).capture
        if (intent?.action != ACTION_START) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            hub.failed(MESSAGE_NEEDS_Q)
            stopSelf()
            return START_NOT_STICKY
        }
        hub.starting()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } catch (e: Exception) {
            AppLog.e("Capture", "startForeground failed", e)
            hub.failed("Không mở được dịch vụ thu âm thanh: ${e.message ?: e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        if (data == null) {
            hub.failed("Không nhận được quyền thu âm thanh")
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        begin(resultCode, data)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun begin(resultCode: Int, data: Intent) {
        val app = application as CubaseLiveApp
        val hub = app.capture
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val mp = manager.getMediaProjection(resultCode, data)
            projection = mp
            mp.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        AppLog.i("Capture", "Projection stopped by the system")
                        shutdown()
                        stopSelf()
                    }
                },
                Handler(Looper.getMainLooper()),
            )

            val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .addMatchingUid(Process.myUid())
                .build()

            val rate = app.engine.sampleRate
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val chunkFrames = max(rate / 100, 64)
            val minBytes = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val bufferBytes = max(minBytes, chunkFrames * 4 * 6)
            val rec = AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(config)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                throw IllegalStateException("AudioRecord not initialised")
            }
            record = rec
            rec.startRecording()
            running = true
            worker = Thread({ pump(rec, chunkFrames) }, "playback-capture").also { it.start() }
            hub.active()
            AppLog.i("Capture", "Playback capture started at $rate Hz")
        } catch (e: SecurityException) {
            AppLog.e("Capture", "Capture not permitted", e)
            hub.failed("Android không cho phép thu âm thanh. Hãy cấp quyền micro rồi thử lại.")
            shutdown()
            stopSelf()
        } catch (e: Exception) {
            AppLog.e("Capture", "Capture could not start", e)
            hub.failed("Không bắt đầu thu âm thanh được: ${e.message ?: e.javaClass.simpleName}")
            shutdown()
            stopSelf()
        }
    }

    private fun pump(rec: AudioRecord, chunkFrames: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val app = application as CubaseLiveApp
        val shorts = ShortArray(chunkFrames * 2)
        val floats = FloatArray(chunkFrames * 2)
        var peak = 0f
        var lastPublish = SystemClock.elapsedRealtime()
        while (running) {
            val read = rec.read(shorts, 0, shorts.size, AudioRecord.READ_BLOCKING)
            if (read < 0) {
                if (running) {
                    AppLog.e("Capture", "AudioRecord.read failed with $read")
                    Handler(Looper.getMainLooper()).post {
                        app.capture.failed("Luồng thu âm thanh bị ngắt")
                        shutdownKeepingFailure()
                        stopSelf()
                    }
                }
                return
            }
            val frames = read / 2
            if (frames == 0) continue
            val count = frames * 2
            for (i in 0 until count) {
                val v = shorts[i] * INT16_TO_FLOAT
                floats[i] = v
                val a = abs(v)
                if (a > peak) peak = a
            }
            app.engine.pushBacking(floats, frames)

            val now = SystemClock.elapsedRealtime()
            if (now - lastPublish >= LEVEL_INTERVAL_MS) {
                app.capture.setLevel(peak)
                peak = 0f
                lastPublish = now
            }
        }
    }

    private fun shutdown() {
        stopWorker()
        val hub = (application as CubaseLiveApp).capture
        if (hub.state.value.phase != CapturePhase.Failed) hub.idle() else hub.setLevel(0f)
    }

    private fun shutdownKeepingFailure() {
        stopWorker()
        (application as CubaseLiveApp).capture.setLevel(0f)
    }

    private fun stopWorker() {
        running = false
        worker?.let {
            if (it !== Thread.currentThread()) runCatching { it.join(500) }
        }
        worker = null
        record?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        record = null
        val mp = projection
        projection = null
        if (mp != null) runCatching { mp.stop() }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, PlaybackCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(getString(R.string.notif_capture_title))
            .setContentText(getString(R.string.notif_capture_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.notif_action_stop), stop)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "playback_capture"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_START = "com.cubaselive.mini.action.CAPTURE_START"
        private const val ACTION_STOP = "com.cubaselive.mini.action.CAPTURE_STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val LEVEL_INTERVAL_MS = 100L
        private const val INT16_TO_FLOAT = 1f / 32768f
        const val MESSAGE_NEEDS_Q = "Thu âm thanh YouTube cần Android 10 trở lên"

        val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, PlaybackCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PlaybackCaptureService::class.java))
        }
    }
}
