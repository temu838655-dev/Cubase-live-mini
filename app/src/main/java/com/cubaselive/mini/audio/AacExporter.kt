package com.cubaselive.mini.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile

/** Encodes the 16-bit PCM WAV written by the native recorder into an AAC-LC .m4a file. */
object AacExporter {
    private const val TIMEOUT_US = 10_000L
    private const val CHUNK_BYTES = 8192

    private class WavInfo(val sampleRate: Int, val channels: Int, val dataOffset: Long, val dataBytes: Long)

    fun encodeWavToM4a(wav: File, out: File, bitrate: Int = 320_000): Result<File> = runCatching {
        val info = readWavInfo(wav)
        encode(wav, out, info, bitrate)
        out
    }.onFailure { out.delete() }

    private fun readWavInfo(file: File): WavInfo {
        RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(12)
            raf.readFully(head)
            require(String(head, 0, 4, Charsets.US_ASCII) == "RIFF" && String(head, 8, 4, Charsets.US_ASCII) == "WAVE") {
                "Không phải file WAV"
            }
            var sampleRate = 0
            var channels = 0
            var bits = 0
            while (raf.filePointer + 8 <= raf.length()) {
                val chunkHeader = ByteArray(8)
                raf.readFully(chunkHeader)
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = le32(chunkHeader, 4)
                when (id) {
                    "fmt " -> {
                        val fmt = ByteArray(size.toInt().coerceAtMost(40))
                        raf.readFully(fmt)
                        require(le16(fmt, 0) == 1) { "AAC chỉ hỗ trợ WAV PCM 16-bit" }
                        channels = le16(fmt, 2)
                        sampleRate = le32(fmt, 4).toInt()
                        bits = le16(fmt, 14)
                        val skip = size - fmt.size
                        if (skip > 0) raf.seek(raf.filePointer + skip)
                    }
                    "data" -> {
                        require(bits == 16 && channels in 1..2 && sampleRate > 0) { "Định dạng WAV không hợp lệ" }
                        val available = raf.length() - raf.filePointer
                        return WavInfo(sampleRate, channels, raf.filePointer, minOf(size, available))
                    }
                    else -> raf.seek(raf.filePointer + size + (size and 1L))
                }
            }
        }
        error("Không tìm thấy dữ liệu âm thanh trong WAV")
    }

    private fun encode(wav: File, out: File, info: WavInfo, bitrate: Int) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, info.sampleRate, info.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES * 2)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val frameBytes = info.channels * 2
            val buffer = ByteArray(CHUNK_BYTES)
            val bufferInfo = MediaCodec.BufferInfo()
            var remaining = info.dataBytes
            var framesQueued = 0L
            var trackIndex = -1
            var inputDone = false
            var outputDone = false

            RandomAccessFile(wav, "r").use { input ->
                input.seek(info.dataOffset)
                while (!outputDone) {
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIndex >= 0) {
                            val inBuffer = codec.getInputBuffer(inIndex)!!
                            var want = minOf(inBuffer.capacity().toLong(), buffer.size.toLong(), remaining).toInt()
                            want -= want % frameBytes
                            val read = if (want > 0) input.read(buffer, 0, want) else -1
                            val ptsUs = framesQueued * 1_000_000L / info.sampleRate
                            if (read <= 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                inBuffer.clear()
                                inBuffer.put(buffer, 0, read)
                                codec.queueInputBuffer(inIndex, 0, read, ptsUs, 0)
                                remaining -= read
                                framesQueued += read / frameBytes
                            }
                        }
                    }

                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            val outBuffer = codec.getOutputBuffer(outIndex)!!
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bufferInfo.size = 0
                            if (bufferInfo.size > 0 && muxerStarted) {
                                outBuffer.position(bufferInfo.offset)
                                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, outBuffer, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                        }
                    }
                }
            }
        } finally {
            try {
                codec.stop()
            } catch (_: IllegalStateException) {
                // already stopped
            }
            codec.release()
            if (muxer != null) {
                try {
                    if (muxerStarted) muxer.stop()
                } catch (_: IllegalStateException) {
                    // nothing was written
                }
                muxer.release()
            }
        }
    }

    private fun le16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or ((b[o + 3].toLong() and 0xFF) shl 24)
}
