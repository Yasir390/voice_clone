package app.voxly.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import java.io.File

/** Seekable playback of saved clips / voice samples with position callbacks (main thread). */
class ClipPlayer(private val onUpdate: (Map<String, Any?>) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var currentId: String? = null
    private var speed = 1f

    private val ticker = object : Runnable {
        override fun run() {
            val p = player ?: return
            emit(p, if (p.isPlaying) "playing" else "paused")
            if (p.isPlaying) main.postDelayed(this, 100)
        }
    }

    fun play(id: String, file: File, speed: Float = 1f) {
        stop()
        this.speed = speed
        currentId = id
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        p.setDataSource(file.absolutePath)
        p.setOnPreparedListener {
            applySpeed(it)
            it.start()
            main.post(ticker)
        }
        p.setOnCompletionListener {
            onUpdate(mapOf("type" to "clip", "id" to id, "state" to "completed", "positionMs" to it.duration, "durationMs" to it.duration))
            release()
        }
        p.setOnErrorListener { _, _, _ ->
            onUpdate(mapOf("type" to "clip", "id" to id, "state" to "error"))
            release(); true
        }
        p.prepareAsync()
    }

    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) { p.pause(); emit(p, "paused") } else { p.start(); applySpeed(p); main.post(ticker) }
    }

    fun seek(ms: Int) { player?.let { it.seekTo(ms); emit(it, if (it.isPlaying) "playing" else "paused") } }

    fun setSpeed(s: Float) { speed = s; player?.let { if (it.isPlaying) applySpeed(it) } }

    fun stop() {
        val id = currentId
        if (player != null && id != null) onUpdate(mapOf("type" to "clip", "id" to id, "state" to "stopped"))
        release()
    }

    private fun applySpeed(p: MediaPlayer) = runCatching {
        p.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
    }

    private fun emit(p: MediaPlayer, state: String) = runCatching {
        onUpdate(mapOf("type" to "clip", "id" to currentId, "state" to state, "positionMs" to p.currentPosition, "durationMs" to p.duration))
    }

    private fun release() {
        main.removeCallbacks(ticker)
        runCatching { player?.release() }
        player = null
        currentId = null
    }
}
