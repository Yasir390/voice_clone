package app.voxly.audio

import kotlin.math.PI
import kotlin.math.cos

/**
 * Streaming WSOLA (waveform-similarity overlap-add) time-stretcher.
 * Changes speaking rate without changing pitch. Used by the system TTS service,
 * where we hand PCM to Android ourselves (in-app playback uses AudioTrack's own
 * time-stretch instead).
 *
 * rate > 1 = faster. Feed chunks with [process]; call [flush] at the end.
 */
class TimeStretcher(sampleRate: Int, private val rate: Float) {
    private val frame = sampleRate * 30 / 1000          // 30 ms analysis window
    private val hopOut = frame / 2                       // 50 % overlap synthesis
    private val tolerance = sampleRate * 8 / 1000        // ±8 ms similarity search
    private val window = FloatArray(frame) { (0.5 - 0.5 * cos(2 * PI * it / frame)).toFloat() }

    private var input = FloatArray(sampleRate * 4)
    private var inLen = 0
    private var inBase = 0L                // absolute index of input[0]
    private var analysisPos = 0.0          // absolute nominal read position
    private var prevPos = 0L               // absolute start of previously used frame
    private var started = false
    private val overlap = FloatArray(frame) // pending overlap-add tail

    val isIdentity = rate in 0.97f..1.03f

    fun process(chunk: FloatArray): FloatArray {
        if (isIdentity) return chunk
        append(chunk)
        return run(final = false)
    }

    fun flush(): FloatArray {
        if (isIdentity) return FloatArray(0)
        val out = run(final = true)
        // Emit the remaining half-window tail.
        return out + overlap.copyOf(hopOut)
    }

    private fun append(chunk: FloatArray) {
        if (inLen + chunk.size > input.size) input = input.copyOf(maxOf(input.size * 2, inLen + chunk.size))
        System.arraycopy(chunk, 0, input, inLen, chunk.size)
        inLen += chunk.size
    }

    private fun at(abs: Long): Float {
        val i = (abs - inBase).toInt()
        return if (i in 0 until inLen) input[i] else 0f
    }

    private fun run(final: Boolean): FloatArray {
        val out = ArrayList<FloatArray>()
        val inEnd = inBase + inLen
        while (true) {
            val nominal = analysisPos.toLong()
            val need = nominal + tolerance + frame + hopOut
            if (!final && need > inEnd) break
            if (final && nominal >= inEnd) break

            // Find the offset whose frame best continues the previous one.
            var best = 0
            if (started) {
                val natural = prevPos + hopOut
                var bestScore = Float.NEGATIVE_INFINITY
                var d = -tolerance
                while (d <= tolerance) {
                    val cand = nominal + d
                    if (cand < inBase) { d += 2; continue }
                    var score = 0f
                    var k = 0
                    while (k < hopOut) { score += at(natural + k) * at(cand + k); k += 2 }
                    if (score > bestScore) { bestScore = score; best = d }
                    d += 2
                }
            }
            val pos = nominal + best
            started = true
            prevPos = pos

            // Overlap-add the windowed frame; the first hopOut samples are now final.
            for (k in 0 until frame) overlap[k] += at(pos + k) * window[k]
            out += overlap.copyOf(hopOut)
            System.arraycopy(overlap, hopOut, overlap, 0, frame - hopOut)
            java.util.Arrays.fill(overlap, frame - hopOut, frame, 0f)

            analysisPos += hopOut * rate
        }
        compact()
        val total = out.sumOf { it.size }
        val res = FloatArray(total)
        var o = 0
        for (a in out) { System.arraycopy(a, 0, res, o, a.size); o += a.size }
        return res
    }

    /** Drop consumed input that can no longer be referenced. */
    private fun compact() {
        val keepFrom = minOf(analysisPos.toLong() - tolerance, prevPos) - 1
        val drop = (keepFrom - inBase).toInt()
        if (drop > 0 && drop < inLen) {
            System.arraycopy(input, drop, input, 0, inLen - drop)
            inLen -= drop
            inBase += drop
        }
    }
}
