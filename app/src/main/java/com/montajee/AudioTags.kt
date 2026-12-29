package com.montajee

import java.io.File
import java.io.RandomAccessFile

/**
 * كتابة بيانات الملف (العنوان/الفنان/الألبوم) جوه ملف الصوت نفسه، مش في اسم الملف بس.
 * MP3: تاج ID3v2.3 في أول الملف (TIT2/TPE1/TALB) بترميز UTF-16.
 */
object AudioTags {

    fun write(file: File, format: String, title: String, artist: String, album: String): Boolean {
        if (title.isBlank() && artist.isBlank() && album.isBlank()) return false
        return try {
            when (format.lowercase()) {
                "mp3" -> prependId3(file, title, artist, album)
                else -> false
            }
        } catch (_: Throwable) { false }
    }

    private fun frame(id: String, text: String): ByteArray {
        val body = ByteArray(1 + text.toByteArray(Charsets.UTF_16).size)
        body[0] = 1                                   // UTF-16 مع BOM
        text.toByteArray(Charsets.UTF_16).copyInto(body, 1)
        val out = ByteArray(10 + body.size)
        id.toByteArray(Charsets.ISO_8859_1).copyInto(out, 0)
        val s = body.size                             // synchsafe size
        out[4] = ((s shr 21) and 0x7f).toByte()
        out[5] = ((s shr 14) and 0x7f).toByte()
        out[6] = ((s shr 7) and 0x7f).toByte()
        out[7] = (s and 0x7f).toByte()
        body.copyInto(out, 10)
        return out
    }

    /** يبني تاج ID3v2.3 كامل من الحقول اللي المستخدم كتبها. */
    fun id3v2(title: String, artist: String, album: String): ByteArray {
        val frames = ArrayList<ByteArray>()
        if (title.isNotBlank()) frames.add(frame("TIT2", title))
        if (artist.isNotBlank()) frames.add(frame("TPE1", artist))
        if (album.isNotBlank()) frames.add(frame("TALB", album))
        val body = frames.fold(ByteArray(0)) { acc, f -> acc + f }
        val head = ByteArray(10)
        head[0] = 'I'.code.toByte(); head[1] = 'D'.code.toByte(); head[2] = '3'.code.toByte()
        head[3] = 3; head[4] = 0; head[5] = 0
        head[6] = ((body.size shr 21) and 0x7f).toByte()
        head[7] = ((body.size shr 14) and 0x7f).toByte()
        head[8] = ((body.size shr 7) and 0x7f).toByte()
        head[9] = (body.size and 0x7f).toByte()
        return head + body
    }

    private fun prependId3(file: File, title: String, artist: String, album: String): Boolean {
        val tag = id3v2(title, artist, album)
        if (tag.size <= 10) return false
        val tmp = File(file.parentFile, file.name + ".tagtmp")
        RandomAccessFile(file, "r").use { input ->
            RandomAccessFile(tmp, "rw").use { out ->
                out.setLength(0)
                out.write(tag)
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        }
        return try {
            if (file.delete()) tmp.renameTo(file) else false
        } catch (_: Throwable) { false }
    }
}
