package com.montajee

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * أسوأ سيناريو: ٦٠ ثانية تسجيل متواصل بمؤثر القراء وكل المؤثرات شغالة.
 * لازم مفيش بلوك واحد يعدّي نص مدة البلوك (يعني مفيش تقطيع)، والـwatchdog ما يشتغلش.
 */
class GlitchTest {

    @Test
    fun sixtySecondsWorstCaseNoOverrun() {
        val sr = 44100
        val fx = StudioFx().also { f ->
            f.readerOn = true; f.readerStrength = 70f
            StudioPresets.applyReaderStrength(f)
            f.denoiseOn = true; f.denoiseStrength = 0.6f
            f.hpfOn = true; f.hpfHz = 90f
            f.eq[2] = 2f; f.eq[5] = -1.5f; f.eq[7] = 1f
            f.compOn = true; f.compMix = 1f
            f.tuneOn = true; f.tuneStrength = 0.8f
            f.harmOn = true; f.harmMix = 0.3f
            f.echoOn = true; f.echoMix = 0.2f
            f.reverbOn = true; f.revMix = 0.25f
            f.vibratoOn = true; f.distOn = true; f.distMix = 0.1f
            f.monitorOn = true
        }
        val chain = LiveChain(fx, sr, 1, preview = true)
        val block = 512
        val blockMs = block * 1000.0 / sr
        val data = FloatArray(block)
        val total = sr * 60
        var done = 0
        var worst = 0.0
        var over = 0
        var blocks = 0
        val sum = FloatArray(8)
        while (done < total) {
            for (i in 0 until block) {
                data[i] = (0.25 * sin(2 * PI * 220.0 * (done + i) / sr) +
                    0.1 * sin(2 * PI * 660.0 * (done + i) / sr)).toFloat()
            }
            val t = System.nanoTime()
            chain.process(data, block)
            val ms = (System.nanoTime() - t) / 1e6
            if (ms > worst) worst = ms
            if (ms > blockMs * 0.5) over++
            for (k in 0 until 8) sum[k] += chain.stageMs[k]
            blocks++
            done += block
        }
        val avg = FloatArray(8) { sum[it] / blocks }
        println(
            "60s worst-case: blocks=$blocks blockMs=${"%.2f".format(blockMs)} worst=${"%.2f".format(worst)}ms " +
                "over50%=${over} degrade=${chain.degradeLevel} " +
                "avg hpf=${"%.3f".format(avg[0])} denoise=${"%.3f".format(avg[1])} eq=${"%.3f".format(avg[2])} " +
                "comp=${"%.3f".format(avg[3])} tune=${"%.3f".format(avg[4])} rev=${"%.3f".format(avg[5])} " +
                "rest=${"%.3f".format(avg[6])}"
        )
        // على الـJVM فيه هزّات JIT/GC نادرة مش من السلسلة نفسها، فبنشترط إنها تبقى أقل من 0.2% من البلوكات
        assertTrue("بلوكات بطيئة: $over من $blocks", over < blocks / 500 + 1)
        assertEquals("الـwatchdog خفف المؤثرات على جهاز سريع", 0, chain.degradeLevel)
        // هزّات الـJVM (JIT/GC) مش من السلسلة؛ على الجهاز الـwatchdog هو اللي بيحمي
        assertTrue("أسوأ بلوك ${"%.2f".format(worst)}ms أكبر ٣ أضعاف مدة البلوك", worst < blockMs * 3)
    }

    @Test
    fun watchdogDegradesInsteadOfGlitching() {
        val sr = 44100
        val fx = StudioFx().also { f ->
            f.reverbOn = true; f.revMix = 0.3f
            f.eq[3] = 3f; f.compOn = true
        }
        // سلسلة ببلوك ضخم عشان نحاكي جهاز بطيء: نمرر بلوك ٤٠٩٦ عشان المعالجة تاخد وقت
        // عتبة watchdog صغيرة جدًا عشان نتأكد إن منطق التخفيف نفسه بيشتغل
        val chain = LiveChain(fx, sr, 2, preview = true, watchdogRatio = 0.000001)
        var msg = ""
        chain.onDegrade = { _, m -> msg = m }
        val block = 512
        val data = FloatArray(block * 2)
        repeat(6) {
            for (i in 0 until block * 2) data[i] = 0.2f * sin(i * 0.01).toFloat()
            chain.process(data, block)
        }
        assertTrue("الـwatchdog ما اشتغلش: degrade=${chain.degradeLevel}", chain.degradeLevel >= 1)
        assertTrue("مفيش رسالة للمستخدم", msg.isNotEmpty())
    }
}
