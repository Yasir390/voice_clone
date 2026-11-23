package app.voxly.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-voice tone matching for cloned voices.
 *
 * Pocket TTS reproduces a cloned speaker's pitch well but renders the spectral envelope
 * toward its training average (measured on a real clone: 1–3 kHz "presence" 4–6 dB weaker
 * than the speaker's recording). We measure that difference once per voice — reference
 * recording vs. the model's own output for that voice — across octave bands, and apply the
 * correction as a small peaking-EQ cascade to everything generated with the voice.
 */
object VoiceMatch {

    /** Octave band centres (Hz). */
    val CENTERS = floatArrayOf(125f, 250f, 500f, 1000f, 2000f, 4000f, 7000f)
    private const val MAX_GAIN_DB = 7f
    private const val EQ_Q = 1.1

    /** Calibration sentence generated once when a voice is created. */
    const val CALIBRATION_TEXT =
        "Hello! This is my own voice. I love long walks on sunny afternoons, " +
            "and a good cup of coffee with friends."

    /** Band levels in dB relative to the mean band level (shape only, loudness-independent). */
    fun profile(x: FloatArray, sr: Int): FloatArray {
        val levels = FloatArray(CENTERS.size) { b ->
            val fc = CENTERS[b].toDouble()
            if (fc >= sr / 2.2) return@FloatArray Float.NaN
            val k = bandPass(fc, sr, 1.414)
            val y = biquad(x, k)
            var e = 0.0
            for (v in y) e += v.toDouble() * v
            (10 * log10(e / x.size + 1e-15)).toFloat()
        }
        val valid = levels.filter { !it.isNaN() }
        val mean = valid.average().toFloat()
        return FloatArray(levels.size) { if (levels[it].isNaN()) 0f else levels[it] - mean }
    }

    /**
     * EQ gains (dB per band) that move [generated] toward [reference]. Two refinement passes
     * because neighbouring peaking filters overlap.
     */
    fun computeEq(reference: PcmAudio, generated: PcmAudio): FloatArray {
        val target = profile(resampleLinear(reference.samples, reference.sampleRate, generated.sampleRate), generated.sampleRate)
        val gains = FloatArray(CENTERS.size)
        repeat(3) {
            val shaped = Filter(gains, generated.sampleRate).process(generated.samples)
            val now = profile(shaped, generated.sampleRate)
            for (b in gains.indices) {
                gains[b] = (gains[b] + 0.8f * (target[b] - now[b])).coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)
            }
        }
        // Keep overall loudness neutral: remove the mean gain.
        val mean = gains.average().toFloat()
        for (b in gains.indices) gains[b] = (gains[b] - mean).coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)
        // Phone mics roll off the top octave; don't copy that dullness into the voice.
        val top = gains.lastIndex
        gains[top] = gains[top].coerceAtLeast(-3f)
        return gains
    }

    /**
     * Median fundamental frequency (Hz) of voiced speech, via normalised autocorrelation on
     * 40 ms frames at 12 kHz. Null if too little voiced audio.
     */
    fun medianF0(audio: PcmAudio): Float? {
        val sr = 12_000
        val x = resampleLinear(audio.samples, audio.sampleRate, sr)
        val frame = sr * 40 / 1000
        val hop = sr * 10 / 1000
        val minLag = sr / 400
        val maxLag = sr / 70
        var peak = 0f
        for (v in x) peak = kotlin.math.max(peak, kotlin.math.abs(v))
        val gate = peak * 0.05f
        val f0s = ArrayList<Float>()
        var o = 0
        while (o + frame + maxLag < x.size) {
            var e = 0.0
            for (i in 0 until frame) e += x[o + i] * x[o + i]
            if (sqrt(e / frame) >= gate) {
                var bestLag = -1
                var best = 0.0
                for (lag in minLag..maxLag) {
                    var c = 0.0; var e2 = 0.0
                    for (i in 0 until frame) { c += x[o + i] * x[o + i + lag]; e2 += x[o + i + lag] * x[o + i + lag] }
                    val r = c / sqrt(e * e2 + 1e-12)
                    if (r > best) { best = r; bestLag = lag }
                }
                if (best > 0.6 && bestLag > 0) f0s += sr.toFloat() / bestLag
            }
            o += hop
        }
        if (f0s.size < 30) return null
        f0s.sort()
        return f0s[f0s.size / 2]
    }

    /** Pitch ratio speaker/model, applied only when the gap is audible (≥ 3 %), clamped to ±12 %. */
    fun pitchRatio(reference: PcmAudio, generated: PcmAudio): Float? {
        val a = medianF0(reference) ?: return null
        val b = medianF0(generated) ?: return null
        val r = (a / b).coerceIn(0.88f, 1.14f)
        return if (kotlin.math.abs(r - 1f) >= 0.03f) r else null
    }

    /**
     * Streaming pitch shifter that keeps duration: WSOLA-stretch by `ratio`, then resample
     * by `ratio`. Used to match a cloned voice's pitch to the speaker's.
     */
    class PitchShifter(sr: Int, private val ratio: Float) {
        private val stretch = app.voxly.audio.TimeStretcher(sr, 1f / ratio)
        private var carry = FloatArray(0)
        private var pos = 0.0

        fun process(chunk: FloatArray): FloatArray = resample(stretch.process(chunk))
        fun flush(): FloatArray = resample(stretch.flush(), final = true)

        private fun resample(input: FloatArray, final: Boolean = false): FloatArray {
            val buf = if (carry.isEmpty()) input else carry + input
            val out = ArrayList<Float>(((buf.size - pos) / ratio).toInt() + 2)
            while (pos + 1 < buf.size) {
                val j = pos.toInt()
                val f = (pos - j).toFloat()
                out += buf[j] * (1 - f) + buf[j + 1] * f
                pos += ratio
            }
            val keepFrom = pos.toInt().coerceAtMost(buf.size)
            carry = if (final) FloatArray(0) else buf.copyOfRange(keepFrom, buf.size)
            pos -= keepFrom
            return out.toFloatArray()
        }
    }

    /** Streaming peaking-EQ cascade (state kept across chunks). */
    class Filter(gains: FloatArray, private val sr: Int) {
        private val stages = gains.indices.filter { kotlin.math.abs(gains[it]) >= 0.3f && CENTERS[it] < sr / 2.2 }
            .map { Stage(peaking(CENTERS[it].toDouble(), sr, EQ_Q, gains[it].toDouble())) }
        private val outGain: Float = 1f

        val isIdentity get() = stages.isEmpty()

        fun process(chunk: FloatArray): FloatArray {
            if (stages.isEmpty()) return chunk
            var y = chunk.copyOf()
            for (s in stages) s.run(y)
            for (i in y.indices) y[i] = (y[i] * outGain).coerceIn(-1f, 1f)
            return y
        }

        private class Stage(val k: DoubleArray) {
            var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
            fun run(buf: FloatArray) {
                for (i in buf.indices) {
                    val x0 = buf[i].toDouble()
                    val y0 = (k[0] * x0 + k[1] * x1 + k[2] * x2 - k[4] * y1 - k[5] * y2) / k[3]
                    x2 = x1; x1 = x0; y2 = y1; y1 = y0
                    buf[i] = y0.toFloat()
                }
            }
        }
    }

    // ------------------------------------------------------------ biquads (RBJ)

    private fun peaking(f0: Double, sr: Int, q: Double, gainDb: Double): DoubleArray {
        val a = 10.0.pow(gainDb / 40)
        val w = 2 * PI * f0 / sr
        val al = sin(w) / (2 * q)
        val c = cos(w)
        return doubleArrayOf(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    private fun bandPass(f0: Double, sr: Int, q: Double): DoubleArray {
        val w = 2 * PI * f0 / sr
        val al = sin(w) / (2 * q)
        val c = cos(w)
        return doubleArrayOf(al, 0.0, -al, 1 + al, -2 * c, 1 - al)
    }

    private fun biquad(x: FloatArray, k: DoubleArray): FloatArray {
        val out = FloatArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val x0 = x[i].toDouble()
            val y0 = (k[0] * x0 + k[1] * x1 + k[2] * x2 - k[4] * y1 - k[5] * y2) / k[3]
            x2 = x1; x1 = x0; y2 = y1; y1 = y0
            out[i] = y0.toFloat()
        }
        return out
    }

    /** Good enough for spectral *measurement* (not playback). */
    private fun resampleLinear(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to) return x
        // Low-pass before decimating so energy above the new Nyquist doesn't alias into the bands.
        val src = if (to < from) {
            var y = x
            val k = lowPass(to * 0.45, from)
            repeat(2) { y = biquad(y, k) }
            y
        } else x
        val n = (src.size.toLong() * to / from).toInt()
        val ratio = from.toDouble() / to
        return FloatArray(n) { i ->
            val p = i * ratio
            val j = p.toInt()
            val f = (p - j).toFloat()
            if (j + 1 < src.size) src[j] * (1 - f) + src[j + 1] * f else src[src.size - 1]
        }
    }

    private fun lowPass(f0: Double, sr: Int): DoubleArray {
        val w = 2 * PI * f0 / sr
        val c = cos(w); val al = sin(w) / (2 * sqrt(0.5))
        val b0 = (1 - c) / 2
        return doubleArrayOf(b0, 1 - c, b0, 1 + al, -2 * c, 1 - al)
    }
}
