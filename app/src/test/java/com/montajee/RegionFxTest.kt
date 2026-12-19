package com.montajee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * إثبات إن مؤثرات المناطق مش بتلمس الصوت اللي برّه المنطقة (على مستوى الـPCM قبل الترميز)،
 * بملف ستيريو بمحتوى مختلف يمين وشمال عشان نكشف أي إزاحة قنوات.
 */
class RegionFxTest {

    private val sr = 48000
    private val ch = 2

    private fun stereo(secs: Int): ShortArray {
        val n = sr * secs
        val d = ShortArray(n * ch)
        for (i in 0 until n) {
            d[i * 2] = (sin(2 * PI * 440.0 * i / sr) * 12000).toInt().toShort()
            d[i * 2 + 1] = (sin(2 * PI * 880.0 * i / sr) * 9000).toInt().toShort()
        }
        return d
    }

    private fun run(input: ShortArray, regions: List<Job.Region>): ShortArray {
        val core = RegionFxCore(sr, ch, regions)
        val data = input.copyOf()
        val block = 1024
        var k = 0
        while (k < data.size) {
            val n = minOf(block, data.size - k)
            val part = data.copyOfRange(k, k + n)
            core.process(part, n / ch)
            System.arraycopy(part, 0, data, k, n)
            k += n
        }
        return data
    }

    private fun echoFx(mix: Float) = StudioFx().also {
        it.echoOn = true; it.echoMs = 250f; it.echoFeedback = 0.4f; it.echoMix = mix
        it.touch()
    }

    private fun corr(a: ShortArray, b: ShortArray, channel: Int, from: Int, to: Int): Double {
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        var i = from
        while (i < to) {
            val x = a[i * ch + channel].toDouble()
            val y = b[i * ch + channel].toDouble()
            sab += x * y; saa += x * x; sbb += y * y
            i += 7
        }
        return if (saa == 0.0 || sbb == 0.0) 0.0 else sab / sqrt(saa * sbb)
    }

    @Test
    fun outsideRegionIsByteIdenticalStereo() {
        val input = stereo(6)
        val regions = listOf(Job.Region(2000, 4000, echoFx(0.9f)))
        val out = run(input, regions)
        var diffOutside = 0
        for (i in 0 until 2000 * sr / 1000) for (c in 0 until ch) if (out[i * ch + c] != input[i * ch + c]) diffOutside++
        for (i in 4000 * sr / 1000 until sr * 6) for (c in 0 until ch) if (out[i * ch + c] != input[i * ch + c]) diffOutside++
        var diffInside = 0
        for (i in 2000 * sr / 1000 until 4000 * sr / 1000) for (c in 0 until ch) if (out[i * ch + c] != input[i * ch + c]) diffInside++
        // كل قناة لازم تفضل مرتبطة بمحتواها (440 شمال و880 يمين) — لو القنوات اتبدلت الارتباط بيقع
        val cL = corr(out, input, 0, 2000 * sr / 1000, 4000 * sr / 1000)
        val cR = corr(out, input, 1, 2000 * sr / 1000, 4000 * sr / 1000)
        println("REGION outsideDiff=$diffOutside insideDiff=$diffInside corrL=${"%.2f".format(cL)} corrR=${"%.2f".format(cR)}")
        assertEquals("الصوت برّه المنطقة اتغيّر", 0, diffOutside)
        assertTrue("المنطقة ما اتغيّرتش: $diffInside", diffInside > 10000)
        assertTrue("قناة الشمال اتلخبطت: $cL", cL > 0.5)
        assertTrue("قناة اليمين اتلخبطت: $cR", cR > 0.5)
    }

    @Test
    fun threeRegionsDifferentEffects() {
        val input = stereo(9)
        val regions = listOf(
            Job.Region(1000, 2000, echoFx(0.9f)),
            Job.Region(4000, 5000, StudioFx().also { it.reverbOn = true; it.revMix = 0.6f; it.touch() }),
            Job.Region(7000, 8000, StudioFx().also { it.distOn = true; it.distMix = 0.9f; it.touch() }),
        )
        val out = run(input, regions)
        var outside = 0
        val inside = intArrayOf(0, 0, 0)
        for (i in 0 until sr * 9) {
            val ms = i * 1000L / sr
            val r = regions.indexOfFirst { ms >= it.startMs && ms < it.endMs }
            for (c in 0 until ch) {
                if (r < 0) { if (out[i * ch + c] != input[i * ch + c]) outside++ }
                else if (out[i * ch + c] != input[i * ch + c]) inside[r]++
            }
        }
        println("REGIONS outsideDiff=$outside inside=${inside.toList()}")
        assertEquals("الصوت برّه المناطق اتغيّر", 0, outside)
        inside.forEach { assertTrue("منطقة ما اتغيّرتش: ${inside.toList()}", it > 3000) }
    }
}
