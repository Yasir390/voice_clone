package app.voxly.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * Settings shared by the Flutter UI and the system TTS service.
 * Stored natively so the TTS service works without starting Flutter.
 */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("voxly", Context.MODE_PRIVATE)

    var defaultVoice: String
        get() = sp.getString(K_VOICE, VoiceStore.DEFAULT_VOICE) ?: VoiceStore.DEFAULT_VOICE
        set(v) = sp.edit().putString(K_VOICE, v).apply()

    /** Flow-matching (LSD) steps: 1 = fastest; higher = slightly cleaner, slower. */
    var quality: Int
        get() = sp.getInt(K_QUALITY, 1)
        set(v) = sp.edit().putInt(K_QUALITY, v.coerceIn(1, 4)).apply()

    /** Sampling temperature: lower = steadier, higher = more expressive. */
    var temperature: Float
        get() = sp.getFloat(K_TEMP, 0.7f)
        set(v) = sp.edit().putFloat(K_TEMP, v.coerceIn(0.2f, 1.2f)).apply()

    var speed: Float
        get() = sp.getFloat(K_SPEED, 1.0f)
        set(v) = sp.edit().putFloat(K_SPEED, v.coerceIn(0.5f, 2.0f)).apply()

    /** 0 = automatic. */
    var threads: Int
        get() = sp.getInt(K_THREADS, 0)
        set(v) = sp.edit().putInt(K_THREADS, v.coerceIn(0, 8)).apply()

    /** ONNX Runtime execution provider ("cpu" or "xnnpack"). */
    var provider: String
        get() = sp.getString(K_PROVIDER, "cpu") ?: "cpu"
        set(v) = sp.edit().putString(K_PROVIDER, v).apply()

    /**
     * Learned device speed: seconds of audio produced per second of compute (EMA).
     * Drives adaptive pre-buffering so playback is gap-free on slow phones and
     * instant on fast ones. Starts conservative until the first real measurement.
     */
    var rtf: Float
        get() = sp.getFloat(K_RTF, 0.8f)
        set(v) = sp.edit().putFloat(K_RTF, v).apply()

    /** Learned audio duration per input character (EMA), used to estimate total length. */
    var msPerChar: Float
        get() = sp.getFloat(K_MS_PER_CHAR, 55f)
        set(v) = sp.edit().putFloat(K_MS_PER_CHAR, v).apply()

    fun recordSpeed(chars: Int, audioMs: Long, genMs: Long) {
        if (audioMs < 1200 || genMs <= 0 || chars <= 0) return // too short to be meaningful
        val r = audioMs.toFloat() / genMs
        rtf = rtf * 0.6f + r * 0.4f
        msPerChar = msPerChar * 0.7f + (audioMs.toFloat() / chars) * 0.3f
    }

    var themeMode: String
        get() = sp.getString(K_THEME, "system") ?: "system"
        set(v) = sp.edit().putString(K_THEME, v).apply()

    var onboarded: Boolean
        get() = sp.getBoolean(K_ONBOARDED, false)
        set(v) = sp.edit().putBoolean(K_ONBOARDED, v).apply()

    fun toMap(): Map<String, Any> = mapOf(
        K_VOICE to defaultVoice,
        K_QUALITY to quality,
        K_TEMP to temperature.toDouble(),
        K_SPEED to speed.toDouble(),
        K_THREADS to threads,
        K_THEME to themeMode,
        K_ONBOARDED to onboarded,
    )

    /** Applies a partial update from Flutter. Returns true if the engine must reload. */
    fun update(values: Map<*, *>): Boolean {
        var reload = false
        values[K_VOICE]?.let { defaultVoice = it as String }
        values[K_QUALITY]?.let { quality = (it as Number).toInt() }
        values[K_TEMP]?.let { temperature = (it as Number).toFloat() }
        values[K_SPEED]?.let { speed = (it as Number).toFloat() }
        values[K_THEME]?.let { themeMode = it as String }
        values[K_ONBOARDED]?.let { onboarded = it as Boolean }
        values[K_THREADS]?.let {
            val t = (it as Number).toInt()
            if (t != threads) { threads = t; reload = true }
        }
        return reload
    }

    companion object {
        const val K_VOICE = "defaultVoice"
        const val K_QUALITY = "quality"
        const val K_TEMP = "temperature"
        const val K_SPEED = "speed"
        const val K_THREADS = "threads"
        const val K_THEME = "themeMode"
        const val K_ONBOARDED = "onboarded"
        const val K_PROVIDER = "provider"
        const val K_RTF = "rtf"
        const val K_MS_PER_CHAR = "msPerChar"
    }
}
