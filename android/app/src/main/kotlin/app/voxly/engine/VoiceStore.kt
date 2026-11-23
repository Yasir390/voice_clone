package app.voxly.engine

import android.content.Context
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class VoiceInfo(
    val id: String,
    val name: String,
    val gender: String,      // "female" | "male" | ""
    val accent: String,
    val tagline: String,
    val builtin: Boolean,
    val createdAt: Long = 0,
    /** Tone-matching EQ (dB per [VoiceMatch.CENTERS] band); null = not calibrated yet. */
    val eq: List<Float>? = null,
    /** Pitch correction ratio (speaker / model); null = none needed or not calibrated. */
    val pitch: Float? = null,
) {
    fun toMap(): Map<String, Any> = mapOf(
        "id" to id, "name" to name, "gender" to gender, "accent" to accent,
        "tagline" to tagline, "builtin" to builtin, "createdAt" to createdAt,
        "toneMatched" to (eq != null),
    )
}

/**
 * Built-in voices (bundled reference clips) + user-cloned voices (stored in filesDir).
 * Only voices licensed for commercial use (CC0 / CC-BY 4.0) are bundled.
 */
class VoiceStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "voices").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    private val refCache = LruCache<String, PcmAudio>(8)

    @Volatile private var custom: List<VoiceInfo> = loadCustom()

    fun all(): List<VoiceInfo> = BUILTIN + custom

    fun find(id: String): VoiceInfo? = all().firstOrNull { it.id == id }

    /** Reference audio for [id], falling back to the default voice. Cached. */
    fun reference(id: String): PcmAudio {
        refCache.get(id)?.let { return it }
        val audio = runCatching { loadReference(id) }.getOrNull()
            ?: return if (id != DEFAULT_VOICE) reference(DEFAULT_VOICE) else error("Default voice missing")
        refCache.put(id, audio)
        return audio
    }

    private fun loadReference(id: String): PcmAudio = when {
        // Kyutai's clips are already clean; just make them end on a pause like pocket-tts does.
        id.startsWith(BUILTIN_PREFIX) -> VoiceProcessing.endOnPause(
            AudioIO.readWav(app.assets.open("voices/${id.removePrefix(BUILTIN_PREFIX)}.wav"))
        )
        // Cloned voices are re-processed from the untouched recording, so improvements to
        // VoiceProcessing apply to voices people already created.
        id.startsWith(CUSTOM_PREFIX) -> {
            val key = id.removePrefix(CUSTOM_PREFIX)
            val src = File(dir, "$key.src.wav")
            VoiceProcessing.prepare(AudioIO.readWav(if (src.exists()) src else File(dir, "$key.wav")))
        }
        else -> error("Unknown voice $id")
    }

    @Synchronized
    fun createCustom(name: String, raw: PcmAudio): VoiceInfo {
        val prepared = VoiceProcessing.prepare(raw)
        require(VoiceProcessing.speechSeconds(prepared) >= VoiceProcessing.MIN_SPEECH_SECONDS) {
            "Need at least ${VoiceProcessing.MIN_SPEECH_SECONDS.toInt()} seconds of clear speech"
        }
        val uuid = UUID.randomUUID().toString().take(12)
        AudioIO.writeWav(File(dir, "$uuid.src.wav"), raw.samples, raw.sampleRate)      // original
        AudioIO.writeWav(File(dir, "$uuid.wav"), prepared.samples, prepared.sampleRate) // processed
        val info = VoiceInfo(
            id = CUSTOM_PREFIX + uuid,
            name = name.trim().ifEmpty { "My voice" }.take(40),
            gender = "", accent = "Cloned", tagline = "Your custom voice",
            builtin = false, createdAt = System.currentTimeMillis(),
        )
        custom = custom + info
        saveCustom()
        return info
    }

    @Synchronized
    fun rename(id: String, name: String) {
        custom = custom.map { if (it.id == id) it.copy(name = name.trim().take(40)) else it }
        saveCustom()
    }

    @Synchronized
    fun setEq(id: String, eq: FloatArray, pitch: Float?) {
        custom = custom.map { if (it.id == id) it.copy(eq = eq.toList(), pitch = pitch) else it }
        saveCustom()
    }

    /** The speaker's own recording (target timbre for tone matching). */
    fun speakerRecording(id: String): PcmAudio? {
        if (!id.startsWith(CUSTOM_PREFIX)) return null
        val key = id.removePrefix(CUSTOM_PREFIX)
        val src = File(dir, "$key.src.wav").takeIf { it.exists() } ?: File(dir, "$key.wav").takeIf { it.exists() }
        return src?.let { runCatching { AudioIO.readWav(it) }.getOrNull() }
    }

    @Synchronized
    fun delete(id: String) {
        if (!id.startsWith(CUSTOM_PREFIX)) return
        File(dir, "${id.removePrefix(CUSTOM_PREFIX)}.wav").delete()
        File(dir, "${id.removePrefix(CUSTOM_PREFIX)}.src.wav").delete()
        refCache.remove(id)
        custom = custom.filterNot { it.id == id }
        saveCustom()
    }

    fun referenceFile(id: String): File? =
        if (id.startsWith(CUSTOM_PREFIX)) File(dir, "${id.removePrefix(CUSTOM_PREFIX)}.wav") else null

    private fun loadCustom(): List<VoiceInfo> = runCatching {
        val arr = JSONArray(indexFile.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            VoiceInfo(
                id = o.getString("id"), name = o.getString("name"), gender = "",
                accent = "Cloned", tagline = "Your custom voice", builtin = false,
                createdAt = o.optLong("createdAt"),
                // Only trust matches made by the current algorithm (v2 = tone + pitch); older
                // ones are re-learned automatically from the voice's next generation.
                eq = if (o.optInt("matchVersion") < MATCH_VERSION) null
                else o.optJSONArray("eq")?.let { a -> List(a.length()) { a.getDouble(it).toFloat() } },
                pitch = if (o.has("pitch")) o.getDouble("pitch").toFloat() else null,
            )
        }.filter { File(dir, "${it.id.removePrefix(CUSTOM_PREFIX)}.wav").exists() }
    }.getOrDefault(emptyList())

    private fun saveCustom() {
        val arr = JSONArray()
        custom.forEach { v ->
            val o = JSONObject().put("id", v.id).put("name", v.name).put("createdAt", v.createdAt)
            v.eq?.let { eq -> o.put("eq", JSONArray(eq.map { it.toDouble() })).put("matchVersion", MATCH_VERSION) }
            v.pitch?.let { o.put("pitch", it.toDouble()) }
            arr.put(o)
        }
        val tmp = File(dir, "index.json.part")
        tmp.writeText(arr.toString())
        tmp.renameTo(indexFile)
    }

    companion object {
        const val BUILTIN_PREFIX = "builtin:"
        const val CUSTOM_PREFIX = "custom:"
        const val DEFAULT_VOICE = "builtin:alba"
        const val MATCH_VERSION = 2

        private fun b(key: String, name: String, gender: String, accent: String, tagline: String) =
            VoiceInfo(BUILTIN_PREFIX + key, name, gender, accent, tagline, builtin = true)

        val BUILTIN = listOf(
            b("alba", "Alba", "female", "Natural", "Warm, relaxed storyteller"),
            b("michael", "Michael", "male", "American", "Clear, friendly and upbeat"),
            b("mary", "Mary", "female", "American", "Bright and conversational"),
            b("george", "George", "male", "American", "Calm, steady presenter"),
            b("anna", "Anna", "female", "English", "Soft and articulate"),
            b("charles", "Charles", "male", "English", "Measured and composed"),
            b("jane", "Jane", "female", "American", "Crisp news-reader tone"),
            b("paul", "Paul", "male", "English", "Easygoing and natural"),
            b("eve", "Eve", "female", "American", "Youthful and lively"),
            b("peter_yearsley", "Peter", "male", "Narrator", "Classic audiobook narrator"),
            b("vera", "Vera", "female", "English", "Gentle and thoughtful"),
            b("stuart_bell", "Stuart", "male", "Narrator", "Rich, expressive reader"),
            b("fantine", "Fantine", "female", "English", "Confident and direct"),
            b("bill_boerst", "Bill", "male", "Narrator", "Deep, unhurried narration"),
            b("eponine", "Éponine", "female", "Scottish", "Lilting and characterful"),
            b("marius", "Marius", "male", "Natural", "Casual, everyday voice"),
            b("azelma", "Azelma", "female", "Canadian", "Smooth and even"),
            b("javert", "Javert", "male", "Natural", "Firm and grounded"),
            b("caro_davy", "Caro", "female", "Narrator", "Elegant literary reader"),
        )
    }
}
