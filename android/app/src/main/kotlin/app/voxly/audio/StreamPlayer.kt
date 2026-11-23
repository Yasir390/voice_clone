package app.voxly.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Process
import android.os.SystemClock
import app.voxly.engine.FloatBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min

/**
 * Gapless streaming playback of audio that is still being generated.
 *
 * Generated samples are appended to [buffer] from the TTS thread; a dedicated
 * audio thread feeds an [AudioTrack] (PCM16, which every device can time-stretch)
 * so inference is never blocked by playback. Speed changes keep the pitch.
 */
class StreamPlayer(
    val sampleRate: Int,
    val buffer: FloatBuffer = FloatBuffer(sampleRate * 20),
    /** Frames to accumulate before starting (computed from learned device speed). */
    private val startFrames: () -> Int = { sampleRate * 35 / 100 },
    /** Frames to accumulate before resuming after the buffer ran dry mid-stream. */
    private val rebufferFrames: () -> Int = { sampleRate },
    private val onFinished: (completed: Boolean) -> Unit,
) {
    private val lock = ReentrantLock()
    private val dataAvailable = lock.newCondition()

    @Volatile private var inputDone = false
    @Volatile private var stopped = false
    @Volatile var paused = false; private set
    @Volatile private var speed = 1f
    @Volatile private var written = 0
    /** True while waiting for enough audio (initial or mid-stream). Shown in the UI. */
    @Volatile var buffering = true; private set
    /** Number of mid-stream pauses caused by generation falling behind. */
    @Volatile var rebuffers = 0; private set

    private val track: AudioTrack = run {
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuf * 2, sampleRate / 5 * 2)) // ≥200 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private val thread = Thread({ runLoop() }, "voxly-audio").apply { priority = Thread.MAX_PRIORITY }

    fun start() = thread.start()

    /** Called by the producer after appending to [buffer]. */
    fun notifyData() = lock.withLock { dataAvailable.signalAll() }

    fun finishInput() = lock.withLock { inputDone = true; dataAvailable.signalAll() }

    /** Frames actually heard so far (follows speed changes and pauses). */
    val playedFrames: Int get() = runCatching { min(track.playbackHeadPosition, written) }.getOrDefault(0)

    val isInputDone get() = inputDone

    fun pause() { if (!stopped) { paused = true; runCatching { track.pause() } } }

    fun resume() { if (!stopped) { paused = false; runCatching { track.play() }; notifyData() } }

    fun setSpeed(s: Float) {
        speed = s.coerceIn(0.5f, 2f)
        applySpeed()
    }

    private fun applySpeed() = runCatching {
        track.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
    }

    fun stop() {
        if (stopped) return
        stopped = true
        runCatching { track.pause(); track.flush() }
        notifyData()
    }

    private fun runLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = ShortArray(sampleRate / 50) // 20 ms pieces keep stop/pause snappy
        var completed = false
        try {
            applySpeed()
            // Adaptive pre-buffer: on slow devices wait just long enough that the rest
            // can play without gaps; on fast devices start as soon as audio exists.
            lock.withLock {
                while (!stopped && !inputDone && buffer.size < max(1, startFrames())) dataAvailable.await()
            }
            buffering = false
            if (!paused) track.play()

            while (!stopped) {
                val available = buffer.size - written
                if (available <= 0) {
                    if (inputDone) break
                    // Ran dry between segments: let the track drain, then build up a
                    // healthy buffer before resuming (one clean pause, not stutter).
                    buffering = true
                    rebuffers++
                    val target = written + max(1, rebufferFrames())
                    lock.withLock {
                        while (!stopped && !inputDone && buffer.size < target) dataAvailable.await()
                    }
                    buffering = false
                    continue
                }
                if (paused) {
                    lock.withLock { if (paused && !stopped) dataAvailable.await() }
                    continue
                }
                val n = min(available, chunk.size)
                val data = buffer.data
                for (i in 0 until n) {
                    chunk[i] = (data[written + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                }
                var off = 0
                while (off < n && !stopped) {
                    val r = track.write(chunk, off, n - off, AudioTrack.WRITE_BLOCKING)
                    if (r < 0) { stopped = true; break }
                    off += r
                }
                written += off
            }

            if (!stopped) {
                // Let the tail play out, honouring pauses and speed.
                var last = -1
                var stalledSince = SystemClock.elapsedRealtime()
                while (!stopped && track.playbackHeadPosition < written) {
                    val head = track.playbackHeadPosition
                    if (head != last || paused) { last = head; stalledSince = SystemClock.elapsedRealtime() }
                    if (SystemClock.elapsedRealtime() - stalledSince > 1500) break
                    Thread.sleep(15)
                }
                completed = !stopped
            }
        } catch (_: InterruptedException) {
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            onFinished(completed)
        }
    }
}
