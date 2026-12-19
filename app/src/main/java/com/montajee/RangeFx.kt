package com.montajee

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/**
 * قلب المعالجة على المناطق: بيمشي على الصوت عينة بعينة، والعينات اللي برّه أي منطقة
 * بتعدّي زي ما هي بالظبط (من غير أي لمس)، والعينات اللي جوه منطقة هي بس اللي بتدخل
 * سلسلة المؤثرات، مع fade قصير في أول وآخر كل منطقة عشان مفيش طقة.
 */
class RegionFxCore(
    private val sampleRate: Int,
    private val channels: Int,
    private val regions: List<Job.Region>,
    private val fadeMs: Long = 8,
) {
    private var pos = 0L
    private var active = -1
    private var chain: LiveChain? = null
    private val tmp = FloatArray(channels)

    private fun fadeGain(ms: Long, r: Job.Region): Float {
        var g = 1f
        val a = ms - r.startMs
        val b = r.endMs - ms
        if (a < fadeMs) g = (a.toFloat() / fadeMs).coerceIn(0f, 1f)
        if (b < fadeMs) g = minOf(g, (b.toFloat() / fadeMs).coerceIn(0f, 1f))
        return g
    }

    fun process(data: ShortArray, frames: Int) {
        for (n in 0 until frames) {
            val ms = pos * 1000L / sampleRate
            var want = -1
            for (i in regions.indices) {
                val r = regions[i]
                if (ms >= r.startMs && ms < r.endMs) { want = i; break }
            }
            if (want != active) {
                active = want
                chain = if (want >= 0) LiveChain(regions[want].fx, sampleRate, channels) else null
            }
            val c = chain
            if (c != null) {
                val r = regions[want]
                for (ch in 0 until channels) tmp[ch] = data[n * channels + ch] / 32768f
                c.process(tmp, 1)
                val g = fadeGain(ms, r)
                for (ch in 0 until channels) {
                    data[n * channels + ch] = (tmp[ch] * g * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                }
            }
            pos++
        }
    }
}

/** مؤثر صوتي على مناطق محددة من الفيديو، على المسار كله في تمريرة واحدة. */
@OptIn(UnstableApi::class)
class RegionsFxProcessor(
    private val regions: List<Job.Region>,
    private val fadeMs: Long = 8,
) : BaseAudioProcessor() {
    private var fmt: AudioFormat? = null
    private var core: RegionFxCore? = null
    private var scratch = ShortArray(0)

    @Throws(UnhandledAudioFormatException::class)
    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        fmt = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush() {
        val f = fmt ?: return
        core = RegionFxCore(f.sampleRate, f.channelCount, regions, fadeMs)
    }

    override fun onReset() { core = null }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val e = core ?: return
        val f = fmt ?: return
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val frames = (remaining / 2) / f.channelCount
        if (frames <= 0) return
        val need = frames * f.channelCount
        if (scratch.size < need) scratch = ShortArray(need)
        for (i in 0 until need) scratch[i] = inputBuffer.short
        e.process(scratch, frames)
        val out = replaceOutputBuffer(need * 2)
        for (i in 0 until need) out.putShort(scratch[i])
        out.flip()
    }
}
