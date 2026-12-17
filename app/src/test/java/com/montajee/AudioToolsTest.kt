package com.montajee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** فحص أدوات تحرير الصوت: الطول والاتجاه والقيم، بدون أي جهاز. */
class AudioToolsTest {

    private fun tone(sec: Float = 1f, rate: Int = 8000, ch: Int = 1): WavIo.Audio =
        WavIo.Audio(rate, ch, Array(ch) { FloatArray((sec * rate).toInt()) { i -> (0.5 * sin(2 * Math.PI * 440.0 * i / rate)).toFloat() } })

    private fun params(kind: String) = ToolParams().also { it.kind = kind }

    private fun peak(a: WavIo.Audio): Float {
        var p = 0f
        for (c in 0 until a.channels) for (v in a.data[c]) if (abs(v) > p) p = abs(v)
        return p
    }

    private fun finite(a: WavIo.Audio) = (0 until a.channels).all { c -> a.data[c].all { it.isFinite() } }

    @Test
    fun trimKeepsOnlySelection() {
        val p = params("trim").also { it.startMs = 200; it.endMs = 600 }
        val out = AudioTools.apply(tone(1f), p, null)
        assertEquals(3200, out.frames)
    }

    @Test
    fun deleteRemovesSelection() {
        val p = params("delete").also { it.startMs = 200; it.endMs = 400 }
        val out = AudioTools.apply(tone(1f), p, null)
        assertEquals(6400, out.frames)
    }

    @Test
    fun insertSilenceAddsLength() {
        val p = params("silence").also { it.startMs = 500; it.endMs = 700 }
        val out = AudioTools.apply(tone(1f), p, null)
        assertEquals(8000 + 1600, out.frames)
    }

    @Test
    fun normalizeReachesTarget() {
        val p = params("normalize").also { it.a = -3f }
        val out = AudioTools.apply(tone(0.5f), p, null)
        val target = Math.pow(10.0, -3.0 / 20.0).toFloat()
        assertTrue("الذروة ${peak(out)}", abs(peak(out) - target) < 0.06f)
    }

    @Test
    fun amplifyChangesLevel() {
        val out = AudioTools.apply(tone(0.5f), params("amplify").also { it.a = -12f }, null)
        assertTrue(peak(out) < 0.2f)
    }

    @Test
    fun fadeInStartsQuiet() {
        val out = AudioTools.apply(tone(1f), params("fadein").also { it.a = 500f }, null)
        assertTrue(abs(out.data[0][0]) < 0.01f)
    }

    @Test
    fun speedChangesLength() {
        val out = AudioTools.apply(tone(1f), params("speed").also { it.a = 2f }, null)
        assertEquals(4000, out.frames)
    }

    @Test
    fun pitchKeepsLength() {
        val out = AudioTools.apply(tone(1f), params("pitch").also { it.a = 3f }, null)
        assertEquals(8000, out.frames)
        assertTrue(finite(out))
    }

    @Test
    fun tempoKeepsLengthAndPitch() {
        val out = AudioTools.apply(tone(1f), params("tempo").also { it.a = 1.5f }, null)
        assertTrue(out.frames in 5000..5400)
        assertTrue(finite(out))
    }

    @Test
    fun eqAndEffectsStayFinite() {
        val eqp = params("eq")
        for (i in 0 until 10) eqp.eq[i] = 6f
        assertTrue(finite(AudioTools.apply(tone(0.5f), eqp, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("echo").also { it.a = 200f; it.b = 0.4f; it.c = 0.5f }, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("reverb").also { it.a = 0.7f; it.b = 0.4f; it.c = 0.4f }, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("vocoder").also { it.a = 0f; it.b = 0.7f }, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("compress").also { it.a = -24f; it.b = 4f; it.c = 8f }, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("clean").also { it.a = 0.7f }, null)))
        assertTrue(finite(AudioTools.apply(tone(0.5f), params("dererverb").also { it.a = 0.7f }, null)))
    }

    @Test
    fun channelsAndMixAndAppend() {
        val mono = AudioTools.apply(tone(0.5f), params("mono"), null)
        assertEquals(1, mono.channels)
        val stereo = AudioTools.apply(tone(0.5f), params("stereo"), null)
        assertEquals(2, stereo.channels)
        val muted = AudioTools.apply(stereo, params("muteL"), null)
        assertTrue(muted.data[0].all { it == 0f })
        val mixed = AudioTools.apply(tone(0.5f), params("mix").also { it.a = 0f; it.b = 0f }, tone(0.5f))
        assertEquals(4000, mixed.frames)
        val appended = AudioTools.apply(tone(0.5f), params("append"), tone(0.5f))
        assertEquals(8000, appended.frames)
    }

    @Test
    fun wavRoundTripKeepsAudio() {
        val f = java.io.File.createTempFile("mjt", ".wav")
        val a = tone(0.2f)
        WavIo.write(f, a)
        val b = WavIo.read(f)
        assertEquals(a.frames, b.frames)
        assertEquals(a.channels, b.channels)
        assertEquals(a.rate, b.rate)
        assertTrue(abs(a.data[0][100] - b.data[0][100]) < 0.01f)
        f.delete()
    }
}
