package app.voxly.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Mono float PCM in [-1, 1]. */
class PcmAudio(val samples: FloatArray, val sampleRate: Int) {
    val durationMs: Long get() = if (sampleRate == 0) 0 else samples.size * 1000L / sampleRate
}

/** Growable float buffer without boxing; used to accumulate streamed TTS output. */
class FloatBuffer(initial: Int = 24_000 * 10) {
    @Volatile var data = FloatArray(initial); private set
    @Volatile var size = 0; private set

    @Synchronized
    fun append(chunk: FloatArray) {
        if (size + chunk.size > data.size) {
            data = data.copyOf(max(data.size * 2, size + chunk.size))
        }
        System.arraycopy(chunk, 0, data, size, chunk.size)
        size += chunk.size
    }

    @Synchronized
    fun toArray(): FloatArray = data.copyOf(size)

    /** RMS level (0..1, perceptually scaled) of the window centred on [pos]. */
    fun levelAt(pos: Int, window: Int = 960): Float {
        val d = data
        val n = size
        if (n == 0) return 0f
        val from = (pos - window / 2).coerceIn(0, n)
        val to = (from + window).coerceAtMost(n)
        if (to <= from) return 0f
        var acc = 0.0
        for (i in from until to) acc += d[i] * d[i]
        val rms = sqrt(acc / (to - from)).toFloat()
        return (rms * 4.5f).coerceIn(0f, 1f)
    }
}

object AudioIO {

    // ---------------------------------------------------------------- WAV read

    fun readWav(input: InputStream): PcmAudio = input.use { readWavBytes(it.readBytes()) }

    fun readWav(file: File): PcmAudio = readWavBytes(file.readBytes())

    private fun readWavBytes(bytes: ByteArray): PcmAudio {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            "Not a WAV file"
        }
        var pos = 12
        var format = 1
        var channels = 1
        var sampleRate = 24_000
        var bits = 16
        var dataOffset = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = bb.getInt(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    format = bb.getShort(body).toInt() and 0xffff
                    channels = bb.getShort(body + 2).toInt()
                    sampleRate = bb.getInt(body + 4)
                    bits = bb.getShort(body + 14).toInt()
                    if (format == 0xFFFE && size >= 26) format = bb.getShort(body + 24).toInt() and 0xffff
                }
                "data" -> {
                    dataOffset = body
                    dataSize = min(size, bytes.size - body)
                }
            }
            if (dataOffset >= 0) break
            pos = body + size + (size and 1)
        }
        require(dataOffset >= 0) { "WAV has no data chunk" }
        val bytesPerSample = bits / 8
        val frames = dataSize / (bytesPerSample * channels)
        val out = FloatArray(frames)
        for (f in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) {
                val o = dataOffset + (f * channels + c) * bytesPerSample
                acc += when {
                    format == 3 && bits == 32 -> bb.getFloat(o)
                    bits == 16 -> bb.getShort(o) / 32768f
                    bits == 24 -> ((bytes[o].toInt() and 0xff) or ((bytes[o + 1].toInt() and 0xff) shl 8) or
                        (bytes[o + 2].toInt() shl 16)) / 8388608f
                    bits == 32 -> bb.getInt(o) / 2147483648f
                    bits == 8 -> ((bytes[o].toInt() and 0xff) - 128) / 128f
                    else -> 0f
                }
            }
            out[f] = acc / channels
        }
        return PcmAudio(out, sampleRate)
    }

    // --------------------------------------------------------------- WAV write

    fun writeWav(file: File, samples: FloatArray, sampleRate: Int, count: Int = samples.size) {
        file.parentFile?.mkdirs()
        val dataBytes = count * 2
        val tmp = File(file.parentFile, file.name + ".part")
        BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { os ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
                putInt(sampleRate); putInt(sampleRate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(dataBytes)
            }
            os.write(header.array())
            val chunk = ByteBuffer.allocate(8192 * 2).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < count) {
                chunk.clear()
                val end = min(count, i + 8192)
                for (j in i until end) chunk.putShort(floatToPcm16(samples[j]))
                os.write(chunk.array(), 0, chunk.position())
                i = end
            }
        }
        if (file.exists()) file.delete()
        tmp.renameTo(file)
    }

    fun floatToPcm16(v: Float): Short = (v.coerceIn(-1f, 1f) * 32767f).toInt().toShort()

    fun toPcm16Bytes(samples: FloatArray, from: Int = 0, to: Int = samples.size): ByteArray {
        val out = ByteArray((to - from) * 2)
        var k = 0
        for (i in from until to) {
            val s = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            out[k++] = (s and 0xff).toByte()
            out[k++] = ((s shr 8) and 0xff).toByte()
        }
        return out
    }

    // ---------------------------------------------------- decode any audio uri

    /** Decodes MP3/M4A/AAC/OGG/FLAC/WAV… to mono float using the platform codecs. */
    fun decode(context: Context, uri: Uri, maxSeconds: Int = 60): PcmAudio {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, uri, null)
        try {
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track found")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            var sampleRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inFormat, null, null, 0)
            codec.start()
            val out = FloatBuffer(sampleRate * 10)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxFrames = sampleRate.toLong() * maxSeconds
            try {
                while (!outputDone && out.size < maxFrames) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        outIdx >= 0 -> {
                            val buf = codec.getOutputBuffer(outIdx)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            out.append(interleavedToMono(buf, channels, pcmEncoding))
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
            } finally {
                codec.stop(); codec.release()
            }
            return PcmAudio(out.toArray(), sampleRate)
        } finally {
            extractor.release()
        }
    }

    private fun interleavedToMono(buf: ByteBuffer, channels: Int, encoding: Int): FloatArray {
        val ch = max(1, channels)
        return if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val fb = buf.asFloatBuffer()
            val frames = fb.remaining() / ch
            FloatArray(frames) { f -> var a = 0f; for (c in 0 until ch) a += fb.get(f * ch + c); a / ch }
        } else {
            val sb = buf.asShortBuffer()
            val frames = sb.remaining() / ch
            FloatArray(frames) { f -> var a = 0f; for (c in 0 until ch) a += sb.get(f * ch + c) / 32768f; a / ch }
        }
    }

    // ------------------------------------------------- reference voice cleanup

    /** Voice-cloning prompt preparation — see [VoiceProcessing]. */
    fun prepareReference(audio: PcmAudio): PcmAudio = VoiceProcessing.prepare(audio)
}
