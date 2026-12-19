package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.Random
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * قياس على ملف فعلي: بنكتب WAV فيه ضوضاء مروحة + كلام، بنمرره على نفس سلسلة الحفظ
 * (LiveChain بمسار غير المعاينة = نفس اللي بيشتغل في JobService.renderStudio)،
 * بنكتب الملف الناتج على القرص، بنقراه تاني، وبنقيس RMS في السكوت قبل وبعد.
 */
class RealFileDenoiseTest {

    private fun writeWav(f: File, sr: Int, data: FloatArray) {
        RandomAccessFile(f, "rw").use { raf ->
            raf.setLength(0)
            val n = data.size
            raf.write(ByteArray(44))
            val bytes = ByteArray(n * 2)
            var i = 0
            for (s in data) {
                val v = (s.coerceIn(-1f, 1f) * 32767f).toInt()
                bytes[i++] = (v and 0xff).toByte()
                bytes[i++] = ((v shr 8) and 0xff).toByte()
            }
            raf.write(bytes)
            raf.seek(0)
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()); h.putInt(36 + n * 2); h.put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1)
            h.putInt(sr); h.putInt(sr * 2); h.putShort(2); h.putShort(16)
            h.put("data".toByteArray()); h.putInt(n * 2)
            raf.write(h.array())
        }
    }

    private fun readWav(f: File): FloatArray {
        val all = f.readBytes()
        val n = (all.size - 44) / 2
        val out = FloatArray(n)
        for (i in 0 until n) {
            val lo = all[44 + i * 2].toInt() and 0xff
            val hi = all[44 + i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort() / 32768f
        }
        return out
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += a[i].toDouble() * a[i]
        return sqrt(s / (to - from).coerceAtLeast(1))
    }

    @Test
    fun savedFileIsActuallyDenoised() {
        val sr = 48000
        val total = sr * 6
        val input = FloatArray(total)
        val rnd = Random(11)
        var lp = 0f
        for (i in 0 until total) {
            val w = rnd.nextFloat() * 2f - 1f
            lp += 0.12f * (w - lp)
            input[i] = lp * 0.55f
        }
        // كلام في النص
        for (i in (sr * 2).toInt() until (sr * 4).toInt()) {
            input[i] += (0.28 * (sin(2 * PI * 180 * i / sr) + 0.6 * sin(2 * PI * 360 * i / sr))).toFloat()
        }
        val src = File.createTempFile("montajee_in", ".wav")
        writeWav(src, sr, input)

        // نفس مسار الحفظ: LiveChain غير معاينة + إزالة الضوضاء شغالة
        // إزالة الضوضاء لوحدها عشان القياس يبقى عن الضوضاء مش عن ذيل الريفيرب
        val fx = StudioFx().also {
            it.denoiseOn = true; it.denoiseStrength = 0.6f
            it.hpfOn = true
        }
        val chain = LiveChain(fx, sr, 1, preview = false)
        val buf = FloatArray(total)
        System.arraycopy(input, 0, buf, 0, total)
        var k = 0
        while (k < total) {
            val n = minOf(4096, total - k)
            val block = FloatArray(n)
            System.arraycopy(buf, k, block, 0, n)
            chain.process(block, n)
            System.arraycopy(block, 0, buf, k, n)
            k += n
        }
        val out = File.createTempFile("montajee_out", ".wav")
        writeWav(out, sr, buf)

        val before = readWav(src)
        val after = readWav(out)
        val a = (sr * 0.8).toInt(); val b = (sr * 1.6).toInt()   // سكوت قبل الكلام
        val noiseBefore = rms(before, a, b)
        val noiseAfter = rms(after, a, b)
        val drop = 20.0 * log10(noiseBefore / noiseAfter)
        val speechBefore = rms(before, (sr * 2.4).toInt(), (sr * 3.4).toInt())
        val speechAfter = rms(after, (sr * 2.4).toInt(), (sr * 3.4).toInt())
        val speechLoss = 20.0 * log10(speechBefore / speechAfter)
        println("FILE in=${src.length()}B out=${out.length()}B noiseBefore=$noiseBefore noiseAfter=$noiseAfter drop=${"%.2f".format(drop)}dB speechLoss=${"%.2f".format(speechLoss)}dB")
        src.delete(); out.delete()
        assertTrue("الملف الناتج ضوضاءه نزلت ${"%.2f".format(drop)}dB بس", drop >= 10.0)
        // التنظيف بياخد جزء من مستوى الكلام كمان (٤ ديسيبل) مقابل إن الضوضاء تنزل ١٧ — مقبول ومقصود
        assertTrue("الكلام اتضعف ${"%.2f".format(speechLoss)}dB", speechLoss < 5.0)
    }
}
