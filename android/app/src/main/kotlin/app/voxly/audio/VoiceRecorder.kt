package app.voxly.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import app.voxly.engine.FloatBuffer
import app.voxly.engine.PcmAudio
import kotlin.math.max
import kotlin.math.sqrt

/** Records a short mono voice sample for cloning, reporting live input levels. */
class VoiceRecorder(
    private val context: android.content.Context,
    private val maxSeconds: Int = 30,
    private val onLevel: (level: Float, elapsedMs: Long) -> Unit,
    private val onAutoStop: () -> Unit,
) {
    val sampleRate = 48_000
    private val buffer = FloatBuffer(sampleRate * maxSeconds)
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    /** Which AudioSource was used (logged for diagnostics). */
    var source = -1; private set

    @SuppressLint("MissingPermission") // checked by the bridge before calling
    fun start() {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Cloning needs the voice's true timbre: prefer the UNPROCESSED source (no AGC, no noise
        // suppression, flat response). Fallback VOICE_RECOGNITION also skips AGC on most phones.
        // No NoiseSuppressor: it removes exactly the high-frequency detail that identifies a voice.
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        val unprocessed = am.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = buildList {
            if (unprocessed) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            add(MediaRecorder.AudioSource.MIC)
        }
        var rec: AudioRecord? = null
        for (src in sources) {
            val r = runCatching {
                AudioRecord(src, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 2, sampleRate / 5 * 2))
            }.getOrNull()
            if (r != null && r.state == AudioRecord.STATE_INITIALIZED) { rec = r; source = src; break }
            r?.release()
        }
        val active: AudioRecord = rec ?: error("Microphone unavailable")
        record = active
        running = true
        active.startRecording()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val pcm = ShortArray(sampleRate / 20) // 50 ms
            val maxFrames = sampleRate * maxSeconds
            while (running) {
                val n = active.read(pcm, 0, pcm.size)
                if (n <= 0) continue
                val f = FloatArray(n) { pcm[it] / 32768f }
                buffer.append(f)
                var acc = 0.0
                for (v in f) acc += v * v
                val level = (sqrt(acc / n) * 6).toFloat().coerceIn(0f, 1f)
                onLevel(level, buffer.size * 1000L / sampleRate)
                if (buffer.size >= maxFrames) { running = false; onAutoStop() }
            }
        }, "voxly-rec").apply { start() }
    }

    fun stop(): PcmAudio {
        running = false
        thread?.join(500)
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        return PcmAudio(buffer.toArray(), sampleRate)
    }
}
