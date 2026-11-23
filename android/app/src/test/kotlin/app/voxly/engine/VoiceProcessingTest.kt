package app.voxly.engine

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class VoiceProcessingTest {

    private fun synthSpeechLike(sr: Int, seconds: Float, endsOnSpeech: Boolean): PcmAudio {
        // Bursts of harmonic "words" separated by pauses, including a long 1 s pause.
        val n = (sr * seconds).toInt()
        val x = FloatArray(n)
        var t = 0
        var word = 0
        while (t < n) {
            val wordLen = sr * 4 / 10
            val pause = if (word == 3) sr else sr / 6
            for (i in 0 until wordLen) if (t + i < n) {
                val ph = (t + i).toDouble() / sr
                x[t + i] = (0.3 * Math.sin(2 * Math.PI * 140 * ph) + 0.1 * Math.sin(2 * Math.PI * 3500 * ph)).toFloat()
            }
            t += wordLen + if (endsOnSpeech && t + wordLen + pause >= n) 0 else pause
            word++
        }
        return PcmAudio(x, sr)
    }

    @Test fun endsOnPauseAndWithinLimit() {
        val out = VoiceProcessing.prepare(synthSpeechLike(48_000, 20f, endsOnSpeech = true))
        val sr = out.sampleRate
        assertTrue("<= 15.1 s", out.samples.size <= sr * 15.1)
        val tail = out.samples.takeLast(sr * 80 / 1000)
        assertTrue("ends with 80 ms of silence", tail.all { abs(it) < 1e-6f })
        assertTrue("enough speech", VoiceProcessing.speechSeconds(out) >= 4f)
    }

    /** Runs on a real recording when VOXLY_SAMPLE points to a WAV; writes the result next to it. */
    @Test fun realSample() {
        val path = System.getenv("VOXLY_SAMPLE") ?: return
        val raw = AudioIO.readWav(File(path))
        val out = VoiceProcessing.prepare(raw)
        val dst = File(path.removeSuffix(".wav") + ".prepared.wav")
        AudioIO.writeWav(dst, out.samples, out.sampleRate)
        println("raw=${raw.durationMs}ms prepared=${out.durationMs}ms speech=${VoiceProcessing.speechSeconds(out)}s -> $dst")
    }
}

class VoiceMatchTest {
    /** VOXLY_REF = speaker recording, VOXLY_GEN = model output for that voice. */
    @Test fun realMatch() {
        val ref = System.getenv("VOXLY_REF") ?: return
        val gen = System.getenv("VOXLY_GEN") ?: return
        val r = AudioIO.readWav(File(ref)); val g = AudioIO.readWav(File(gen))
        val eq = VoiceMatch.computeEq(r, g)
        val fixed = VoiceMatch.Filter(eq, g.sampleRate).process(g.samples)
        fun fmt(a: FloatArray) = a.joinToString(" ") { "%6.1f".format(it) }
        println("bands      " + VoiceMatch.CENTERS.joinToString(" ") { "%6.0f".format(it) })
        println("eq gains   " + fmt(eq))
        println("ref        " + fmt(VoiceMatch.profile(r.samples, r.sampleRate)))
        println("gen before " + fmt(VoiceMatch.profile(g.samples, g.sampleRate)))
        println("gen after  " + fmt(VoiceMatch.profile(fixed, g.sampleRate)))
        AudioIO.writeWav(File(gen.removeSuffix(".wav") + ".matched.wav"), fixed, g.sampleRate)
    }
}

class PitchTest {
    private fun tone(f: Double, sr: Int, sec: Double) = PcmAudio(FloatArray((sr * sec).toInt()) { i ->
        val t = i.toDouble() / sr
        (0.4 * Math.sin(2 * Math.PI * f * t) + 0.2 * Math.sin(2 * Math.PI * 2 * f * t) + 0.1 * Math.sin(2 * Math.PI * 3 * f * t)).toFloat()
    }, sr)

    @Test fun detectsPitch() {
        val f = VoiceMatch.medianF0(tone(120.0, 24_000, 3.0))!!
        assertTrue("got $f", abs(f - 120f) < 3f)
    }

    @Test fun shiftsPitchKeepsDuration() {
        val sr = 24_000
        val src = tone(120.0, sr, 4.0)
        val ps = VoiceMatch.PitchShifter(sr, 1.07f)
        val parts = src.samples.toList().chunked(1920).map { ps.process(it.toFloatArray()) } + listOf(ps.flush())
        val out = parts.fold(FloatArray(0)) { a, b -> a + b }
        val f = VoiceMatch.medianF0(PcmAudio(out, sr))!!
        println("shifted f0=$f len=${out.size} vs ${src.samples.size}")
        assertTrue("pitch ~128.4, got $f", abs(f - 128.4f) < 3f)
        assertTrue("duration kept", abs(out.size - src.samples.size) < sr * 0.1)
    }

    @Test fun realPitch() {
        val ref = System.getenv("VOXLY_REF") ?: return
        val gen = System.getenv("VOXLY_GEN") ?: return
        val r = AudioIO.readWav(File(ref)); val g = AudioIO.readWav(File(gen))
        println("speaker f0=${VoiceMatch.medianF0(r)} model f0=${VoiceMatch.medianF0(g)} ratio=${VoiceMatch.pitchRatio(r, g)}")
    }
}
