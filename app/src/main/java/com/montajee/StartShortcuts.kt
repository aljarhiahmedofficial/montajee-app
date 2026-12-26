package com.montajee

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * طرق بدء تسجيل الشاشة من برّه التطبيق:
 * ١) أزرار الصوت (AccessibilityService) — ٣ ضغطات ورا بعض.
 * ٢) زرار في الإعدادات السريعة (TileService).
 * ٣) فقاعة عايمة فوق التطبيقات (اختياري).
 * كلهم بينادوا [ScreenRecordStarter.startOrAsk] اللي بيبدأ التسجيل لو الإذن محفوظ،
 * أو بيفتح التطبيق عشان ياخد إذن تسجيل الشاشة.
 */
object ScreenRecordStarter {

    /** إذن MediaProjection اللي المستخدم وافق عليه في الجلسة دي. */
    @Volatile var consentCode: Int = 0
    @Volatile var consentData: Intent? = null

    fun hasConsent(): Boolean = consentData != null

    fun startNow(ctx: Context): Boolean {
        val data = consentData ?: return false
        val i = Intent(ctx, ScreenRecordService::class.java).apply {
            action = ScreenRecordService.ACTION_START
            putExtra("code", consentCode)
            putExtra("data", data)
            val o = ScreenRecPrefs.load(ctx)
            putExtra("w", o.width); putExtra("h", o.height)
            putExtra("orig", o.original); putExtra("fps", o.fps)
            putExtra("mbps", o.bitrateMbps); putExtra("audio", o.audio)
        }
        return try {
            ContextCompat.startForegroundService(ctx, i)
            true
        } catch (_: Throwable) { false }
    }

    fun stopNow(ctx: Context) {
        try {
            ctx.startService(Intent(ctx, ScreenRecordService::class.java).setAction(ScreenRecordService.ACTION_STOP))
        } catch (_: Throwable) { }
    }

    /** يبدأ التسجيل لو ممكن، وإلا يفتح التطبيق عشان ياخد الإذن. */
    fun startOrAsk(ctx: Context) {
        if (ScreenRecordService.active) { stopNow(ctx); return }
        if (startNow(ctx)) return
        try {
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("autostart_screen_record", true)
            )
        } catch (_: Throwable) { }
    }
}

/** اختصار أزرار الصوت: ٣ ضغطات متتالية على رفع/خفض الصوت في خلال ١٫٥ ثانية. */
class VolumeShortcutService : AccessibilityService() {

    companion object {
        const val PREFS = "montajee"
        const val K_BUTTON = "sr_key_button"   // up أو down
        const val K_COUNT = "sr_key_count"
        const val K_ENABLED = "sr_key_enabled"
    }

    private var presses = 0
    private var lastPressAt = 0L
    private val main = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            }
        } catch (_: Throwable) { }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }
    override fun onInterrupt() { }

    override fun onKeyEvent(event: android.view.KeyEvent): Boolean {
        val p = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean(K_ENABLED, true)) return false
        val wanted = p.getString(K_BUTTON, "up") ?: "up"
        val code = if (wanted == "down") android.view.KeyEvent.KEYCODE_VOLUME_DOWN else android.view.KeyEvent.KEYCODE_VOLUME_UP
        if (event.keyCode != code) return false
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return false
        val need = p.getInt(K_COUNT, 3).coerceIn(2, 5)
        val now = System.currentTimeMillis()
        if (now - lastPressAt > 1500) presses = 0
        lastPressAt = now
        presses++
        if (presses >= need) {
            presses = 0
            main.post { ScreenRecordStarter.startOrAsk(this) }
            return true
        }
        return false
    }
}

/** زرار في الإعدادات السريعة يبدأ/يوقف التسجيل. */
class ScreenRecordTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (ScreenRecordService.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "تسجيل الشاشة"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        ScreenRecordStarter.startOrAsk(this)
        qsTile?.apply {
            state = if (ScreenRecordService.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}

/** فقاعة عايمة صغيرة: دوسة تبدأ/توقف، وتتحرك بالسحب، وتتشال من الشاشة. */
object ScreenBubble {
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null

    fun canShow(ctx: Context): Boolean = try { Settings.canDrawOverlays(ctx) } catch (_: Throwable) { false }

    fun show(ctx: Context) {
        if (view != null || !canShow(ctx)) return
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        val tv = TextView(ctx).apply {
            text = "⏺"
            textSize = 20f
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(android.graphics.Color.parseColor("#CC1F6FEB"))
            setPadding(24, 12, 24, 12)
            contentDescription = "فقاعة تسجيل الشاشة: دوسة واحدة تبدأ أو توقف التسجيل، واسحب لنقلها"
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 240 }
        var downX = 0; var downY = 0; var startX = 0; var startY = 0
        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX.toInt(); downY = e.rawY.toInt()
                    startX = lp.x; startY = lp.y
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (e.rawX.toInt() - downX)
                    lp.y = startY + (e.rawY.toInt() - downY)
                    try { wm.updateViewLayout(v, lp) } catch (_: Throwable) { }
                    true
                }
                else -> false
            }
        }
        tv.setOnClickListener { ScreenRecordStarter.startOrAsk(ctx) }
        try {
            wm.addView(tv, lp)
            view = tv
            params = lp
        } catch (_: Throwable) { }
    }

    fun hide(ctx: Context) {
        val v = view ?: return
        try { ctx.getSystemService(WindowManager::class.java)?.removeView(v) } catch (_: Throwable) { }
        view = null; params = null
    }

    fun isShown(): Boolean = view != null
}
