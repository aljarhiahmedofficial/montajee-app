package com.montajee

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** قراءة وكتابة WAV 16 بت بأي عدد قنوات. كل المعالجة بتشتغل على نسخة، والملف الأصلي مش بيتلمس. */
object WavIo {

    class Audio(val rate: Int, val channels: Int, val data: Array<FloatArray>) {
        val frames: Int get() = if (data.isEmpty()) 0 else data[0].size
        fun durationMs(): Long = if (rate <= 0) 0 else frames * 1000L / rate
    }

    fun read(f: File): Audio {
        RandomAccessFile(f, "r").use { raf ->
            val head = ByteArray(12)
            raf.readFully(head)
            var rate = 44100
            var ch = 1
            while (raf.filePointer < raf.length() - 8) {
                val id = ByteArray(4); raf.readFully(id)
                val size = java.nio.ByteBuffer.wrap(ByteArray(4).also { raf.readFully(it) })
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).int
                when (String(id)) {
                    "fmt " -> {
                        val b = ByteArray(size); raf.readFully(b)
                        val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        bb.short; ch = bb.short.toInt().coerceIn(1, 8); rate = bb.int; bb.int; bb.short; bb.short
                    }
                    "data" -> {
                        val len = min(size.toLong(), raf.length() - raf.filePointer).toInt()
                        val b = ByteArray(len); raf.readFully(b)
                        val frames = len / 2 / ch
                        val out = Array(ch) { FloatArray(frames) }
                        for (i in 0 until frames) for (c in 0 until ch) {
                            val lo = b[(i * ch + c) * 2].toInt() and 0xff
                            val hi = b[(i * ch + c) * 2 + 1].toInt()
                            out[c][i] = ((hi shl 8) or lo).toShort() / 32768f
                        }
                        return Audio(rate, ch, out)
                    }
                    else -> raf.seek(raf.filePointer + size)
                }
            }
        }
        return Audio(44100, 1, arrayOf(FloatArray(0)))
    }

    fun write(f: File, a: Audio) {
        val frames = a.frames
        val ch = a.channels
        val dataBytes = frames * ch * 2
        RandomAccessFile(f, "rw").use { raf ->
            raf.setLength(0)
            val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            hdr.put("RIFF".toByteArray()); hdr.putInt(36 + dataBytes); hdr.put("WAVE".toByteArray())
            hdr.put("fmt ".toByteArray()); hdr.putInt(16); hdr.putShort(1); hdr.putShort(ch.toShort())
            hdr.putInt(a.rate); hdr.putInt(a.rate * ch * 2); hdr.putShort((ch * 2).toShort()); hdr.putShort(16)
            hdr.put("data".toByteArray()); hdr.putInt(dataBytes)
            raf.write(hdr.array())
            val block = 8192
            val buf = ByteArray(block * ch * 2)
            var i = 0
            while (i < frames) {
                val n = min(block, frames - i)
                for (k in 0 until n) for (c in 0 until ch) {
                    val v = (a.data[c][i + k] * 32767f).toInt().coerceIn(-32768, 32767)
                    val o = (k * ch + c) * 2
                    buf[o] = (v and 0xff).toByte()
                    buf[o + 1] = ((v shr 8) and 0xff).toByte()
                }
                raf.write(buf, 0, n * ch * 2)
                i += n
            }
        }
    }
}

/** أداة تحرير واحدة: النوع وبارامتراتها. كل أداة بتاخد ملف وترجّع ملف جديد. */
class ToolParams {
    @Volatile var kind = "normalize"
    @Volatile var a = 0f
    @Volatile var b = 0f
    @Volatile var c = 0f
    @Volatile var startMs = 0L
    @Volatile var endMs = 0L
    @Volatile var eq = FloatArray(10)
    @Volatile var extraPath: String? = null
    @Volatile var fx: StudioFx? = null

    fun copy() = ToolParams().also {
        it.kind = kind; it.a = a; it.b = b; it.c = c
        it.startMs = startMs; it.endMs = endMs; it.extraPath = extraPath; it.fx = fx
        for (i in eq.indices) it.eq[i] = eq[i]
    }
}

/** أدوات تحرير الصوت (نقل ميزات محرر صوت احترافي) — كلها DSP خالص على نسخة من الملف. */
object AudioTools {

    private fun dbToGain(db: Float) = 10f.pow(db.coerceIn(-60f, 24f) / 20f)

    fun apply(src: WavIo.Audio, p: ToolParams, other: WavIo.Audio?, progress: (Int) -> Unit = {}): WavIo.Audio {
        val rate = src.rate
        return when (p.kind) {
            "delete" -> cut(src, listOf(p.startMs to p.endMs), false)
            "trim" -> cut(src, listOf(p.startMs to p.endMs), true)
            "silence" -> insertSilence(src, p.startMs, (p.endMs - p.startMs).coerceAtLeast(50L))
            "fadein" -> fade(src, p.a.toLong(), true)
            "fadeout" -> fade(src, p.a.toLong(), false)
            "normalize" -> normalize(src, p.a)
            "amplify" -> amplify(src, p.a)
            "compress" -> compress(src, p.a, p.b, p.c, p.eq[0])
            "eq" -> eq10(src, p.eq)
            "pitch" -> pitch(src, p.a)
            "speed" -> speed(src, p.a)
            "tempo" -> tempo(src, p.a)
            "echo" -> echo(src, p.a, p.b, p.c)
            "reverb" -> reverb(src, p.a, p.b, p.c)
            "vocoder" -> vocoder(src, p.a, p.b)
            "dererverb" -> deReverb(src, p.a)
            "clean" -> voiceCleaner(src, p.a)
            "denoise" -> denoise(src, p.a)
            "fx" -> p.fx?.let { liveFx(src, it) } ?: src
            "mono" -> channels(src, 1)
            "stereo" -> channels(src, 2)
            "muteL" -> muteSide(src, 0)
            "muteR" -> muteSide(src, 1)
            "append" -> if (other == null) src else append(src, other)
            "mix" -> if (other == null) src else mix(src, other, p.a, p.b)
            else -> src
        }.also { progress(100) }
    }

    // ---------- helpers ----------

    private fun copyOf(a: WavIo.Audio): WavIo.Audio =
        WavIo.Audio(a.rate, a.channels, Array(a.channels) { a.data[it].copyOf() })

    private fun cut(src: WavIo.Audio, ranges: List<Pair<Long, Long>>, keep: Boolean): WavIo.Audio {
        val rate = src.rate
        val n = src.frames
        val segsMs = ranges.map { (s, e) ->
            val a = (s.coerceAtLeast(0) * rate / 1000).toInt().coerceAtMost(n)
            val b = (e.coerceAtLeast(0) * rate / 1000).toInt().coerceAtMost(n)
            min(a, b) to max(a, b)
        }.sortedBy { it.first }
        val keepMask = BooleanArray(n) { !keep }
        for ((a, b) in segsMs) for (i in a until b) keepMask[i] = keep
        val count = keepMask.count { it }
        if (count <= 0) return WavIo.Audio(rate, src.channels, Array(src.channels) { FloatArray(0) })
        val out = Array(src.channels) { FloatArray(count) }
        var k = 0
        for (i in 0 until n) if (keepMask[i]) { for (c in 0 until src.channels) out[c][k] = src.data[c][i]; k++ }
        return WavIo.Audio(rate, src.channels, out)
    }

    private fun insertSilence(src: WavIo.Audio, atMs: Long, lenMs: Long): WavIo.Audio {
        val rate = src.rate
        val at = (atMs * rate / 1000).toInt().coerceIn(0, src.frames)
        val len = (lenMs * rate / 1000).toInt().coerceAtLeast(1)
        val out = Array(src.channels) { c ->
            FloatArray(src.frames + len).also {
                System.arraycopy(src.data[c], 0, it, 0, at)
                System.arraycopy(src.data[c], at, it, at + len, src.frames - at)
            }
        }
        return WavIo.Audio(rate, src.channels, out)
    }

    private fun fade(src: WavIo.Audio, ms: Long, isIn: Boolean): WavIo.Audio {
        val out = copyOf(src)
        val len = ((ms * src.rate / 1000).toInt()).coerceIn(0, src.frames)
        if (len <= 0) return out
        for (c in 0 until src.channels) {
            val d = out.data[c]
            for (i in 0 until len) {
                val g = i.toFloat() / len
                if (isIn) d[i] *= g else d[d.size - 1 - i] *= g
            }
        }
        return out
    }

    private fun normalize(src: WavIo.Audio, targetDb: Float): WavIo.Audio {
        var peak = 0f
        for (c in 0 until src.channels) for (v in src.data[c]) { val a = abs(v); if (a > peak) peak = a }
        if (peak <= 1e-5f) return copyOf(src)
        val g = dbToGain(targetDb) / peak
        val out = copyOf(src)
        for (c in 0 until src.channels) for (i in out.data[c].indices)
            out.data[c][i] = (out.data[c][i] * g).coerceIn(-1f, 1f)
        return out
    }

    private fun amplify(src: WavIo.Audio, db: Float): WavIo.Audio {
        val g = dbToGain(db)
        val out = copyOf(src)
        for (c in 0 until src.channels) for (i in out.data[c].indices) out.data[c][i] = tanh(out.data[c][i] * g)
        return out
    }

    private fun compress(src: WavIo.Audio, thresholdDb: Float, ratio: Float, attackMs: Float, makeupDb: Float): WavIo.Audio {
        val out = copyOf(src)
        val atk = exp(-1f / ((attackMs.coerceIn(1f, 200f) / 1000f) * src.rate))
        val rel = exp(-1f / (0.15f * src.rate))
        for (c in 0 until src.channels) {
            var env = 0f
            for (i in out.data[c].indices) {
                val x = out.data[c][i]
                val a = abs(x)
                env = if (a > env) a * (1f - atk) + env * atk else a * (1f - rel) + env * rel
                val db = 20f * kotlin.math.log10(env.coerceAtLeast(1e-6f))
                val over = db - thresholdDb
                val reduce = if (over > 0f) over * (1f - 1f / ratio.coerceIn(1f, 20f)) else 0f
                out.data[c][i] = tanh(x * dbToGain(-reduce) * dbToGain(makeupDb))
            }
        }
        return out
    }

    private class Biquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun p(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y; return y
        }
        fun peaking(f0: Double, gainDb: Double, q: Double, sr: Int) {
            val a = 10.0.pow(gainDb / 40.0); val w = 2.0 * PI * f0 / sr
            val al = sin(w) / (2.0 * q); val cw = cos(w)
            val a0 = 1 + al / a
            b0 = ((1 + al * a) / a0).toFloat(); b1 = ((-2 * cw) / a0).toFloat(); b2 = ((1 - al * a) / a0).toFloat()
            a1 = ((-2 * cw) / a0).toFloat(); a2 = ((1 - al / a) / a0).toFloat()
        }
        fun highPass(f0: Double, q: Double, sr: Int) {
            val w = 2.0 * PI * f0 / sr; val al = sin(w) / (2.0 * q); val cw = cos(w)
            val a0 = 1 + al
            b0 = ((1 + cw) / 2 / a0).toFloat(); b1 = (-(1 + cw) / a0).toFloat(); b2 = b0
            a1 = ((-2 * cw) / a0).toFloat(); a2 = ((1 - al) / a0).toFloat()
        }
    }

    private val eqFreqs = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

    private fun eq10(src: WavIo.Audio, gains: FloatArray): WavIo.Audio {
        val out = copyOf(src)
        for (c in 0 until src.channels) {
            val bands = Array(10) { Biquad() }
            for (b in 0 until 10) bands[b].peaking(eqFreqs[b].toDouble().coerceAtMost(src.rate * 0.45), gains[b].toDouble(), 1.0, src.rate)
            for (i in out.data[c].indices) {
                var x = out.data[c][i]
                for (b in 0 until 10) x = bands[b].p(x)
                out.data[c][i] = x
            }
        }
        return out
    }

    private fun pitch(src: WavIo.Audio, semitones: Float): WavIo.Audio {
        if (abs(semitones) < 0.05f) return copyOf(src)
        val ratio = Shifter.ratioFor(semitones.toDouble())
        val out = Array(src.channels) { FloatArray(src.frames) }
        for (c in 0 until src.channels) {
            val sh = Shifter(1024)
            for (i in 0 until src.frames) { sh.push(src.data[c][i]); out[c][i] = sh.read(ratio) }
        }
        return WavIo.Audio(src.rate, src.channels, out)
    }

    private fun speed(src: WavIo.Audio, rateFactor: Float): WavIo.Audio {
        val r = rateFactor.coerceIn(0.25f, 4f)
        val outFrames = (src.frames / r).toInt().coerceAtLeast(1)
        val out = Array(src.channels) { c ->
            FloatArray(outFrames) { i ->
                val pos = i * r
                val i0 = pos.toInt().coerceIn(0, src.frames - 1)
                val i1 = (i0 + 1).coerceAtMost(src.frames - 1)
                val fr = pos - i0
                src.data[c][i0] * (1f - fr) + src.data[c][i1] * fr
            }
        }
        return WavIo.Audio(src.rate, src.channels, out)
    }

    /** تغيير الإيقاع مع الحفاظ على الطبقة: تسريع ثم إرجاع الطبقة. */
    private fun tempo(src: WavIo.Audio, rateFactor: Float): WavIo.Audio {
        val sped = speed(src, rateFactor)
        val back = pitch(sped, -12f * kotlin.math.log2(rateFactor.coerceIn(0.25f, 4f)))
        val n = min(sped.frames, back.frames)
        return WavIo.Audio(src.rate, src.channels, Array(src.channels) { back.data[it].copyOf(n) })
    }

    private fun echo(src: WavIo.Audio, delayMs: Float, feedback: Float, mix: Float): WavIo.Audio {
        val out = copyOf(src)
        val d = (delayMs * src.rate / 1000).toInt().coerceIn(1, src.rate * 2)
        for (c in 0 until src.channels) {
            val line = FloatArray(d)
            var idx = 0
            for (i in 0 until src.frames) {
                val delayed = line[idx]
                line[idx] = src.data[c][i] + delayed * feedback.coerceIn(0f, 0.85f)
                out.data[c][i] = src.data[c][i] + delayed * mix.coerceIn(0f, 1f)
                idx = (idx + 1) % d
            }
        }
        return out
    }

    private fun reverb(src: WavIo.Audio, room: Float, damp: Float, mix: Float): WavIo.Audio {
        val out = copyOf(src)
        val combTune = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        val apTune = intArrayOf(556, 441, 341, 225)
        val fb = 0.7f + 0.28f * room.coerceIn(0f, 1f)
        val dp = 0.1f + 0.7f * damp.coerceIn(0f, 1f)
        for (c in 0 until src.channels) {
            val combs = Array(8) { i -> FloatArray(max(8, (combTune[i] + c * 23) * src.rate / 44100)) }
            val cIdx = IntArray(8)
            val cStore = FloatArray(8)
            val aps = Array(4) { i -> FloatArray(max(8, (apTune[i] + c * 23) * src.rate / 44100)) }
            val aIdx = IntArray(4)
            for (i in 0 until src.frames) {
                val x = src.data[c][i] * 0.015f
                var acc = 0f
                for (k in 0 until 8) {
                    val b = combs[k]
                    val o = b[cIdx[k]]
                    cStore[k] = o * (1f - dp) + cStore[k] * dp
                    b[cIdx[k]] = x + cStore[k] * fb
                    cIdx[k] = (cIdx[k] + 1) % b.size
                    acc += o
                }
                for (k in 0 until 4) {
                    val b = aps[k]
                    val buf = b[aIdx[k]]
                    b[aIdx[k]] = acc + buf * 0.5f
                    acc = -acc + buf
                    aIdx[k] = (aIdx[k] + 1) % b.size
                }
                out.data[c][i] = src.data[c][i] + acc * mix.coerceIn(0f, 1f) * 3f
            }
        }
        return out
    }

    private fun vocoder(src: WavIo.Audio, note: Float, mix: Float): WavIo.Audio {
        val out = copyOf(src)
        val bands = 8
        val freq = 261.63 * Shifter.ratioFor(note.toDouble())
        for (c in 0 until src.channels) {
            val mod = Array(bands) { Biquad() }
            val car = Array(bands) { Biquad() }
            for (b in 0 until bands) {
                val f = 150.0 * Math.pow(2000.0 / 150.0, b.toDouble() / (bands - 1))
                mod[b].peaking(f, 12.0, 3.0, src.rate)
                car[b].peaking(f, 12.0, 3.0, src.rate)
            }
            val env = FloatArray(bands)
            var phase = 0.0
            for (i in 0 until src.frames) {
                phase += 2.0 * PI * freq / src.rate
                if (phase > 2 * PI) phase -= 2 * PI
                val carrier = if (phase < PI) 0.6f else -0.6f
                var acc = 0f
                for (b in 0 until bands) {
                    val m = abs(mod[b].p(src.data[c][i]))
                    env[b] = max(m, env[b] * 0.985f)
                    acc += car[b].p(carrier) * env[b] * 8f
                }
                out.data[c][i] = src.data[c][i] * (1f - mix) + acc * mix
            }
        }
        return out
    }

    /** تقليل صدى المكان: موسّع لأسفل بمهاجمة سريعة حتى تختفي ذيول الصوت. */
    private fun deReverb(src: WavIo.Audio, strength: Float): WavIo.Audio {
        val out = copyOf(src)
        val s = strength.coerceIn(0f, 1f)
        val atk = exp(-1f / (0.004f * src.rate))
        val rel = exp(-1f / ((0.02f + 0.18f * s) * src.rate))
        for (c in 0 until src.channels) {
            var env = 0f
            for (i in 0 until src.frames) {
                val x = src.data[c][i]
                val a = abs(x)
                env = if (a > env) a * (1f - atk) + env * atk else a * (1f - rel) + env * rel
                val gate = if (env < 0.02f + 0.1f * s) 1f - s * 0.85f else 1f
                out.data[c][i] = x * gate
            }
        }
        return out
    }

    private fun voiceCleaner(src: WavIo.Audio, strength: Float): WavIo.Audio {
        val s = strength.coerceIn(0f, 1f)
        val out = copyOf(src)
        for (c in 0 until src.channels) {
            val hp = Biquad(); hp.highPass(80.0 + 40.0 * s, 0.7, src.rate)
            val presence = Biquad(); presence.peaking(3000.0, 2.0 + 3.0 * s, 1.0, src.rate)
            for (i in 0 until src.frames) out.data[c][i] = presence.p(hp.p(src.data[c][i]))
        }
        val compressed = compress(out, -22f, 3f, 6f, 2f + 2f * s)
        return normalize(compressed, -1f)
    }

    /** إزالة ضوضاء طيفية حقيقية (تعمل على الكلام نفسه). */
    private fun denoise(src: WavIo.Audio, strength: Float): WavIo.Audio {
        val dp = DenoiseParams().also { it.strength = strength.coerceIn(0f, 1f); it.enabled = true }
        val eng = DenoiseEngine(dp, src.rate, src.channels)
        val frames = src.frames
        val inter = FloatArray(frames * src.channels)
        for (i in 0 until frames) for (c in 0 until src.channels) inter[i * src.channels + c] = src.data[c][i]
        val out = FloatArray(inter.size)
        var written = 0
        var read = 0
        val block = 1024
        while (read < frames) {
            val n = min(block, frames - read)
            val chunk = FloatArray(n * src.channels)
            System.arraycopy(inter, read * src.channels, chunk, 0, n * src.channels)
            val produced = eng.process(chunk, n, out)
            written = produced
            System.arraycopy(out, 0, inter, read * src.channels, min(written * src.channels, inter.size - read * src.channels))
            read += n
        }
        val res = Array(src.channels) { c -> FloatArray(frames) { i -> inter[i * src.channels + c] } }
        return WavIo.Audio(src.rate, src.channels, res)
    }

    /** سلسلة مؤثرات الغناء (Voloco) على ملف كامل. */
    private fun liveFx(src: WavIo.Audio, fx: StudioFx): WavIo.Audio {
        val chain = LiveChain(fx, src.rate, src.channels)
        val inter = FloatArray(src.frames * src.channels)
        for (i in 0 until src.frames) for (c in 0 until src.channels) inter[i * src.channels + c] = src.data[c][i]
        var k = 0
        val block = 4096
        while (k < src.frames) {
            val n = min(block, src.frames - k)
            val chunk = FloatArray(n * src.channels)
            System.arraycopy(inter, k * src.channels, chunk, 0, n * src.channels)
            chain.process(chunk, n)
            System.arraycopy(chunk, 0, inter, k * src.channels, n * src.channels)
            k += n
        }
        val res = Array(src.channels) { c -> FloatArray(src.frames) { i -> inter[i * src.channels + c] } }
        return WavIo.Audio(src.rate, src.channels, res)
    }

    private fun channels(src: WavIo.Audio, want: Int): WavIo.Audio {
        if (want == 1 && src.channels == 1) return copyOf(src)
        if (want == 2 && src.channels == 2) return copyOf(src)
        return if (want == 1) {
            val mono = FloatArray(src.frames) { i ->
                var s = 0f
                for (c in 0 until src.channels) s += src.data[c][i]
                s / src.channels
            }
            WavIo.Audio(src.rate, 1, arrayOf(mono))
        } else {
            val l = FloatArray(src.frames)
            for (i in 0 until src.frames) l[i] = src.data[0][i]
            WavIo.Audio(src.rate, 2, arrayOf(l.copyOf(), l.copyOf()))
        }
    }

    private fun muteSide(src: WavIo.Audio, side: Int): WavIo.Audio {
        val st = if (src.channels == 2) copyOf(src) else channels(src, 2)
        if (side < st.channels) st.data[side].fill(0f)
        return st
    }

    private fun append(a: WavIo.Audio, b: WavIo.Audio): WavIo.Audio {
        val ch = max(a.channels, b.channels)
        val na = if (a.channels < ch) channels(a, ch) else a
        val nb = if (b.channels < ch) channels(b, ch) else b
        val out = Array(ch) { c ->
            FloatArray(na.frames + nb.frames).also {
                System.arraycopy(na.data[c], 0, it, 0, na.frames)
                System.arraycopy(nb.data[c], 0, it, na.frames, nb.frames)
            }
        }
        return WavIo.Audio(a.rate, ch, out)
    }

    private fun mix(a: WavIo.Audio, b: WavIo.Audio, gainA: Float, gainB: Float): WavIo.Audio {
        val ch = max(a.channels, b.channels)
        val na = if (a.channels < ch) channels(a, ch) else a
        val nb = if (b.channels < ch) channels(b, ch) else b
        val n = max(na.frames, nb.frames)
        val ga = dbToGain(gainA)
        val gb = dbToGain(gainB)
        val out = Array(ch) { c ->
            FloatArray(n) { i ->
                val x = if (i < na.frames) na.data[c][i] * ga else 0f
                val y = if (i < nb.frames) nb.data[c][i] * gb else 0f
                tanh(x + y)
            }
        }
        return WavIo.Audio(a.rate, ch, out)
    }
}
