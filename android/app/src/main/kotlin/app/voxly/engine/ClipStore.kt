package app.voxly.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Clip(
    val id: String,
    val text: String,
    val voiceId: String,
    val voiceName: String,
    val createdAt: Long,
    val durationMs: Long,
    val favorite: Boolean = false,
) {
    fun toMap(): Map<String, Any> = mapOf(
        "id" to id, "text" to text, "voiceId" to voiceId, "voiceName" to voiceName,
        "createdAt" to createdAt, "durationMs" to durationMs, "favorite" to favorite,
    )
}

/** Library of generated audio (WAV files + a small JSON index). */
class ClipStore(context: Context) {
    val dir = File(context.applicationContext.filesDir, "clips").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    @Volatile private var clips: List<Clip> = load()

    fun all(): List<Clip> = clips

    fun file(id: String) = File(dir, "$id.wav")

    @Synchronized
    fun add(clip: Clip) {
        clips = listOf(clip) + clips
        save()
    }

    @Synchronized
    fun delete(id: String) {
        file(id).delete()
        clips = clips.filterNot { it.id == id }
        save()
    }

    @Synchronized
    fun setFavorite(id: String, favorite: Boolean) {
        clips = clips.map { if (it.id == id) it.copy(favorite = favorite) else it }
        save()
    }

    @Synchronized
    fun clear() {
        clips.forEach { file(it.id).delete() }
        clips = emptyList()
        save()
    }

    private fun load(): List<Clip> = runCatching {
        val arr = JSONArray(indexFile.readText())
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Clip(
                o.getString("id"), o.getString("text"), o.getString("voiceId"), o.getString("voiceName"),
                o.getLong("createdAt"), o.getLong("durationMs"), o.optBoolean("favorite"),
            )
        }.filter { file(it.id).exists() }
    }.getOrDefault(emptyList())

    private fun save() {
        val arr = JSONArray()
        clips.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("text", it.text).put("voiceId", it.voiceId)
                    .put("voiceName", it.voiceName).put("createdAt", it.createdAt)
                    .put("durationMs", it.durationMs).put("favorite", it.favorite)
            )
        }
        val tmp = File(dir, "index.json.part")
        tmp.writeText(arr.toString())
        tmp.renameTo(indexFile)
    }
}
