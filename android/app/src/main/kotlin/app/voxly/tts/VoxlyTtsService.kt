package app.voxly.tts

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import app.voxly.audio.TimeStretcher
import app.voxly.engine.AudioIO
import app.voxly.engine.VoxlyEngine
import java.util.Locale

/**
 * Android system text-to-speech engine backed by Pocket TTS.
 * Runs without Flutter: screen readers, e-book apps, Maps etc. can speak with
 * any Voxly voice (including the user's cloned voices).
 */
class VoxlyTtsService : TextToSpeechService() {

    private lateinit var engine: VoxlyEngine
    @Volatile private var stopRequested = false

    override fun onCreate() {
        super.onCreate()
        engine = VoxlyEngine.get(this)
    }

    // ------------------------------------------------------------- languages

    override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
        if (!isEnglish(lang)) return TextToSpeech.LANG_NOT_SUPPORTED
        return when (country.orEmpty().uppercase()) {
            "", "USA", "US", "GBR", "GB" -> if (country.isNullOrEmpty()) TextToSpeech.LANG_AVAILABLE else TextToSpeech.LANG_COUNTRY_AVAILABLE
            else -> TextToSpeech.LANG_AVAILABLE
        }
    }

    override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

    override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int =
        onIsLanguageAvailable(lang, country, variant)

    private fun isEnglish(lang: String?) = lang != null && (lang.equals("eng", true) || lang.equals("en", true))

    // ---------------------------------------------------------------- voices

    override fun onGetVoices(): List<Voice> = engine.voices.all().map { v ->
        Voice(
            v.id, Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_NORMAL, false,
            setOf(if (v.gender.isEmpty()) "custom" else v.gender),
        )
    }

    override fun onIsValidVoiceName(voiceName: String?): Int =
        if (voiceName != null && engine.voices.find(voiceName) != null) TextToSpeech.SUCCESS else TextToSpeech.ERROR

    override fun onLoadVoice(voiceName: String?): Int = onIsValidVoiceName(voiceName)

    override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String? =
        if (isEnglish(lang)) engine.prefs.defaultVoice else null

    // ------------------------------------------------------------- synthesis

    override fun onStop() { stopRequested = true }

    override fun onSynthesizeText(request: SynthesisRequest, callback: SynthesisCallback) {
        stopRequested = false
        val text = request.charSequenceText?.toString() ?: request.text.orEmpty()
        if (!isEnglish(request.language)) { callback.error(TextToSpeech.ERROR_INVALID_REQUEST); return }

        val sampleRate = VoxlyEngine.SAMPLE_RATE
        if (callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) return
        if (text.isBlank()) { callback.done(); return }

        val voiceId = request.voiceName?.takeIf { engine.voices.find(it) != null } ?: engine.prefs.defaultVoice
        // Android passes 100 = normal rate. Multiply by the user's in-app preference.
        val rate = (request.speechRate / 100f * engine.prefs.speed).coerceIn(0.5f, 3f)
        val stretcher = TimeStretcher(sampleRate, rate)
        val tone = engine.matcher(voiceId)
        val maxBytes = callback.maxBufferSize

        fun deliver(samples: FloatArray): Boolean {
            if (samples.isEmpty()) return true
            val bytes = AudioIO.toPcm16Bytes(samples)
            var off = 0
            while (off < bytes.size) {
                if (stopRequested) return false
                val len = minOf(maxBytes, bytes.size - off)
                if (callback.audioAvailable(bytes, off, len) != TextToSpeech.SUCCESS) return false
                off += len
            }
            return true
        }

        try {
            var deliveryFailed = false
            val ok = engine.generate(text, voiceId, isCancelled = { stopRequested || deliveryFailed }) { chunk ->
                if (!deliver(stretcher.process(tone?.process(chunk) ?: chunk))) deliveryFailed = true
            }
            if (ok && !deliveryFailed) {
                tone?.flush()?.let { deliver(stretcher.process(it)) }
                deliver(stretcher.flush())
            }
            if (stopRequested) callback.error(TextToSpeech.ERROR_SERVICE) else callback.done()
        } catch (t: Throwable) {
            Log.e("VoxlyTtsService", "synthesis failed", t)
            callback.error(TextToSpeech.ERROR_SYNTHESIS)
        }
    }
}
