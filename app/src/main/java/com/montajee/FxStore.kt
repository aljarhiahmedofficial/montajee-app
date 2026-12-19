package com.montajee

import android.content.Context
import org.json.JSONObject

/**
 * حفظ واسترجاع كل إعدادات المسجل (كل شريط ومفتاح ومؤثر) تلقائيًا، عشان المستخدم يلاقي
 * إعداداته زي ما سابها بعد ما يقفل التطبيق أو الجهاز يعمل ريستارت.
 *
 * كل قيمة بتتحقق (range check) قبل التطبيق، فأي تحديث بيغيّر مدى شريط مش هيكسر حاجة.
 */
object FxStore {
    private const val PREFS = "montajee"
    private const val KEY = "studio_fx_json"

    private var app: Context? = null
    private var pending: StudioFx? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val flushTask = Runnable { pending?.let { p -> app?.let { c -> write(c, p) } } }

    /** حفظ مؤجّل بسيط: السحب على الشريط بيعمل تغييرات كتير في الثانية، مش لازم نكتبهم كلهم. */
    fun save(ctx: Context, f: StudioFx) {
        // حفظ فوري: أي تأجيل معناه إن المستخدم لو دخل المعاينة ورجع ممكن يلاقي القيم القديمة.
        app = ctx.applicationContext
        pending = null
        main.removeCallbacks(flushTask)
        write(ctx.applicationContext, f)
    }

    /** حفظ فوري (عند onPause أو الإغلاق). */
    fun saveNow(ctx: Context, f: StudioFx) {
        app = ctx.applicationContext
        pending = null
        main.removeCallbacks(flushTask)
        write(ctx.applicationContext, f)
    }

    private fun write(ctx: Context, f: StudioFx) {
        try {
            val o = JSONObject()
            o.put("inputGainDb", f.inputGainDb.toDouble()); o.put("monitorOn", f.monitorOn); o.put("monitorLevel", f.monitorLevel.toDouble())
            o.put("denoiseOn", f.denoiseOn); o.put("denoiseStrength", f.denoiseStrength.toDouble()); o.put("denoiseLive", f.denoiseLive)
            o.put("denoiseProtect", f.denoiseProtect.toDouble()); o.put("denoiseGate", f.denoiseGate.toDouble())
            o.put("hpfOn", f.hpfOn); o.put("hpfHz", f.hpfHz.toDouble())
            val eq = ArrayList<Double>()
            for (i in f.eq.indices) eq.add(f.eq[i].toDouble())
            o.put("eq", org.json.JSONArray(eq))
            o.put("compOn", f.compOn); o.put("compThreshold", f.compThreshold.toDouble())
            o.put("compRatio", f.compRatio.toDouble()); o.put("compAttackMs", f.compAttackMs.toDouble())
            o.put("compReleaseMs", f.compReleaseMs.toDouble()); o.put("compMakeupDb", f.compMakeupDb.toDouble())
            o.put("compMix", f.compMix.toDouble())
            o.put("tuneOn", f.tuneOn); o.put("tuneKey", f.tuneKey); o.put("tuneScale", f.tuneScale)
            o.put("tuneStrength", f.tuneStrength.toDouble()); o.put("tuneSpeed", f.tuneSpeed.toDouble())
            o.put("harmOn", f.harmOn); o.put("harmVoices", f.harmVoices)
            o.put("harmDetuneCents", f.harmDetuneCents.toDouble()); o.put("harmMix", f.harmMix.toDouble())
            o.put("harmWidth", f.harmWidth.toDouble())
            o.put("shiftOn", f.shiftOn); o.put("shiftSemitones", f.shiftSemitones.toDouble()); o.put("formant", f.formant.toDouble())
            o.put("vocoderOn", f.vocoderOn); o.put("vocoderNote", f.vocoderNote.toDouble())
            o.put("vocoderBright", f.vocoderBright.toDouble()); o.put("vocoderMix", f.vocoderMix.toDouble())
            o.put("echoOn", f.echoOn); o.put("echoMs", f.echoMs.toDouble()); o.put("echoFeedback", f.echoFeedback.toDouble())
            o.put("echoMix", f.echoMix.toDouble()); o.put("echoDuck", f.echoDuck.toDouble())
            o.put("reverbOn", f.reverbOn); o.put("revRoom", f.revRoom.toDouble()); o.put("revDamp", f.revDamp.toDouble())
            o.put("revPreDelayMs", f.revPreDelayMs.toDouble()); o.put("revWidth", f.revWidth.toDouble())
            o.put("revMix", f.revMix.toDouble()); o.put("revHpHz", f.revHpHz.toDouble())
            o.put("revLpHz", f.revLpHz.toDouble()); o.put("revDeEss", f.revDeEss.toDouble())
            o.put("readerOn", f.readerOn); o.put("readerStrength", f.readerStrength.toDouble()); o.put("readerHall", f.readerHall)
            o.put("vibratoOn", f.vibratoOn); o.put("vibRateHz", f.vibRateHz.toDouble()); o.put("vibDepth", f.vibDepth.toDouble())
            o.put("distOn", f.distOn); o.put("distDrive", f.distDrive.toDouble()); o.put("distMix", f.distMix.toDouble())
            o.put("outputGainDb", f.outputGainDb.toDouble())
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, o.toString()).apply()
        } catch (_: Throwable) { }
    }

    private fun f(o: JSONObject, k: String, def: Float, lo: Float, hi: Float): Float =
        o.optDouble(k, def.toDouble()).toFloat().coerceIn(lo, hi)

    private fun i(o: JSONObject, k: String, def: Int, lo: Int, hi: Int): Int =
        o.optInt(k, def).coerceIn(lo, hi)

    fun load(ctx: Context, f: StudioFx): Boolean = try {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return false
        val o = JSONObject(raw)
        f.inputGainDb = f(o, "inputGainDb", 0f, -24f, 24f)
        f.monitorOn = o.optBoolean("monitorOn", true)
        f.monitorLevel = f(o, "monitorLevel", 0.85f, 0f, 1f)
        f.denoiseOn = o.optBoolean("denoiseOn", false)
        f.denoiseStrength = f(o, "denoiseStrength", 0.5f, 0f, 1f)
        f.denoiseLive = o.optBoolean("denoiseLive", false)
        f.denoiseProtect = f(o, "denoiseProtect", 0.6f, 0f, 1f)
        f.denoiseGate = f(o, "denoiseGate", 0.5f, 0f, 1f)
        f.hpfOn = o.optBoolean("hpfOn", false)
        f.hpfHz = f(o, "hpfHz", 90f, 40f, 400f)
        val eq = o.optJSONArray("eq")
        if (eq != null) for (k in 0 until minOf(eq.length(), f.eq.size)) {
            f.eq[k] = eq.optDouble(k, 0.0).toFloat().coerceIn(-15f, 15f)
        }
        f.compOn = o.optBoolean("compOn", false)
        f.compThreshold = f(o, "compThreshold", -20f, -60f, 0f)
        f.compRatio = f(o, "compRatio", 3f, 1f, 20f)
        f.compAttackMs = f(o, "compAttackMs", 10f, 1f, 200f)
        f.compReleaseMs = f(o, "compReleaseMs", 140f, 10f, 2000f)
        f.compMakeupDb = f(o, "compMakeupDb", 0f, 0f, 24f)
        f.compMix = f(o, "compMix", 1f, 0f, 1f)
        f.tuneOn = o.optBoolean("tuneOn", false)
        f.tuneKey = i(o, "tuneKey", 0, 0, 11)
        f.tuneScale = i(o, "tuneScale", 1, 0, 7)
        f.tuneStrength = f(o, "tuneStrength", 0.85f, 0f, 1f)
        f.tuneSpeed = f(o, "tuneSpeed", 0.55f, 0f, 1f)
        f.harmOn = o.optBoolean("harmOn", false)
        f.harmVoices = i(o, "harmVoices", 2, 1, 3)
        f.harmDetuneCents = f(o, "harmDetuneCents", 14f, 0f, 50f)
        f.harmMix = f(o, "harmMix", 0.35f, 0f, 1f)
        f.harmWidth = f(o, "harmWidth", 0.6f, 0f, 1f)
        f.shiftOn = o.optBoolean("shiftOn", false)
        f.shiftSemitones = f(o, "shiftSemitones", 0f, -12f, 12f)
        f.formant = f(o, "formant", 0f, -100f, 100f)
        f.vocoderOn = o.optBoolean("vocoderOn", false)
        f.vocoderNote = f(o, "vocoderNote", 0f, -24f, 24f)
        f.vocoderBright = f(o, "vocoderBright", 0.5f, 0f, 1f)
        f.vocoderMix = f(o, "vocoderMix", 0.8f, 0f, 1f)
        f.echoOn = o.optBoolean("echoOn", false)
        f.echoMs = f(o, "echoMs", 320f, 40f, 1000f)
        f.echoFeedback = f(o, "echoFeedback", 0.35f, 0f, 0.85f)
        f.echoMix = f(o, "echoMix", 0.3f, 0f, 1f)
        f.echoDuck = f(o, "echoDuck", 0f, 0f, 1f)
        f.reverbOn = o.optBoolean("reverbOn", false)
        f.revRoom = f(o, "revRoom", 0.55f, 0f, 1f)
        f.revDamp = f(o, "revDamp", 0.45f, 0f, 1f)
        f.revPreDelayMs = f(o, "revPreDelayMs", 20f, 0f, 120f)
        f.revWidth = f(o, "revWidth", 0.7f, 0f, 1f)
        f.revMix = f(o, "revMix", 0.25f, 0f, 1f)
        f.revHpHz = f(o, "revHpHz", 120f, 40f, 600f)
        f.revLpHz = f(o, "revLpHz", 12000f, 2000f, 16000f)
        f.revDeEss = f(o, "revDeEss", 0f, 0f, 1f)
        f.readerOn = o.optBoolean("readerOn", false)
        f.readerStrength = f(o, "readerStrength", 50f, 0f, 100f)
        f.readerHall = i(o, "readerHall", 0, 0, 1)
        f.vibratoOn = o.optBoolean("vibratoOn", false)
        f.vibRateHz = f(o, "vibRateHz", 5f, 0.2f, 10f)
        f.vibDepth = f(o, "vibDepth", 0.3f, 0f, 1f)
        f.distOn = o.optBoolean("distOn", false)
        f.distDrive = f(o, "distDrive", 0.3f, 0f, 1f)
        f.distMix = f(o, "distMix", 0.4f, 0f, 1f)
        f.outputGainDb = f(o, "outputGainDb", 0f, -24f, 24f)
        f.touch()
        true
    } catch (_: Throwable) { false }

    /** إرجاع كل إعدادات المسجل والإعدادات المحفوظة للوضع الافتراضي. */
    fun resetAll(ctx: Context) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY)
                .remove("rec_rate").remove("rec_channels").remove("rec_format").remove("rec_bits").remove("rec_bitrate")
                .remove("cam_mode").remove("cam_which").remove("cam_video_w").remove("cam_video_h")
                .remove("cam_fps").remove("cam_photo_w").remove("cam_photo_h").remove("cam_flash")
                .apply()
        } catch (_: Throwable) { }
    }
}
