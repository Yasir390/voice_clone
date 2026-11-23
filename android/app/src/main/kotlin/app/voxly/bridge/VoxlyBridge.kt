package app.voxly.bridge

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import app.voxly.audio.ClipPlayer
import app.voxly.audio.SpeakingService
import app.voxly.audio.StreamPlayer
import app.voxly.audio.VoiceRecorder
import app.voxly.engine.AudioIO
import app.voxly.engine.Clip
import app.voxly.engine.FloatBuffer
import app.voxly.engine.PcmAudio
import app.voxly.engine.VoiceProcessing
import app.voxly.engine.VoxlyEngine
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The only seam between Dart and native code. Commands go through a MethodChannel;
 * state flows back through one EventChannel as small maps. Audio samples never
 * cross into Dart: generation and playback stay entirely native.
 */
class VoxlyBridge(
    private val context: Context,
    messenger: BinaryMessenger,
    private val host: Host,
) : MethodChannel.MethodCallHandler, EventChannel.StreamHandler {

    /** Activity-only capabilities (pickers, permissions). */
    interface Host {
        fun requestMicPermission(callback: (Boolean) -> Unit)
        fun pickAudio(callback: (Uri?) -> Unit)
        fun createDocument(fileName: String, callback: (Uri?) -> Unit)
        fun startActivitySafe(intent: Intent): Boolean
        fun requestNotificationPermission()
    }

    private val engine = VoxlyEngine.get(context)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "voxly-io") }
    private val gen = Executors.newSingleThreadExecutor { Thread(it, "voxly-gen").apply { priority = Thread.MAX_PRIORITY } }

    private val methods = MethodChannel(messenger, "app.voxly/engine")
    private val events = EventChannel(messenger, "app.voxly/events")
    private var sink: EventChannel.EventSink? = null

    private var job: SpeakJob? = null
    private val clipPlayer = ClipPlayer { emit(it) }
    private var recorder: VoiceRecorder? = null
    private var pendingSample: PcmAudio? = null   // processed (what the model hears) — for preview
    private var pendingRaw: PcmAudio? = null      // untouched recording — stored with the voice
    private var pendingSharedText: String? = null
    private var askedNotificationPermission = false

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                job?.pause()
            }
        }
        .build()

    private val engineListener = VoxlyEngine.Listener { s -> emit(mapOf("type" to "engine") + s.toMap()) }

    private val serviceControls = object : SpeakingService.Controls {
        override fun togglePause() {
            main.post { job?.let { if (it.player.paused) it.resume() else it.pause() } }
        }
        override fun stop() { main.post { job?.stop() } }
        override val isPaused: Boolean get() = job?.player?.paused == true
    }

    init {
        methods.setMethodCallHandler(this)
        events.setStreamHandler(this)
        engine.addListener(engineListener)
        SpeakingService.controls = serviceControls
    }

    fun dispose() {
        job?.stop()
        clipPlayer.stop()
        recorder?.stop()
        engine.removeListener(engineListener)
        if (SpeakingService.controls === serviceControls) SpeakingService.controls = null
        methods.setMethodCallHandler(null)
        events.setStreamHandler(null)
    }

    // ------------------------------------------------------------- EventChannel

    override fun onListen(arguments: Any?, events: EventChannel.EventSink) {
        sink = events
        emit(mapOf("type" to "engine") + engine.state.toMap())
        pendingSharedText?.let { emit(mapOf("type" to "sharedText", "text" to it)) }
    }

    override fun onCancel(arguments: Any?) { sink = null }

    private fun emit(event: Map<String, Any?>) {
        if (Looper.myLooper() == Looper.getMainLooper()) sink?.success(event)
        else main.post { sink?.success(event) }
    }

    /** Re-post the playback notification if it was blocked while we asked for permission. */
    fun onNotificationPermissionResult() {
        val j = job
        if (j != null && j.staticAudio == null && !j.cancelled) SpeakingService.refresh(context)
    }

    fun onSharedText(text: String) {
        val t = text.trim().take(MAX_TEXT)
        if (t.isEmpty()) return
        pendingSharedText = t
        emit(mapOf("type" to "sharedText", "text" to t))
    }

    // ------------------------------------------------------------ MethodChannel

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "getState" -> result.success(
                    mapOf(
                        "engine" to engine.state.toMap(),
                        "modelInstalled" to engine.isModelInstalled(),
                        "settings" to engine.prefs.toMap(),
                        "cores" to Runtime.getRuntime().availableProcessors(),
                        "isDefaultTts" to isDefaultTts(),
                    )
                )
                "loadEngine" -> {
                    gen.execute { runCatching { engine.ensureLoaded(); engine.warmUp() } }
                    result.success(null)
                }
                "keepAlive" -> { engine.keepAlive(); result.success(null) }

                "getSettings" -> result.success(engine.prefs.toMap())
                "updateSettings" -> {
                    val reload = engine.prefs.update(call.arguments as Map<*, *>)
                    if (reload) gen.execute { engine.reload() }
                    result.success(engine.prefs.toMap())
                }

                // ---- voices
                "getVoices" -> result.success(engine.voices.all().map { it.toMap() })
                "previewVoice" -> { previewVoice(call.argument<String>("voiceId")!!); result.success(null) }
                "deleteVoice" -> {
                    val id = call.argument<String>("id")!!
                    engine.voices.delete(id)
                    if (engine.prefs.defaultVoice == id) engine.prefs.defaultVoice = app.voxly.engine.VoiceStore.DEFAULT_VOICE
                    result.success(null)
                }
                "renameVoice" -> {
                    engine.voices.rename(call.argument<String>("id")!!, call.argument<String>("name")!!)
                    result.success(null)
                }

                // ---- voice cloning
                "startRecording" -> startRecording(result)
                "stopRecording" -> {
                    val r = recorder
                    recorder = null
                    if (r == null) { result.success(null); return }
                    io.execute {
                        val raw = r.stop()
                        val audio = AudioIO.prepareReference(raw)
                        Log.i("VoxlyBridge", "recorded ${raw.durationMs}ms source=${r.source} -> prompt ${audio.durationMs}ms, speech ${VoiceProcessing.speechSeconds(audio)}s")
                        pendingRaw = raw
                        pendingSample = audio
                        main.post {
                            result.success(mapOf("durationMs" to audio.durationMs, "speechMs" to (VoiceProcessing.speechSeconds(audio) * 1000).toInt()))
                        }
                    }
                }
                "cancelRecording" -> { recorder?.stop(); recorder = null; result.success(null) }
                "pickVoiceFile" -> host.pickAudio { uri ->
                    if (uri == null) { result.success(null); return@pickAudio }
                    io.execute {
                        try {
                            val raw = AudioIO.decode(context, uri, maxSeconds = 60)
                            val audio = AudioIO.prepareReference(raw)
                            pendingRaw = raw
                            pendingSample = audio
                            main.post {
                                result.success(mapOf("durationMs" to audio.durationMs, "speechMs" to (VoiceProcessing.speechSeconds(audio) * 1000).toInt()))
                            }
                        } catch (t: Throwable) {
                            main.post { result.error("DECODE", "Couldn't read that audio file", t.message) }
                        }
                    }
                }
                "playPendingSample" -> {
                    pendingSample?.let { playStatic("sample", it) }
                    result.success(null)
                }
                "saveVoice" -> {
                    val sample = pendingRaw ?: run { result.error("NO_SAMPLE", "Record or pick a sample first", null); return }
                    val name = call.argument<String>("name") ?: "My voice"
                    // Create the voice, then calibrate its tone match (one short generation) on
                    // the inference thread so it never races with playback jobs.
                    io.execute {
                        val v = try {
                            engine.voices.createCustom(name, sample)
                        } catch (t: Throwable) {
                            main.post { result.error("VOICE", t.message ?: "Couldn't create voice", null) }
                            return@execute
                        }
                        pendingSample = null; pendingRaw = null
                        gen.execute {
                            runCatching { engine.calibrateVoice(v.id) }
                            val updated = engine.voices.find(v.id) ?: v
                            main.post { result.success(updated.toMap()) }
                        }
                    }
                }
                "discardSample" -> { pendingSample = null; pendingRaw = null; result.success(null) }

                // ---- speech
                "speak" -> {
                    val text = (call.argument<String>("text") ?: "").trim().take(MAX_TEXT)
                    if (text.isEmpty()) { result.error("EMPTY", "Nothing to say", null); return }
                    val id = startSpeaking(
                        text,
                        call.argument<String>("voiceId") ?: engine.prefs.defaultVoice,
                        (call.argument<Double>("speed") ?: engine.prefs.speed.toDouble()).toFloat(),
                        call.argument<Boolean>("save") ?: true,
                    )
                    result.success(id)
                }
                "pause" -> { job?.pause(); result.success(null) }
                "resume" -> { job?.resume(); result.success(null) }
                "stop" -> { job?.stop(); result.success(null) }
                "setSpeed" -> {
                    val s = (call.argument<Double>("speed") ?: 1.0).toFloat()
                    job?.player?.setSpeed(s)
                    clipPlayer.setSpeed(s)
                    result.success(null)
                }

                // ---- library
                "getClips" -> result.success(engine.clips.all().map { it.toMap() })
                "deleteClip" -> { engine.clips.delete(call.argument<String>("id")!!); result.success(null) }
                "favoriteClip" -> {
                    engine.clips.setFavorite(call.argument<String>("id")!!, call.argument<Boolean>("favorite") ?: false)
                    result.success(null)
                }
                "clearClips" -> { engine.clips.clear(); result.success(null) }
                "playClip" -> {
                    job?.stop()
                    val id = call.argument<String>("id")!!
                    clipPlayer.play(id, engine.clips.file(id), (call.argument<Double>("speed") ?: 1.0).toFloat())
                    result.success(null)
                }
                "toggleClip" -> { clipPlayer.toggle(); result.success(null) }
                "seekClip" -> { clipPlayer.seek(call.argument<Int>("ms") ?: 0); result.success(null) }
                "stopClip" -> { clipPlayer.stop(); result.success(null) }
                "shareClip" -> { shareClip(call.argument<String>("id")!!); result.success(null) }
                "exportClip" -> exportClip(call.argument<String>("id")!!, result)

                // ---- system integration
                "consumeSharedText" -> { result.success(pendingSharedText); pendingSharedText = null }
                "openTtsSettings" -> {
                    val ok = host.startActivitySafe(Intent("com.android.settings.TTS_SETTINGS"))
                        || host.startActivitySafe(Intent(Settings.ACTION_SETTINGS))
                    result.success(ok)
                }
                "isDefaultTts" -> result.success(isDefaultTts())
                else -> result.notImplemented()
            }
        } catch (t: Throwable) {
            Log.e("VoxlyBridge", "${call.method} failed", t)
            result.error("NATIVE", t.message ?: t.javaClass.simpleName, null)
        }
    }

    private fun isDefaultTts(): Boolean = runCatching {
        Settings.Secure.getString(context.contentResolver, "tts_default_synth") == context.packageName
    }.getOrDefault(false)

    // ------------------------------------------------------------------ speech

    private fun startSpeaking(text: String, voiceId: String, speed: Float, save: Boolean): String {
        job?.stop()
        clipPlayer.stop()
        val id = UUID.randomUUID().toString().take(12)
        if (!askedNotificationPermission) {
            askedNotificationPermission = true
            host.requestNotificationPermission()
        }
        job = SpeakJob(id, text, voiceId, speed, save).also { it.start() }
        SpeakingService.start(context, text.replace(Regex("\\s+"), " "))
        return id
    }

    private fun previewVoice(voiceId: String) {
        io.execute {
            val ref = runCatching { engine.voices.reference(voiceId) }.getOrNull() ?: return@execute
            main.post { playStatic("preview:$voiceId", ref) }
        }
    }

    /** Plays fully-known audio (voice previews / recorded samples) through the same pipeline. */
    private fun playStatic(id: String, audio: PcmAudio) {
        job?.stop()
        clipPlayer.stop()
        job = SpeakJob(id, "", "", 1f, false, staticAudio = audio).also { it.start() }
    }

    private inner class SpeakJob(
        val id: String,
        val text: String,
        val voiceId: String,
        speed: Float,
        val save: Boolean,
        val staticAudio: PcmAudio? = null,
    ) {
        @Volatile var cancelled = false
        private val startedAt = SystemClock.elapsedRealtime()
        private var firstAudioMs = -1L
        private var genMs = 0L
        @Volatile private var savedClip: Clip? = null
        private var finished = false
        private var announcedPlaying = false
        @Volatile private var charsDone = 0
        private val sr = staticAudio?.sampleRate ?: engine.sampleRate

        /**
         * Gap-free streaming on slow phones: if the device generates audio at rate r < 1
         * (audio-seconds per second), playback can only run uninterrupted once (1 - r) × total
         * audio is buffered. r and the audio length per character are learned on-device.
         */
        private fun bufferNeededMs(remainingChars: Int, capMs: Float): Float {
            val r = engine.prefs.rtf
            // Fast device: everything stays ahead of playback — start at once.
            // Slow device (< 0.85×): a gap-free start would mean a long silent wait, which
            // feels worse than a short pause between sentences — so also start at once.
            if (r >= 1.05f || r < 0.85f) return 0f
            // Near real-time: a small head start makes the whole read gap-free.
            val remainingMs = remainingChars * engine.prefs.msPerChar
            return ((1f - r) * remainingMs * 1.15f).coerceIn(0f, capMs)
        }

        val player = StreamPlayer(
            sampleRate = sr,
            buffer = FloatBuffer(sr * 20),
            startFrames = {
                if (staticAudio != null) 0
                else (bufferNeededMs(text.length, 1_500f) * sr / 1000).toInt()
            },
            rebufferFrames = {
                (bufferNeededMs(text.length - charsDone, 1_500f) * sr / 1000).toInt()
            },
            onFinished = { completed -> main.post { onPlaybackFinished(completed) } },
        ).apply { setSpeed(speed) }

        private val ticker = object : Runnable {
            override fun run() {
                if (finished) return
                val played = player.playedFrames
                if (!announcedPlaying && !player.buffering && played > 0) {
                    announcedPlaying = true
                    firstAudioMs = SystemClock.elapsedRealtime() - startedAt
                    if (staticAudio == null) {
                        Log.i("VoxlyBridge", "first audio after ${firstAudioMs}ms (learned rtf=${engine.prefs.rtf})")
                        emit(mapOf("type" to "job", "id" to id, "state" to "playing", "firstAudioMs" to firstAudioMs))
                    }
                }
                emit(
                    mapOf(
                        "type" to "tick", "id" to id,
                        "playedMs" to played * 1000L / sr,
                        "generatedMs" to player.buffer.size * 1000L / sr,
                        "generating" to !player.isInputDone,
                        "buffering" to player.buffering,
                        "paused" to player.paused,
                        "level" to player.buffer.levelAt(played).toDouble(),
                    )
                )
                main.postDelayed(this, 33)
            }
        }

        fun start() {
            audioManager.requestAudioFocus(focusRequest)
            player.start()
            emit(mapOf("type" to "job", "id" to id, "state" to if (staticAudio != null) "playing" else "generating"))
            main.post(ticker)
            if (staticAudio != null) {
                player.buffer.append(staticAudio.samples)
                player.finishInput()
                return
            }
            gen.execute {
                val t0 = SystemClock.elapsedRealtime()
                try {
                    // Generate segment by segment: short first clause = fast first word.
                    var ok = true
                    val tone = engine.matcher(voiceId) // cloned voices: per-voice tone + pitch matching
                    for (segment in app.voxly.engine.TextSegmenter.split(text)) {
                        if (cancelled) { ok = false; break }
                        ok = engine.generate(segment, voiceId, isCancelled = { cancelled }) { chunk ->
                            player.buffer.append(tone?.process(chunk) ?: chunk)
                            player.notifyData()
                        }
                        charsDone += segment.length
                        if (!ok) break
                    }
                    genMs = SystemClock.elapsedRealtime() - t0
                    tone?.flush()?.takeIf { it.isNotEmpty() }?.let { player.buffer.append(it); player.notifyData() }
                    player.finishInput()
                    if (ok && save && player.buffer.size > 0) saveClip()
                    // Older cloned voices without a tone match learn it from this first output.
                    if (ok && tone == null && engine.voices.find(voiceId)?.let { !it.builtin && it.eq == null } == true) {
                        if (engine.learnToneMatch(voiceId, PcmAudio(player.buffer.toArray(), sr))) {
                            emit(mapOf("type" to "voicesChanged"))
                        }
                    }
                } catch (t: Throwable) {
                    Log.e("VoxlyBridge", "generation failed", t)
                    player.finishInput()
                    player.stop()
                    emit(mapOf("type" to "job", "id" to id, "state" to "error", "error" to (t.message ?: "Generation failed")))
                }
            }
        }

        private fun saveClip() {
            val sr = player.sampleRate
            val n = player.buffer.size
            val voice = engine.voices.find(voiceId)
            val clip = Clip(
                id = id, text = text, voiceId = voiceId, voiceName = voice?.name ?: "Voice",
                createdAt = System.currentTimeMillis(), durationMs = n * 1000L / sr,
            )
            AudioIO.writeWav(engine.clips.file(id), player.buffer.data, sr, n)
            engine.clips.add(clip)
            savedClip = clip
            emit(mapOf("type" to "clipSaved", "clip" to clip.toMap()))
        }

        private fun onPlaybackFinished(completed: Boolean) {
            if (finished) return
            finished = true
            main.removeCallbacks(ticker)
            audioManager.abandonAudioFocusRequest(focusRequest)
            if (staticAudio == null && (job === this || job == null)) SpeakingService.stop(context)
            val sr = player.sampleRate
            val audioMs = player.buffer.size * 1000L / sr
            if (staticAudio == null) {
                Log.i("VoxlyBridge", "job done completed=$completed audio=${audioMs}ms gen=${genMs}ms rebuffers=${player.rebuffers}")
            }
            emit(
                mapOf(
                    "type" to "job", "id" to id,
                    "state" to if (completed && !cancelled) "done" else "stopped",
                    "audioMs" to audioMs, "genMs" to genMs, "firstAudioMs" to firstAudioMs,
                )
            )
            if (job === this) job = null
        }

        fun pause() {
            player.pause()
            emit(mapOf("type" to "job", "id" to id, "state" to "paused"))
            if (staticAudio == null) SpeakingService.refresh(context)
        }
        fun resume() {
            audioManager.requestAudioFocus(focusRequest)
            player.resume()
            emit(mapOf("type" to "job", "id" to id, "state" to "playing"))
            if (staticAudio == null) SpeakingService.refresh(context)
        }

        fun stop() {
            cancelled = true
            player.finishInput()
            player.stop()
        }
    }

    // --------------------------------------------------------------- recording

    private fun startRecording(result: MethodChannel.Result) {
        job?.stop()
        clipPlayer.stop()
        host.requestMicPermission { granted ->
            if (!granted) { result.error("PERMISSION", "Microphone permission denied", null); return@requestMicPermission }
            try {
                val r = VoiceRecorder(
                    context = context,
                    maxSeconds = 30,
                    onLevel = { level, ms -> emit(mapOf("type" to "rec", "level" to level.toDouble(), "elapsedMs" to ms)) },
                    onAutoStop = { emit(mapOf("type" to "recAutoStop")) },
                )
                r.start()
                recorder = r
                result.success(true)
            } catch (t: Throwable) {
                result.error("MIC", t.message ?: "Microphone unavailable", null)
            }
        }
    }

    // ----------------------------------------------------------------- sharing

    private fun clipUri(id: String): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", engine.clips.file(id))

    private fun shareClip(id: String) {
        val clip = engine.clips.all().firstOrNull { it.id == id }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, clipUri(id))
            clip?.let { putExtra(Intent.EXTRA_TEXT, it.text.take(200)) }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        host.startActivitySafe(Intent.createChooser(intent, "Share audio").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun exportClip(id: String, result: MethodChannel.Result) {
        val clip = engine.clips.all().firstOrNull { it.id == id }
        val base = clip?.text?.take(32)?.replace(Regex("[^A-Za-z0-9 _-]"), "")?.trim()?.ifEmpty { null } ?: "voxly"
        host.createDocument("$base.wav") { uri ->
            if (uri == null) { result.success(false); return@createDocument }
            io.execute {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)!!.use { out ->
                        File(engine.clips.file(id).absolutePath).inputStream().use { it.copyTo(out) }
                    }
                }.isSuccess
                main.post { result.success(ok) }
            }
        }
    }

    companion object {
        const val MAX_TEXT = 20_000
    }
}
