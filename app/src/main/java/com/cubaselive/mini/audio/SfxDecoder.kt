package com.cubaselive.mini.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

class DecodedSfx(
    val pcm: FloatArray,
    val frames: Int,
    val channels: Int,
    val sampleRate: Int,
)

/** Decodes a short audio file (mp3, aac, ogg, wav, ...) to float PCM for a pad slot. */
object SfxDecoder {
    const val MAX_SECONDS = 15
    private const val TIMEOUT_US = 10_000L
    private const val TARGET_PEAK = 0.9f

    fun decode(path: String): Result<DecodedSfx> = runCatching { decodeOrThrow(path) }

    private fun decodeOrThrow(path: String): DecodedSfx {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(path)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                if (candidate.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i
                    format = candidate
                    break
                }
            }
            if (track < 0 || format == null) throw IllegalArgumentException("File không có âm thanh")
            extractor.selectTrack(track)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: throw IllegalArgumentException("Không rõ định dạng")
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var floatPcm = false

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()

                var samples = FloatArray(rate * channels)
                var count = 0
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false

                while (!outputDone) {
                    if (!inputDone) {
                        val index = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (index >= 0) {
                            val input = codec.getInputBuffer(index) ?: throw IllegalStateException("Không có bộ đệm giải mã")
                            val size = extractor.readSampleData(input, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (out >= 0) {
                        if (info.size > 0) {
                            val buffer = codec.getOutputBuffer(out) ?: throw IllegalStateException("Không đọc được dữ liệu giải mã")
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            buffer.order(ByteOrder.nativeOrder())
                            val n = if (floatPcm) info.size / 4 else info.size / 2
                            val limit = MAX_SECONDS * rate * channels
                            val take = minOf(n, max(0, limit - count))
                            if (count + take > samples.size) {
                                samples = samples.copyOf(max(samples.size * 2, count + take))
                            }
                            if (floatPcm) {
                                val view = buffer.asFloatBuffer()
                                for (i in 0 until take) samples[count + i] = view.get(i)
                            } else {
                                val view = buffer.asShortBuffer()
                                for (i in 0 until take) samples[count + i] = view.get(i) / 32768f
                            }
                            count += take
                        }
                        codec.releaseOutputBuffer(out, false)
                        val ended = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (ended || count >= MAX_SECONDS * rate * channels) outputDone = true
                    } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val changed = codec.outputFormat
                        channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        rate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        floatPcm = changed.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            changed.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                }

                val frames = count / channels
                if (frames <= 0) throw IllegalArgumentException("File âm thanh trống")
                val pcm = samples.copyOf(frames * channels)
                var peak = 0f
                for (v in pcm) peak = max(peak, abs(v))
                if (peak > 0.0001f) {
                    val gain = TARGET_PEAK / peak
                    for (i in pcm.indices) pcm[i] *= gain
                }
                return DecodedSfx(pcm, frames, channels, rate)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }
}
