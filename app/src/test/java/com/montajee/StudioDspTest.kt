package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** فحص سريع لسلسلة الاستوديو: كل المؤثرات معًا لا تُنتج قيمًا فاسدة ولا صوتًا صامتًا. */
class StudioDspTest {

    private fun run(fx: StudioFx, frames: Int = 24000): FloatArray {
        val chain = LiveChain(fx, 48000, 1)
        val data = FloatArray(frames)
        for (i in 0 until frames) data[i] = (0.4 * sin(2 * PI * 220.0 * i / 48000.0)).toFloat()
        chain.process(data, frames)
        return data
    }

    private fun rms(a: FloatArray): Double {
        var s = 0.0
        for (v in a) s += v.toDouble() * v
        return Math.sqrt(s / a.size)
    }

    @Test
    fun cleanChainPassesAudio() {
        val fx = StudioFx()
        val out = run(fx)
        assertTrue(out.all { it.isFinite() })
        assertTrue("الصوت مقطوع", rms(out) > 0.05)
    }

    @Test
    fun everyModuleTogetherStaysFinite() {
        val fx = StudioFx()
        fx.denoiseOn = true; fx.denoiseStrength = 0.7f
        fx.hpfOn = true; fx.hpfHz = 110f
        for (i in fx.eq.indices) fx.eq[i] = 3f
        fx.compOn = true; fx.compThreshold = -24f; fx.compRatio = 4f; fx.compMakeupDb = 3f
        fx.tuneOn = true; fx.tuneStrength = 1f; fx.tuneSpeed = 0.8f; fx.tuneKey = 0; fx.tuneScale = 1
        fx.harmOn = true; fx.harmDetuneCents = 16f; fx.harmMix = 0.4f
        fx.shiftOn = true; fx.shiftSemitones = 3f; fx.formant = 20f
        fx.vocoderOn = true; fx.vocoderMix = 0.5f
        fx.echoOn = true; fx.echoMs = 250f; fx.echoMix = 0.3f
        fx.reverbOn = true; fx.revMix = 0.3f
        fx.vibratoOn = true; fx.vibDepth = 0.5f
        fx.distOn = true; fx.distMix = 0.4f
        fx.outputGainDb = 2f
        val out = run(fx, 48000)
        assertTrue("قيم فاسدة في الخرج", out.all { it.isFinite() })
        assertTrue("الخرج صامت", rms(out) > 0.01)
    }

    @Test
    fun pitchDetectFindsA440() {
        val n = 1024
        val buf = FloatArray(n)
        for (i in 0 until n) buf[i] = (0.5 * sin(2 * PI * 440.0 * i / 48000.0)).toFloat()
        val hz = PitchDetect.detectHz(buf, n, 48000)
        assertTrue("كشف طبقة غلط: $hz", hz > 420.0 && hz < 460.0)
    }

    @Test
    fun nearestAllowedSnapsToScale() {
        val target = MusicKeys.nearestAllowed(447.0, 0, 1) // دو ماچور
        assertTrue("نوتة غير مسموحة", target > 0.0)
    }
}
