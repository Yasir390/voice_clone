package app.voxly.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Process-wide owner of the Pocket TTS model (via sherpa-onnx / ONNX Runtime).
 *
 * - Shared by the Flutter UI bridge and the Android system TTS service.
 * - All inference is serialised by [genLock]; the model is loaded lazily and
 *   released after [IDLE_RELEASE_MS] of inactivity to give RAM back to the OS.
 */
class VoxlyEngine private constructor(context: Context) {

    enum class Status { IDLE, LOADING, READY, FAILED }

    data class State(val status: Status, val error: String? = null, val loadMs: Long = 0) {
        fun toMap(): Map<String, Any?> = mapOf("status" to status.name.lowercase(), "error" to error, "loadMs" to loadMs)
    }

    fun interface Listener { fun onEngineState(state: State) }

    private val app = context.applicationContext
    val prefs = Prefs(app)
    val voices = VoiceStore(app)
    val clips = ClipStore(app)

    private val genLock = ReentrantLock(true)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile private var tts: OfflineTts? = null
    @Volatile var state: State = State(Status.IDLE); private set
    private val activeJobs = java.util.concurrent.atomic.AtomicInteger(0)

    val sampleRate: Int get() = tts?.sampleRate() ?: SAMPLE_RATE

    fun addListener(l: Listener) { listeners += l; l.onEngineState(state) }
    fun removeListener(l: Listener) { listeners -= l }

    private fun setState(s: State) {
        state = s
        main.post { listeners.forEach { it.onEngineState(s) } }
    }

    fun isModelInstalled(): Boolean =
        runCatching { app.assets.list("pocket")?.contains(MODEL_FILES.lmMain) == true }.getOrDefault(false)

    /** Loads the model if needed (blocking). Safe to call from any background thread. */
    fun ensureLoaded(): OfflineTts {
        tts?.let { return it }
        return genLock.withLock {
            tts ?: load()
        }
    }

    private fun load(): OfflineTts {
        setState(State(Status.LOADING))
        cancelIdleRelease()
        if (!isModelInstalled()) {
            val msg = "MODEL_MISSING"
            setState(State(Status.FAILED, msg))
            throw IllegalStateException(msg)
        }
        val t0 = SystemClock.elapsedRealtime()
        try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    pocket = OfflineTtsPocketModelConfig(
                        lmFlow = "pocket/${MODEL_FILES.lmFlow}",
                        lmMain = "pocket/${MODEL_FILES.lmMain}",
                        encoder = "pocket/${MODEL_FILES.encoder}",
                        decoder = "pocket/${MODEL_FILES.decoder}",
                        textConditioner = "pocket/${MODEL_FILES.textConditioner}",
                        vocabJson = "pocket/${MODEL_FILES.vocab}",
                        tokenScoresJson = "pocket/${MODEL_FILES.tokenScores}",
                        voiceEmbeddingCacheCapacity = 32,
                    ),
                    numThreads = resolveThreads(),
                    debug = false,
                    provider = prefs.provider,
                ),
                maxNumSentences = 1,
                silenceScale = 1.0f,
            )
            val engine = OfflineTts(app.assets, config)
            tts = engine
            val ms = SystemClock.elapsedRealtime() - t0
            Log.i(TAG, "Pocket TTS loaded in ${ms}ms, threads=${resolveThreads()}, provider=${prefs.provider}, sr=${engine.sampleRate()}")
            setState(State(Status.READY, loadMs = ms))
            scheduleIdleRelease()
            return engine
        } catch (t: Throwable) {
            Log.e(TAG, "Model load failed", t)
            setState(State(Status.FAILED, t.message ?: t.javaClass.simpleName))
            throw t
        }
    }

    /** Releases and reloads the model (e.g. after the thread count setting changed). */
    fun reload() {
        genLock.withLock {
            tts?.release(); tts = null
            setState(State(Status.IDLE))
        }
        runCatching { ensureLoaded() }
    }

    /**
     * Generates speech for [text] with the reference voice [voiceId], streaming chunks
     * to [onChunk]. Blocks the calling thread. Returns false if cancelled.
     */
    fun generate(
        text: String,
        voiceId: String,
        quality: Int = prefs.quality,
        temperature: Float = prefs.temperature,
        isCancelled: () -> Boolean,
        onChunk: (FloatArray) -> Unit,
    ): Boolean {
        activeJobs.incrementAndGet()
        cancelIdleRelease()
        try {
            val engine = ensureLoaded()
            val ref = voices.reference(voiceId)
            val cfg = GenerationConfig(
                silenceScale = 1.0f,
                speed = 1.0f,
                referenceAudio = ref.samples,
                referenceSampleRate = ref.sampleRate,
                numSteps = quality.coerceIn(1, 4),
                extra = mapOf(
                    "temperature" to temperature.toString(),
                    "max_reference_audio_len" to "16", // prompts are prepared to <= 15 s ending on a pause
                    "max_char_in_sentence" to "240",
                    "min_char_in_sentence" to "12",
                    "max_frames" to "900",
                ),
            )
            val callback = ChunkCallback(isCancelled, onChunk)
            genLock.withLock {
                if (isCancelled()) return false
                val t0 = SystemClock.elapsedRealtime()
                val out = engine.generateWithConfigAndCallback(text, cfg, callback)
                val ms = SystemClock.elapsedRealtime() - t0
                val audioMs = out.samples.size * 1000L / out.sampleRate
                Log.i(
                    TAG,
                    "gen chars=${text.length} threads=${resolveThreads()} steps=${cfg.numSteps} " +
                        "first=${callback.firstChunkMs(t0)}ms total=${ms}ms audio=${audioMs}ms " +
                        "rtf=${"%.2f".format(audioMs.toFloat() / ms.coerceAtLeast(1))} " +
                        "chunks=${callback.chunks} learnedRtf=${"%.2f".format(prefs.rtf)}",
                )
                if (!callback.cancelled) prefs.recordSpeed(text.length, audioMs, ms)
            }
            return !callback.cancelled
        } finally {
            activeJobs.decrementAndGet()
            scheduleIdleRelease()
        }
    }

    /**
     * Per-voice output matcher for cloned voices (tone EQ + pitch). Null for built-in or
     * not-yet-calibrated voices. Feed every generated chunk through [VoiceMatcher.process]
     * and append [VoiceMatcher.flush] at the end.
     */
    fun matcher(voiceId: String): VoiceMatcher? {
        val v = voices.find(voiceId) ?: return null
        if (v.builtin || v.eq == null) return null
        return VoiceMatcher(
            VoiceMatch.Filter(v.eq.toFloatArray(), sampleRate).takeUnless { it.isIdentity },
            v.pitch?.let { VoiceMatch.PitchShifter(sampleRate, it) },
        )
    }

    class VoiceMatcher(private val eq: VoiceMatch.Filter?, private val pitch: VoiceMatch.PitchShifter?) {
        fun process(chunk: FloatArray): FloatArray {
            val toned = eq?.process(chunk) ?: chunk
            return pitch?.process(toned) ?: toned
        }
        fun flush(): FloatArray = pitch?.flush() ?: FloatArray(0)
    }

    /**
     * Learns the tone-matching EQ for a cloned voice from audio the model generated with it
     * (a dedicated calibration sentence, or the first real request for older voices).
     */
    fun learnToneMatch(voiceId: String, generated: PcmAudio): Boolean {
        val v = voices.find(voiceId) ?: return false
        if (v.builtin || generated.durationMs < 2500) return false
        val ref = voices.speakerRecording(voiceId) ?: return false
        val eq = VoiceMatch.computeEq(ref, generated)
        val pitch = VoiceMatch.pitchRatio(ref, generated)
        voices.setEq(voiceId, eq, pitch)
        Log.i(TAG, "voice match for $voiceId: eq=${eq.joinToString { "%.1f".format(it) }} pitch=$pitch")
        return true
    }

    /** Generates the calibration sentence for a new cloned voice and stores its EQ. Blocking. */
    fun calibrateVoice(voiceId: String) {
        val buf = FloatBuffer(sampleRate * 8)
        val ok = runCatching {
            generate(VoiceMatch.CALIBRATION_TEXT, voiceId, isCancelled = { false }) { buf.append(it) }
        }.getOrDefault(false)
        if (ok) learnToneMatch(voiceId, PcmAudio(buf.toArray(), sampleRate))
    }

    /** Pre-computes the voice embedding + warms ONNX Runtime so the first real request is fast. */
    fun warmUp(voiceId: String = prefs.defaultVoice) {
        runCatching { generate("Hi.", voiceId, quality = 1, isCancelled = { false }) { } }
    }

    private val idleRelease = Runnable {
        if (activeJobs.get() == 0 && genLock.tryLock()) {
            try {
                tts?.release(); tts = null
                setState(State(Status.IDLE))
                Log.i(TAG, "Model released after idle timeout")
            } finally { genLock.unlock() }
        }
    }

    private fun scheduleIdleRelease() { main.removeCallbacks(idleRelease); main.postDelayed(idleRelease, IDLE_RELEASE_MS) }
    private fun cancelIdleRelease() = main.removeCallbacks(idleRelease)

    /** Keep the model resident while the UI is in the foreground. */
    fun keepAlive() = scheduleIdleRelease()

    private fun resolveThreads(): Int {
        val user = prefs.threads
        if (user > 0) return user
        return autoThreads
    }

    /**
     * One ORT thread per "big" core. Measured on a 2×A75 + 6×A55 phone: 2 and 4 threads
     * are equally fast (little cores add nothing to the small sequential matmuls), so 2
     * halves CPU/battery use. Phones with 4 fast cores get 4. Bounded to [2, 4].
     */
    private val autoThreads: Int by lazy {
        val freqs = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { cpu ->
            runCatching {
                java.io.File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }
        val big = if (freqs.isEmpty() || freqs.distinct().size == 1) {
            Runtime.getRuntime().availableProcessors()
        } else {
            val slowest = freqs.min()
            freqs.count { it > slowest }
        }
        big.coerceIn(2, 4)
    }

    private object MODEL_FILES {
        const val lmFlow = "lm_flow.int8.onnx"
        const val lmMain = "lm_main.int8.onnx"
        const val encoder = "encoder.onnx"
        const val decoder = "decoder.int8.onnx"
        const val textConditioner = "text_conditioner.onnx"
        const val vocab = "vocab.json"
        const val tokenScores = "token_scores.json"
    }

    companion object {
        private const val TAG = "VoxlyEngine"
        const val SAMPLE_RATE = 24_000
        private const val IDLE_RELEASE_MS = 4 * 60_000L

        @Volatile private var instance: VoxlyEngine? = null

        fun get(context: Context): VoxlyEngine =
            instance ?: synchronized(this) { instance ?: VoxlyEngine(context).also { instance = it } }
    }
}
