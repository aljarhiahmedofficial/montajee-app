package com.montajee

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * سلسلة مؤثرات الغناء/الصوت الحية: كل شيء DSP خالص بدون مكتبات، تعمل على عينات float.
 * تُستخدم في ثلاثة أماكن: المونيتور أثناء التسجيل، معاينة بعد التسجيل، والحفظ النهائي.
 * ترتيب السلسلة: دخل ← فلتر ← تنظيف ← ترددات ← كومبريسور ← طبقة/أوتوتيون ← هارموني ←
 * فوكودر ← إيكو ← ريفيرب ← فيبريتو ← دستورشن ← خرج.
 */
class LiveChain(
    private val p: StudioFx,
    private val sampleRate: Int,
    private val channels: Int,
    /** مسار المعاينة الحية: بيشيل إزالة الضوضاء الطيفية الثقيلة عشان الصوت ما يتقطعش أثناء التسجيل. */
    private val preview: Boolean = false,
    /** وضع الأداء: أجهزة ضعيفة = جاف + ريفيرب خفيف بس، والمؤثرات الكاملة على الملف بعد التسجيل. */
    private val light: Boolean = false,
    /** نسبة الـwatchdog: البلوك اللي بياخد أكتر من النسبة دي من مدة البلوك بيتحسب تقيل. */
    private val watchdogRatio: Double = 0.5,
) {

    /** يتبعت لما الـwatchdog يخفف مؤثر عشان الصوت ما يقطعش (الرسالة للمستخدم). */
    var onDegrade: ((Int, String) -> Unit)? = null
    /** 0 = كل المؤثرات، 1 = بدون ريفيرب، 2 = بدون معادل، 3 = بدون كومبريسور. */
    @Volatile var degradeLevel = 0
        private set
    /** آخر زمن لكل مرحلة بالمللي (تشخيص): فلتر، تنظيف، معادل، كومبريسور، طبقة، إيكو/ريفيرب. */
    val stageMs = FloatArray(8)
    private var overruns = 0

    private class Biquad {
        var b0 = 1f; var b1 = 0f; var b2 = 0f; var a1 = 0f; var a2 = 0f
        var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
        fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }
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
        fun lowPass(f0: Double, q: Double, sr: Int) {
            val w = 2.0 * PI * f0 / sr; val al = sin(w) / (2.0 * q); val cw = cos(w)
            val a0 = 1 + al
            b0 = ((1 - cw) / 2 / a0).toFloat(); b1 = ((1 - cw) / a0).toFloat(); b2 = b0
            a1 = ((-2 * cw) / a0).toFloat(); a2 = ((1 - al) / a0).toFloat()
        }
        fun highPass(f0: Double, q: Double, sr: Int) {
            val w = 2.0 * PI * f0 / sr; val al = sin(w) / (2.0 * q); val cw = cos(w)
            val a0 = 1 + al
            b0 = ((1 + cw) / 2 / a0).toFloat(); b1 = (-(1 + cw) / a0).toFloat(); b2 = b0
            a1 = ((-2 * cw) / a0).toFloat(); a2 = ((1 - al) / a0).toFloat()
        }
        fun bandpass(f0: Double, q: Double, sr: Int) {
            val w = 2.0 * PI * f0 / sr; val al = sin(w) / (2.0 * q); val cw = cos(w)
            val a0 = 1 + al
            b0 = (al / a0).toFloat(); b1 = 0f; b2 = (-al / a0).toFloat()
            a1 = ((-2 * cw) / a0).toFloat(); a2 = ((1 - al) / a0).toFloat()
        }
    }

    private class Comb(size: Int) {
        val buf = FloatArray(size); var i = 0; var store = 0f
        fun p(x: Float, fb: Float, damp: Float): Float {
            val o = buf[i]; store = o * (1f - damp) + store * damp; buf[i] = x + store * fb
            if (++i >= buf.size) i = 0
            return o
        }
    }

    private class Allpass(size: Int) {
        val buf = FloatArray(size); var i = 0
        fun p(x: Float): Float {
            val b = buf[i]; val o = -x + b; buf[i] = x + b * 0.5f
            if (++i >= buf.size) i = 0
            return o
        }
    }

    private val eqBands = Array(channels) { Array(10) { Biquad() } }
    private val hpf = Array(channels) { Biquad() }
    private val hpfZ = Array(channels) { FloatArray(2) }
    private val compEnv = Array(channels) { 0f }
    private val denoise = Array(channels) { DenoiseChannel(sampleRate, p.denoiseStrength, if (preview) 512 else 1024, p.denoiseProtect, p.denoiseGate) }
    /** بيتقفل تلقائيًا لو معالجة البلوك عدّت 60% من مدة البلوك في الوضع الحي. */
    @Volatile private var liveDenoiseAllowed = true
    private val gateEnv = Array(channels) { 0f }
    private val gateGain = Array(channels) { 1f }
    // تقليل ضوضاء متعدد النطاقات: يقيس أرضية الضوضاء في كل نطاق ويخفّضها حتى أثناء الكلام
    private val nbLow = Array(channels) { Biquad() }
    private val nbHigh = Array(channels) { Biquad() }
    private val nbEnvLow = Array(channels) { 0f }
    private val nbEnvMid = Array(channels) { 0f }
    private val nbEnvHigh = Array(channels) { 0f }
    private val nbFloorLow = Array(channels) { 1e-4f }
    private val nbFloorMid = Array(channels) { 1e-4f }
    private val nbFloorHigh = Array(channels) { 1e-4f }

    private val tuneBuf = Array(channels) { FloatArray(1024) }
    private var tuneFill = 0
    private val tuners = Array(channels) { Shifter(1024) }
    private val harmA = Array(channels) { Shifter(1024) }
    private val harmB = Array(channels) { Shifter(1024) }
    private val shifter = Array(channels) { Shifter(1024) }
    private var tuneRatio = 1.0
    private var targetRatio = 1.0

    private val vocBands = 8
    private val vocMod = Array(channels) { Array(vocBands) { Biquad() } }
    private val vocCar = Array(channels) { Array(vocBands) { Biquad() } }
    private val vocEnv = Array(channels) { FloatArray(vocBands) }
    private var carrierPhase = 0.0

    private val maxDelay = sampleRate * 2
    private val echoBuf = Array(channels) { FloatArray(maxDelay) }
    private var echoW = 0
    private val preBuf = Array(channels) { FloatArray((sampleRate * 0.2).toInt().coerceAtLeast(64)) }
    private var preW = 0
    private val combTune = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val apTune = intArrayOf(556, 441, 341, 225)
    private val combs = Array(channels) { c -> Array(8) { Comb(max(8, ((combTune[it] + c * 23) * sampleRate / 44100.0).toInt())) } }
    private val aps = Array(channels) { c -> Array(4) { Allpass(max(8, ((apTune[it] + c * 23) * sampleRate / 44100.0).toInt())) } }
    private val vibBuf = Array(channels) { FloatArray((sampleRate * 0.02).toInt().coerceAtLeast(64)) }
    private var vibW = 0
    private var vibPhase = 0.0

    private var seen = -1
    private var inGain = 1f
    private var outGain = 1f
    private var eqActive = false
    private var hpfOn = false; private var hpfA = 0f
    private var gateOn = false; private var gateThr = 0.01f; private var gateAtk = 0f; private var gateRel = 0f
    private var compOn = false; private var cThr = -20f; private var cRatio = 3f
    private var cAtk = 0f; private var cRel = 0f; private var cMake = 1f; private var cMix = 1f
    private var tuneOn = false; private var tStr = 1f; private var tSpeed = 0.5f; private var tKey = 0; private var tScale = 1
    private var harmOn = false; private var harmRatioA = 1.0; private var harmRatioB = 1.0; private var hMix = 0f; private var hWidth = 0.5f
    private var shiftOn = false; private var shiftRatio = 1.0; private var formant = 0f
    private var vocOn = false; private var vocMix = 0f; private var vocFreq = 130.0
    private var echoOn = false; private var echoSamples = 1; private var echoFb = 0f; private var echoMix = 0f; private var echoDuck = 0f
    private var revOn = false; private var revFb = 0.8f; private var revDamp = 0.3f; private var revMix = 0f; private var preSamples = 1f; private var revWidth = 0.5f
    private var revHpA = 0.03f; private var revLpA = 0.7f; private var deEssA = 0.4f; private var deEssAmt = 0f
    private var preModPhase = 0.0; private var preModDepth = 0f
    private val revHpLp = Array(channels) { 0f }
    private val revLpZ = Array(channels) { 0f }
    private val deEssLp = Array(channels) { 0f }
    private val deEssEnv = Array(channels) { 0f }
    private var vibOn = false; private var vibRate = 5.0; private var vibDepth = 0.3f
    private var distOn = false; private var distDrive = 1f; private var distMix = 0f
    private var limiter = 1f

    private fun refresh() {
        seen = p.version
        inGain = dbToGain(p.inputGainDb); outGain = dbToGain(p.outputGainDb)
        eqActive = p.eq.any { it != 0f }
        for (b in 0 until 10) {
            val f = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)[b]
            for (c in 0 until channels) eqBands[c][b].peaking(f.toDouble().coerceAtMost(sampleRate * 0.45), p.eq[b].toDouble(), 1.0, sampleRate)
        }
        hpfOn = p.hpfOn
        hpfA = (1.0 / (1.0 + 2.0 * PI * p.hpfHz.coerceIn(40f, 400f) / sampleRate)).toFloat()
        // التنظيف الطيفي على الملف بعد التسجيل بس. مسار المونيتورينج الحي من غير أي طرح طيفي.
        gateOn = p.denoiseOn && !preview
        for (c in 0 until channels) {
            denoise[c].strength = p.denoiseStrength
            denoise[c].protect = p.denoiseProtect
            denoise[c].gateSens = p.denoiseGate
        }
        for (c in 0 until channels) {
            nbLow[c].reset(); nbHigh[c].reset()
            nbLow[c].lowPass(320.0, 0.7, sampleRate)
            nbHigh[c].highPass(3200.0, 0.7, sampleRate)
        }
        gateThr = (0.0006f + (1f - p.denoiseStrength.coerceIn(0f, 1f)) * 0.03f)
        gateAtk = exp(-1f / (0.002f * sampleRate)).coerceIn(0f, 1f)
        gateRel = exp(-1f / (0.12f * sampleRate)).coerceIn(0f, 1f)
        compOn = p.compOn
        cThr = p.compThreshold; cRatio = p.compRatio.coerceIn(1f, 20f)
        cAtk = exp(-1f / ((p.compAttackMs.coerceIn(1f, 200f) / 1000f) * sampleRate)).coerceIn(0f, 1f)
        cRel = exp(-1f / ((p.compReleaseMs.coerceIn(10f, 2000f) / 1000f) * sampleRate)).coerceIn(0f, 1f)
        cMake = dbToGain(p.compMakeupDb); cMix = p.compMix.coerceIn(0f, 1f)
        tuneOn = p.tuneOn; tStr = p.tuneStrength.coerceIn(0f, 1f)
        tSpeed = p.tuneSpeed.coerceIn(0f, 1f); tKey = p.tuneKey; tScale = p.tuneScale
        harmOn = p.harmOn
        harmRatioA = Shifter.ratioFor(p.harmDetuneCents.toDouble())
        harmRatioB = Shifter.ratioFor(-p.harmDetuneCents.toDouble())
        hMix = p.harmMix.coerceIn(0f, 1f) * if (p.harmVoices > 1) 1f else 0.6f
        hWidth = p.harmWidth.coerceIn(0f, 1f)
        shiftOn = p.shiftOn && abs(p.shiftSemitones) > 0.01f
        shiftRatio = Shifter.ratioFor(p.shiftSemitones.toDouble())
        formant = p.formant.coerceIn(-100f, 100f)
        vocOn = p.vocoderOn; vocMix = p.vocoderMix.coerceIn(0f, 1f)
        vocFreq = 261.63 * Shifter.ratioFor(p.vocoderNote.toDouble() + 0.0)
        echoOn = p.echoOn
        echoSamples = (p.echoMs * sampleRate / 1000f).toInt().coerceIn(1, maxDelay - 1)
        echoFb = p.echoFeedback.coerceIn(0f, 0.85f); echoMix = p.echoMix.coerceIn(0f, 1f)
        echoDuck = p.echoDuck.coerceIn(0f, 1f)
        revOn = p.reverbOn && degradeLevel < 1; revFb = 0.7f + 0.28f * p.revRoom.coerceIn(0f, 1f)
        revDamp = 0.1f + 0.7f * p.revDamp.coerceIn(0f, 1f); revMix = p.revMix.coerceIn(0f, 1f)
        revWidth = p.revWidth.coerceIn(0f, 1f)
        preSamples = (p.revPreDelayMs * sampleRate / 1000f).coerceIn(1f, (preBuf[0].size - 3).toFloat())
        revHpA = (1.0 - exp(-2.0 * PI * p.revHpHz.coerceIn(40f, 600f) / sampleRate)).toFloat()
        revLpA = (1.0 - exp(-2.0 * PI * p.revLpHz.coerceIn(2000f, 16000f) / sampleRate)).toFloat()
        deEssA = (1.0 - exp(-2.0 * PI * 4500.0 / sampleRate)).toFloat()
        deEssAmt = p.revDeEss.coerceIn(0f, 1f)
        // موديوليشن خفيف على البري ديلاي بيمنع الرنين المعدني بتاع الـcomb filters.
        preModDepth = (0.00035f * sampleRate).coerceAtLeast(0.5f)
        vibOn = p.vibratoOn; vibRate = p.vibRateHz.coerceIn(0.2f, 10f).toDouble()
        vibDepth = p.vibDepth.coerceIn(0f, 1f)
        distOn = p.distOn; distDrive = 1f + p.distDrive.coerceIn(0f, 1f) * 24f; distMix = p.distMix.coerceIn(0f, 1f)

        if (light) {
            // جهاز ضعيف: جاف + ريفيرب خفيف بس. أي مؤثر تقيل بيتطبق على الملف بعد التسجيل.
            tuneOn = false; harmOn = false; shiftOn = false; vocOn = false
            echoOn = false; distOn = false; vibOn = false; compOn = false; eqActive = false
            revOn = p.reverbOn; revMix = minOf(p.revMix.coerceIn(0f, 1f), 0.18f)
            revFb = 0.66f; revDamp = 0.55f
        }
        // درجات التخفيف التلقائي (watchdog): 1 ريفيرب، 2 معادل، 3 كومبريسور
        if (degradeLevel >= 1) revOn = false
        if (degradeLevel >= 2) eqActive = false
        if (degradeLevel >= 3) compOn = false
    }

    /** يعالج [frames] إطارًا في [data] (متشابكة) في مكانها. */
    fun process(data: FloatArray, frames: Int) {
        if (seen != p.version) refresh()
        val watch = preview
        val t0 = if (watch) System.nanoTime() else 0L
        var tHpf = 0L; var tDen = 0L; var tEq = 0L; var tComp = 0L; var tTune = 0L; var tRev = 0L
        val inv = 1f / (1f + 0f)
        for (n in 0 until frames) {
            // كشف الطبقة كل 512 عينة قبل المعالجة
            if (tuneOn && channels > 0) {
                val ch0 = data[n * channels]
                tuneBuf[0][tuneFill] = ch0
                tuneFill++
                if (tuneFill >= 512) {
                    tuneFill = 0
                    val hz = PitchDetect.detectHz(tuneBuf[0], tuneBuf[0].size, sampleRate)
                    if (hz > 0) {
                        val target = MusicKeys.nearestAllowed(hz, tKey, tScale)
                        val semis = PitchDetect.semitones(hz, target) * tStr
                        targetRatio = Shifter.ratioFor(semis)
                    } else targetRatio = 1.0
                }
                // سرعة الرجوع للطبقة: كلما زادت السرعة اقتربنا أسرع من الهدف
                val k = 0.02 + 0.30 * tSpeed
                tuneRatio += (targetRatio - tuneRatio) * k
                if (tuneRatio.isNaN()) tuneRatio = 1.0
            }
            var monoForDuck = 0f
            for (c in 0 until channels) {
                var x = data[n * channels + c] * inGain

                // فلتر منخفض
                if (hpfOn) {
                    val ts = if (watch && c == 0) System.nanoTime() else 0L
                    val y = hpfA * (hpfZ[c][1] + x - hpfZ[c][0])
                    hpfZ[c][0] = x; hpfZ[c][1] = y; x = y
                    if (ts != 0L) tHpf += System.nanoTime() - ts
                }

                // تقليل ضوضاء طيفي: بصمة ضوضاء + طرح متحفظ + حماية نطاق الكلام + expander ناعم
                if (gateOn) {
                    val ts = if (watch && c == 0) System.nanoTime() else 0L
                    x = denoise[c].next(x)
                    if (ts != 0L) tDen += System.nanoTime() - ts
                }
                // الترددات
                if (eqActive) {
                    val ts = if (watch && c == 0) System.nanoTime() else 0L
                    for (b in 0 until 10) x = eqBands[c][b].p(x)
                    if (ts != 0L) tEq += System.nanoTime() - ts
                }

                // كومبريسور
                if (compOn) {
                    val ts = if (watch && c == 0) System.nanoTime() else 0L
                    val a = abs(x)
                    compEnv[c] = if (a > compEnv[c]) a * (1f - cAtk) + compEnv[c] * cAtk else a * (1f - cRel) + compEnv[c] * cRel
                    val db = 20f * kotlin.math.log10(compEnv[c].coerceAtLeast(1e-6f))
                    val over = db - cThr
                    val reduce = if (over > 0f) over * (1f - 1f / cRatio) else 0f
                    val g = dbToGain(-reduce) * cMake
                    x = x * (1f - cMix) + x * g * cMix
                    if (ts != 0L) tComp += System.nanoTime() - ts
                }

                // أوتوتيون
                if (tuneOn) {
                    tuners[c].push(x)
                    x = tuners[c].read(tuneRatio)
                }

                // هارموني/كورس
                if (harmOn) {
                    harmA[c].push(x); harmB[c].push(x)
                    val a = harmA[c].read(harmRatioA)
                    val b = harmB[c].read(harmRatioB)
                    val pan = if (c == 0) 1f - hWidth * 0.4f else 1f + hWidth * 0.4f
                    x = x * (1f - hMix) + (a + b) * 0.5f * hMix * pan
                }

                // تغيير الطبقة
                if (shiftOn) {
                    shifter[c].push(x)
                    x = shifter[c].read(shiftRatio)
                }

                // لون الصوت (فورمانت) كإمالة ترددات
                if (formant != 0f) {
                    val tilt = dbToGain(formant / 6f)
                    // إمالة بسيطة: نخلط النسخة الأصلية مع نسخة مرفوعة/مخفّضة الحدة
                    x = x * (1f - 0.5f) + x * tilt * 0.5f
                }

                // فوكودر
                if (vocOn) {
                    carrierPhase += 2.0 * PI * vocFreq / sampleRate
                    if (carrierPhase > 2.0 * PI) carrierPhase -= 2.0 * PI
                    val carrier = (if (carrierPhase < PI) 1.0 else -1.0).toFloat() * 0.6f
                    var acc = 0f
                    for (b in 0 until vocBands) {
                        val f = 150.0 * Math.pow(2000.0 / 150.0, b.toDouble() / (vocBands - 1))
                        vocMod[c][b].bandpass(f, 3.0, sampleRate)
                        vocCar[c][b].bandpass(f, 3.0, sampleRate)
                        val m = abs(vocMod[c][b].p(x))
                        vocEnv[c][b] = max(m, vocEnv[c][b] * 0.985f)
                        acc += vocCar[c][b].p(carrier) * vocEnv[c][b] * (4f + 4f * p.vocoderBright)
                    }
                    x = x * (1f - vocMix) + acc * vocMix
                }

                // إيكو مع دك
                if (echoOn) {
                    val d = echoBuf[c][(echoW + maxDelay - echoSamples) % maxDelay]
                    var fb = echoFb
                    if (echoDuck > 0f) fb *= (1f - echoDuck * min(1f, abs(x) * 6f))
                    echoBuf[c][echoW] = x + d * fb
                    x += d * echoMix
                }

                // ريفيرب
                if (revOn) {
                    val ts = if (watch && c == 0) System.nanoTime() else 0L
                    val pre = preBuf[c]
                    val dpos = preW - (preSamples + preModDepth * sin(preModPhase).toFloat())
                    val fd = kotlin.math.floor(dpos.toDouble())
                    var i0 = fd.toInt() % pre.size
                    if (i0 < 0) i0 += pre.size
                    val i1 = (i0 + 1) % pre.size
                    val frac = (dpos - fd).toFloat()
                    val pd = pre[i0] * (1f - frac) + pre[i1] * frac
                    pre[preW] = x
                    val inp = pd * 0.015f
                    var acc = 0f
                    for (k in 0 until 8) acc += combs[c][k].p(inp, revFb, revDamp)
                    for (k in 0 until 4) acc = aps[c][k].p(acc)
                    var wet = acc
                    // هاي باس على مسار الصدى: بيشيل الطنّة والترددات الواطية اللي بتخلي الصوت بعيد.
                    revHpLp[c] += revHpA * (wet - revHpLp[c])
                    wet -= revHpLp[c]
                    // لو باس عشان الذيل ما يبقاش حاد ولا معدني.
                    revLpZ[c] += revLpA * (wet - revLpZ[c])
                    wet = revLpZ[c]
                    // دي-إسر: بيقلل حروف السين والشين في الذيل بس.
                    if (deEssAmt > 0f) {
                        deEssLp[c] += deEssA * (wet - deEssLp[c])
                        val sib = abs(wet - deEssLp[c])
                        deEssEnv[c] = if (sib > deEssEnv[c]) sib else deEssEnv[c] * 0.9994f
                        wet *= 1f / (1f + deEssAmt * deEssEnv[c] * 8f)
                    }
                    val w = if (c == 0) 1f - revWidth * 0.3f else 1f + revWidth * 0.3f
                    // Dry ثابت دايمًا، والـWet بس هو اللي بيتغير مع شريط القوة.
                    x += wet * revMix * 1.35f * w
                    if (ts != 0L) tRev += System.nanoTime() - ts
                }

                // فيبريتو
                if (vibOn) {
                    val vb = vibBuf[c]
                    vb[vibW] = x
                    val depth = (0.001f + vibDepth * 0.004f) * sampleRate
                    val dpos = vibW - depth * (0.5f + 0.5f * sin(vibPhase).toFloat())
                    val i0 = ((dpos.toInt() % vb.size) + vb.size) % vb.size
                    val i1 = (i0 + 1) % vb.size
                    val frac = dpos - kotlin.math.floor(dpos.toDouble()).toFloat()
                    x = vb[i0] * (1f - frac) + vb[i1] * frac
                }

                // دستورشن
                if (distOn) {
                    val driven = tanh(x * distDrive)
                    x = x * (1f - distMix) + driven * distMix
                }

                x *= outGain
                // ليمتر ناعم
                if (x > 0.95f || x < -0.95f) {
                    limiter = max(0.02f, limiter * 0.999f)
                    x = tanh(x * limiter)
                } else limiter = min(1f, limiter + 0.001f)
                data[n * channels + c] = min(1f, max(-1f, x))
                monoForDuck += data[n * channels + c]
            }
            // تقدم المؤشرات المشتركة
            if (echoOn) echoW = (echoW + 1) % maxDelay
            if (revOn) {
                preW = (preW + 1) % preBuf[0].size
                preModPhase += 2.0 * PI * 0.6 / sampleRate
                if (preModPhase > 2.0 * PI) preModPhase -= 2.0 * PI
            }
            if (vibOn) {
                vibW = (vibW + 1) % vibBuf[0].size
                vibPhase += 2.0 * PI * vibRate / sampleRate
                if (vibPhase > 2.0 * PI) vibPhase -= 2.0 * PI
            }
        }
        if (t0 != 0L) {
            val totalNs = System.nanoTime() - t0
            val elapsedMs = totalNs / 1_000_000.0
            val blockMs = frames * 1000.0 / sampleRate
            stageMs[0] = tHpf / 1e6f; stageMs[1] = tDen / 1e6f; stageMs[2] = tEq / 1e6f
            stageMs[3] = tComp / 1e6f; stageMs[4] = tTune / 1e6f; stageMs[5] = tRev / 1e6f
            stageMs[6] = (totalNs / 1e6f - (tHpf + tDen + tEq + tComp + tTune + tRev) / 1e6f)
            stageMs[7] = blockMs.toFloat()
            // watchdog: لو المعالجة عدّت نص مدة البلوك ٣ مرات ورا بعض، بنخفف مؤثر تقيل بدل التقطيع.
            if (elapsedMs > blockMs * watchdogRatio) {
                overruns++
                if (overruns >= 3) {
                    overruns = 0
                    val next = degradeLevel + 1
                    if (next <= 3) {
                        degradeLevel = next
                        seen = -1
                        val msg = when (next) {
                            1 -> "خففت الريفيرب عشان الصوت ما يقطعش."
                            2 -> "خففت الريفيرب والمعادل عشان الصوت ما يقطعش."
                            else -> "خففت الريفيرب والمعادل والكومبريسور عشان الصوت ما يقطعش."
                        }
                        try { onDegrade?.invoke(next, msg) } catch (_: Throwable) { }
                    }
                }
            } else if (overruns > 0) overruns = 0
        }
    }

    private fun dbToGain(db: Float): Float = 10f.pow(db.coerceIn(-60f, 24f) / 20f)
}
