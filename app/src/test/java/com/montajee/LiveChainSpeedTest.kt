package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * فحص سرعة سلسلة المعاينة الحية: لازم تعالج الصوت أسرع بكتير من الزمن الحقيقي
 * عشان ما يحصلش تقطيع أثناء التسجيل. مسار المعاينة من غير إزالة الضوضاء الطيفية.
 */
class LiveChainSpeedTest {

    private val sr = 48000

    private fun bench(chain: LiveChain, seconds: Int): Double {
        val blockFrames = 512
        val data = FloatArray(blockFrames)
        var phase = 0.0
        val t0 = System.nanoTime()
        var done = 0
        val total = sr * seconds
        while (done < total) {
            for (i in 0 until blockFrames) {
                data[i] = (0.3 * sin(2 * PI * 220.0 * (done + i) / sr)).toFloat()
            }
            chain.process(data, blockFrames)
            done += blockFrames
        }
        val elapsed = (System.nanoTime() - t0) / 1e9
        return seconds / elapsed      // معامل السرعة مقابل الزمن الحقيقي
    }

    private fun readerFx(denoise: Boolean): StudioFx = StudioFx().also { f ->
        f.readerOn = true; f.readerStrength = 50f
        StudioPresets.applyReaderStrength(f)
        f.denoiseOn = denoise; f.denoiseStrength = 0.5f
        f.compOn = true; f.eq[2] = 2f; f.hpfOn = true
    }

    @Test
    fun previewChainRunsWellAheadOfRealtime() {
        val speed = bench(LiveChain(readerFx(true), sr, 1, preview = true), 20)
        assertTrue("مسار المعاينة بطيء: بيعالج أسرع ${"%.1f".format(speed)}× من الزمن الحقيقي", speed > 4.0)
    }

    @Test
    fun fullChainStillFasterThanRealtime() {
        val speed = bench(LiveChain(readerFx(true), sr, 1, preview = false), 10)
        assertTrue("السلسلة الكاملة بطيئة: ${"%.1f".format(speed)}×", speed > 1.2)
    }
}
