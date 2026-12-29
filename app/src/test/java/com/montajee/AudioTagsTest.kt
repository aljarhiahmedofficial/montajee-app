package com.montajee

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** التأكد إن بيانات الملف بتتكتب جوه ملف MP3 نفسه، وبتتقرا منه. */
class AudioTagsTest {

    @Test
    fun id3TagsAreWrittenIntoTheFile() {
        val f = File.createTempFile("montajee_tags", ".mp3")
        val sr = 44100
        val out = ByteArrayOutputStream()
        val enc = Mp3Encoder(sr, 1, 128)
        val pcm = ShortArray(sr) { i -> (sin(2 * PI * 440.0 * i / sr) * 12000).toInt().toShort() }
        enc.encode(pcm, pcm.size, 1, out)
        enc.flush(out)
        enc.close()
        f.writeBytes(out.toByteArray())

        val ok = AudioTags.write(f, "mp3", "سورة الزمر", "الجارحي", "تلاوات")
        val bytes = f.readBytes()
        val hasTag = bytes.size > 3 && bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()
        // قراءة التاج زي أي مشغل: بنلف على الفريمات ونفك النص
        val frames = HashMap<String, String>()
        if (hasTag) {
            var p = 10
            while (p + 10 <= bytes.size) {
                val id = String(bytes, p, 4, Charsets.ISO_8859_1)
                if (id[0] == '\u0000') break
                val size = ((bytes[p + 4].toInt() and 0x7f) shl 21) or
                    ((bytes[p + 5].toInt() and 0x7f) shl 14) or
                    ((bytes[p + 6].toInt() and 0x7f) shl 7) or
                    (bytes[p + 7].toInt() and 0x7f)
                if (size <= 0 || p + 10 + size > bytes.size) break
                val enc = bytes[p + 10].toInt()
                val body = bytes.copyOfRange(p + 11, p + 10 + size)
                frames[id] = if (enc == 1) String(body, Charsets.UTF_16) else String(body, Charsets.UTF_8)
                p += 10 + size
            }
        }
        val hasTitle = frames["TIT2"]?.contains("سورة الزمر") == true
        val hasArtist = frames["TPE1"]?.contains("الجارحي") == true
        val hasAlbum = frames["TALB"]?.contains("تلاوات") == true
        println("TAGS ok=$ok id3=$hasTag frames=${frames.keys} title=$hasTitle artist=$hasArtist album=$hasAlbum")
        f.delete()
        assertTrue("التاج ما اتكتبش", ok && hasTag)
        assertTrue("العنوان مش جوه الملف", hasTitle)
        assertTrue("الفنان مش جوه الملف", hasArtist)
        assertTrue("الألبوم مش جوه الملف", hasAlbum)
    }
}
