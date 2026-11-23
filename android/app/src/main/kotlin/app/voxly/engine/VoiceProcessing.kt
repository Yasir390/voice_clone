package app.voxly.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns a raw phone recording into a voice-cloning prompt the way Pocket TTS expects.
 *
 * Mirrors kyutai-labs/pocket-tts `get_state_for_audio_prompt` + `end_on_pause`, plus fixes
 * for phone microphones found while testing on a real device:
 *  1. DC removal + 60 Hz high-pass (handling noise / rumble).
 *  2. Leading silence trimmed; long pauses (>400 ms) shortened to 250 ms so more of the
 *     prompt window is actual voice.
 *  3. At most [MAX_SECONDS] kept, always cut at a pause — never mid-word. A prompt that
 *     stops on speech makes the model "continue that utterance" (pocket-tts docs), which
 *     pulls the generated voice away from the speaker.
 *  4. Adaptive high-shelf: phone mics / voice DSP often roll off 3–8 kHz (a test
 *     recording measured −22 dB 3–6 kHz share vs −17 dB median in Kyutai's voices). Those
 *     frequencies carry much of a voice's identity, so a gentle boost (≤ 8 dB) restores them.
 *  5. Loudness matched to the built-in voices (speech level ≈ −15 dBFS), peak-limited.
 *  6. `end_on_pause`: trailing silence cut, 20 ms fade-out, then exactly 80 ms of silence.
 */
object VoiceProcessing {

    const val MAX_SECONDS = 15f
    const val MIN_SPEECH_SECONDS = 4f

    private const val FRAME_MS = 20
    private const val FLOOR_DB = 35f            // same threshold as pocket-tts end_on_pause
    private const val MAX_PAUSE_MS = 400
    private const val KEEP_PAUSE_MS = 250
    private const val TARGET_SPEECH_DB = -15f   // P90 frame level of Kyutai's voices
    private const val TARGET_HF_DB = -18.5f     // 3–6 kHz share; Kyutai voices: median −17.2 dB
    private const val MAX_SHELF_DB = 8f

    /** Full pipeline for user recordings / imported clips. */
    fun prepare(input: PcmAudio): PcmAudio {
        val sr = input.sampleRate
        if (input.samples.isEmpty()) return input
        var x = highPass(removeDc(input.samples), sr, 60f)

        // Speech/silence map on 20 ms frames.
        var speech = speechFrames(x, sr)
        if (speech.none { it }) return PcmAudio(FloatArray(0), sr)

        x = compressPauses(x, sr, speech)
        speech = speechFrames(x, sr)
        x = cutAtPause(x, sr, speech, MAX_SECONDS)

        x = restoreHighs(x, sr)
        x = matchLoudness(x, sr)
        return endOnPause(PcmAudio(x, sr))
    }

    /** Seconds of actual speech (for the "record a bit more" check). */
    fun speechSeconds(audio: PcmAudio): Float {
        val sp = speechFrames(audio.samples, audio.sampleRate)
        return sp.count { it } * FRAME_MS / 1000f
    }

    /** pocket-tts `end_on_pause`: cut trailing silence, 20 ms fade, append 80 ms of zeros. */
    fun endOnPause(audio: PcmAudio): PcmAudio {
        val sr = audio.sampleRate
        val x = audio.samples
        val frame = max(1, sr * FRAME_MS / 1000)
        val n = x.size / frame
        if (n == 0) return audio
        val db = frameDb(x, frame, n)
        val top = db.max()
        var lastLoud = n - 1
        while (lastLoud > 0 && db[lastLoud] <= top - FLOOR_DB) lastLoud--
        val end = (lastLoud + 1) * frame
        val fade = min(sr * 20 / 1000, end)
        val pause = sr * 80 / 1000
        val out = FloatArray(end + pause)
        System.arraycopy(x, 0, out, 0, end)
        for (i in 0 until fade) out[end - fade + i] *= 1f - (i + 1).toFloat() / fade
        return PcmAudio(out, sr)
    }

    // ------------------------------------------------------------------ steps

    private fun removeDc(s: FloatArray): FloatArray {
        var mean = 0.0
        for (v in s) mean += v
        val m = (mean / s.size).toFloat()
        return FloatArray(s.size) { s[it] - m }
    }

    private fun highPass(s: FloatArray, sr: Int, hz: Float): FloatArray {
        val rc = 1f / (2f * PI.toFloat() * hz)
        val a = rc / (rc + 1f / sr)
        val out = FloatArray(s.size)
        var prevIn = 0f
        var prevOut = 0f
        for (i in s.indices) {
            val y = a * (prevOut + s[i] - prevIn)
            out[i] = y; prevIn = s[i]; prevOut = y
        }
        return out
    }

    private fun frameDb(x: FloatArray, frame: Int, n: Int): FloatArray = FloatArray(n) { f ->
        var acc = 0.0
        val o = f * frame
        for (i in o until o + frame) acc += x[i] * x[i]
        (20 * log10(sqrt(acc / frame) + 1e-9)).toFloat()
    }

    /** A frame is speech if within [FLOOR_DB] of the loudest frame and clearly above the noise floor. */
    private fun speechFrames(x: FloatArray, sr: Int): BooleanArray {
        val frame = max(1, sr * FRAME_MS / 1000)
        val n = x.size / frame
        if (n == 0) return BooleanArray(0)
        val db = frameDb(x, frame, n)
        val top = db.max()
        val noise = db.sorted()[n / 10]
        val thr = max(top - FLOOR_DB, noise + 8f)
        val raw = BooleanArray(n) { db[it] > thr }
        // Close tiny gaps (< 100 ms) so word-internal dips don't count as pauses.
        val out = raw.copyOf()
        var i = 0
        while (i < n) {
            if (!raw[i]) {
                var j = i
                while (j < n && !raw[j]) j++
                if (i > 0 && j < n && (j - i) * FRAME_MS < 100) for (k in i until j) out[k] = true
                i = j
            } else i++
        }
        return out
    }

    /** Trim leading silence (keep 100 ms) and shorten pauses longer than [MAX_PAUSE_MS]. */
    private fun compressPauses(x: FloatArray, sr: Int, speech: BooleanArray): FloatArray {
        val frame = max(1, sr * FRAME_MS / 1000)
        val keepLead = 100 / FRAME_MS
        val keepPause = KEEP_PAUSE_MS / FRAME_MS
        val out = FloatBuffer(x.size)
        val first = speech.indexOfFirst { it }
        var f = max(0, first - keepLead)
        while (f < speech.size) {
            if (speech[f]) {
                out.append(x.copyOfRange(f * frame, (f + 1) * frame)); f++
            } else {
                var j = f
                while (j < speech.size && !speech[j]) j++
                val len = j - f
                if (len * FRAME_MS > MAX_PAUSE_MS && j < speech.size) {
                    // Keep half the allowed pause after the word and half before the next.
                    val half = keepPause / 2
                    out.append(x.copyOfRange(f * frame, (f + half) * frame))
                    out.append(crossfadeGap(x, (j - (keepPause - half)) * frame, (keepPause - half) * frame))
                } else {
                    out.append(x.copyOfRange(f * frame, j * frame))
                }
                f = j
            }
        }
        return out.toArray()
    }

    private fun crossfadeGap(x: FloatArray, from: Int, len: Int): FloatArray {
        val seg = x.copyOfRange(max(0, from), min(x.size, from + len))
        val fade = min(seg.size, 64)
        for (i in 0 until fade) seg[i] *= i.toFloat() / fade
        return seg
    }

    /**
     * Keep at most [maxSec] seconds, ending at the end of a word that is followed by a
     * pause. Drops a final word that runs into the end of the buffer (cut mid-speech).
     */
    private fun cutAtPause(x: FloatArray, sr: Int, speech: BooleanArray, maxSec: Float): FloatArray {
        val frame = max(1, sr * FRAME_MS / 1000)
        val limit = min(speech.size, (maxSec * 1000 / FRAME_MS).toInt())
        // Ends of speech runs that are followed by at least 60 ms of silence.
        var bestEnd = -1
        var f = 0
        while (f < limit) {
            if (speech[f] && (f + 1 >= speech.size || !speech[f + 1])) {
                var j = f + 1
                while (j < speech.size && !speech[j]) j++
                val followedByPause = (j - f - 1) * FRAME_MS >= 60 || j >= speech.size && f + 1 < speech.size
                if (followedByPause) bestEnd = f + 1
            }
            f++
        }
        val minFrames = (MIN_SPEECH_SECONDS * 1000 / FRAME_MS).toInt()
        val endFrame = if (bestEnd >= minFrames) bestEnd else min(limit, speech.size)
        // Keep 60 ms of the following pause so end_on_pause has a clean tail to work with.
        val endSample = min(x.size, (endFrame + 3) * frame)
        return x.copyOf(endSample)
    }

    /** Gentle high-shelf at 3 kHz when the recording is duller than the reference voices. */
    private fun restoreHighs(x: FloatArray, sr: Int): FloatArray {
        if (sr < 16_000) return x
        var y = x
        var applied = 0f
        // Shelf gain does not map 1:1 to band share, so re-measure and correct (max 3 passes).
        repeat(3) {
            val boost = (TARGET_HF_DB - bandShareDb(y, sr)).coerceIn(0f, MAX_SHELF_DB - applied)
            if (boost < 0.75f) return y
            y = highShelf(y, sr, 3000f, boost)
            applied += boost
        }
        return y
    }

    /**
     * Energy share (dB) of the 3–6 kHz band: 2nd-order high-pass 3 kHz → low-pass 6 kHz.
     * Same filters were used to measure Kyutai's voices (median −17.2 dB, p25 −19.5 dB).
     */
    private fun bandShareDb(x: FloatArray, sr: Int): Float {
        val y = biquad(biquad(x, rbj(true, 3000.0, sr)), rbj(false, 6000.0, sr))
        var ey = 0.0; var ex = 0.0
        for (i in x.indices) { ex += x[i] * x[i]; ey += y[i] * y[i] }
        if (ex <= 0) return TARGET_HF_DB
        return (10 * log10(ey / ex + 1e-12)).toFloat()
    }

    private fun rbj(highPass: Boolean, f0: Double, sr: Int): DoubleArray {
        val w = 2 * PI * f0 / sr
        val c = cos(w); val al = sin(w) / (2 * 0.7071)
        val b0 = if (highPass) (1 + c) / 2 else (1 - c) / 2
        val b1 = if (highPass) -(1 + c) else 1 - c
        return doubleArrayOf(b0, b1, b0, 1 + al, -2 * c, 1 - al)
    }

    private fun biquad(x: FloatArray, k: DoubleArray): FloatArray {
        val out = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val v = (k[0] * x[i] + k[1] * x1 + k[2] * x2 - k[4] * y1 - k[5] * y2) / k[3]
            x2 = x1; x1 = x[i].toDouble(); y2 = y1; y1 = v
            out[i] = v.toFloat()
        }
        return out
    }

    /** RBJ high-shelf biquad. */
    private fun highShelf(x: FloatArray, sr: Int, f0: Float, gainDb: Float): FloatArray {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2 * PI * f0 / sr
        val cw = cos(w0); val sw = sin(w0)
        val alpha = sw / 2 * sqrt((a + 1 / a) * (1 / 0.8 - 1) + 2)
        val sa = 2 * sqrt(a) * alpha
        val b0 = a * ((a + 1) + (a - 1) * cw + sa)
        val b1 = -2 * a * ((a - 1) + (a + 1) * cw)
        val b2 = a * ((a + 1) + (a - 1) * cw - sa)
        val a0 = (a + 1) - (a - 1) * cw + sa
        val a1 = 2 * ((a - 1) - (a + 1) * cw)
        val a2 = (a + 1) - (a - 1) * cw - sa
        val out = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val y = (b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x[i].toDouble(); y2 = y1; y1 = y
            out[i] = y.toFloat()
        }
        return out
    }

    /** Scale so the loud speech frames sit at [TARGET_SPEECH_DB], with a soft peak limit. */
    private fun matchLoudness(x: FloatArray, sr: Int): FloatArray {
        val frame = max(1, sr * FRAME_MS / 1000)
        val n = x.size / frame
        if (n == 0) return x
        val db = frameDb(x, frame, n).sorted()
        val p90 = db[(n * 9) / 10]
        var gain = 10f.pow((TARGET_SPEECH_DB - p90) / 20f).coerceIn(0.25f, 8f)
        var peak = 0f
        for (v in x) peak = max(peak, abs(v))
        if (peak * gain > 0.95f) gain = 0.95f / peak
        return FloatArray(x.size) { x[it] * gain }
    }
}
