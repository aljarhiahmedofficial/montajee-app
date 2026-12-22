package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** التأكد إن ملف MP3 الناتج فعلاً بالمعدل المختار (بنقرا هيدر فريم MP3). */
class Mp3BitrateTest {

    private val sr = 44100

    private fun encode(bitrate: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val enc = Mp3Encoder(sr, 1, bitrate)
        val n = sr * 2
        val pcm = ShortArray(n) { i -> (sin(2 * PI * 440.0 * i / sr) * 12000).toInt().toShort() }
        enc.encode(pcm, n, 1, out)
        enc.flush(out)
        enc.close()
        return out.toByteArray()
    }

    /** أول فريم MP3: بنستخرج الـbitrate index من البايت الرابع. */
    private fun firstFrameBitrateKbps(data: ByteArray): Int {
        var i = 0
        while (i + 4 < data.size) {
            if ((data[i].toInt() and 0xff) == 0xFF && (data[i + 1].toInt() and 0xE0) == 0xE0) {
                val idx = (data[i + 2].toInt() and 0xF0) shr 4
                // MPEG1 Layer III bitrate table
                val table = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
                return table.getOrElse(idx) { 0 }
            }
            i++
        }
        return 0
    }

    @Test
    fun mp3HonoursRequestedBitrate() {
        val a = firstFrameBitrateKbps(encode(64))
        val b = firstFrameBitrateKbps(encode(128))
        val c = firstFrameBitrateKbps(encode(192))
        println("MP3 bitrates: 64->$a 128->$b 192->$c")
        assertTrue("MP3 64k: $a", a == 64)
        assertTrue("MP3 128k: $b", b == 128)
        assertTrue("MP3 192k: $c", c == 192)
    }
}
