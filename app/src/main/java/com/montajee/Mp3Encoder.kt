package com.montajee

import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mpg.MPGLib
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import java.io.OutputStream

/**
 * MP3 encoder built on the pure-Java LAME port (jump3r), used instead of the javax.sound
 * wrapper that ships with the library because Android has no javax.sound.
 */
class Mp3Encoder(sampleRate: Int, channels: Int, bitrateKbps: Int, quality: Int = 5) {

    private val lame = Lame()
    private val gfp: LameGlobalFlags
    private var closed = false

    init {
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val ga = GainAnalysis()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()
        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        gfp = lame.lame_init()
        gfp.num_channels = channels.coerceIn(1, 2)
        gfp.in_samplerate = sampleRate
        gfp.out_samplerate = sampleRate
        gfp.mode = if (channels <= 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        gfp.brate = bitrateKbps
        gfp.quality = quality
        id3.id3tag_init(gfp)
        gfp.write_id3tag_automatic = false
        val rc = lame.lame_init_params(gfp)
        if (rc < 0) error("MP3 init failed ($rc)")
    }

    /** Encodes interleaved 16-bit PCM samples (already converted to Int) and appends MP3 bytes. */
    fun encode(pcm: ShortArray, count: Int, channels: Int, out: OutputStream) {
        val frames = count / channels
        if (frames <= 0) return
        val left = IntArray(frames)
        val right = IntArray(frames)
        if (channels >= 2) {
            for (i in 0 until frames) {
                left[i] = pcm[i * 2].toInt() shl 16
                right[i] = pcm[i * 2 + 1].toInt() shl 16
            }
        } else {
            for (i in 0 until frames) {
                val v = pcm[i].toInt() shl 16
                left[i] = v
                right[i] = v
            }
        }
        val buf = ByteArray((frames * 5) / 4 + 7200)
        val n = lame.lame_encode_buffer_int(gfp, left, right, frames, buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
    }

    fun flush(out: OutputStream) {
        val buf = ByteArray(7200)
        val n = lame.lame_encode_flush(gfp, buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
    }

    fun close() {
        if (!closed) { closed = true; try { lame.lame_close(gfp) } catch (_: Throwable) {} }
    }
}
