package com.smartkey.pro

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class SmartButtonService : AccessibilityService() {

    private lateinit var prefs: SharedPreferences
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private var pillView: TextView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var panelView: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var isKeepAwake = false
    private var isTorchOn = false
    private var lastPkg = ""
    private var alertedThisCharge = false

    private val dimRunnable = Runnable {
        pillView?.animate()?.alpha(0.32f)?.setDuration(400)?.start()
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncPillVisibility()
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    val pct = (level * 100f / scale).roundToInt()

                    if (plugged == 0) {
                        alertedThisCharge = false
                    } else if (prefs.getBoolean("bat_alert", false) && !alertedThisCharge) {
                        val target = prefs.getInt("bat_target", 90)
                        if (pct >= target) {
                            alertedThisCharge = true
                            playAlertTone(false)
                            Toast.makeText(this@SmartButtonService, "🔋 الشحن وصل $pct% — افصل الشاحن!", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                Intent.ACTION_POWER_DISCONNECTED -> {
                    if (prefs.getBoolean("unplug_alarm", false)) {
                        playAlertTone(true)
                        Toast.makeText(this@SmartButtonService, "🚨 تم فصل الشاحن!", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = getSharedPreferences("smartkey_prefs", Context.MODE_PRIVATE)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        am = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val bFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val rFilter = IntentFilter("com.smartkey.pro.REFRESH")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(batteryReceiver, bFilter, Context.RECEIVER_EXPORTED)
            registerReceiver(refreshReceiver, rFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(batteryReceiver, bFilter)
            @Suppress("DEPRECATION")
            registerReceiver(refreshReceiver, rFilter)
        }

        syncPillVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || pkg.contains("inputmethod")) return

        if (pkg != lastPkg) {
            lastPkg = pkg
            val savedPct = prefs.getInt("app_vol_$pkg", -1)
            if (savedPct in 0..100) {
                setMusicVolumePct(applyNightClamp(savedPct))
            } else if (isNightGuardActive()) {
                val curPct = getMusicVolumePct()
                val maxNight = prefs.getInt("night_max", 25)
                if (curPct > maxNight) setMusicVolumePct(maxNight)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(batteryReceiver) } catch (_: Exception) {}
        try { unregisterReceiver(refreshReceiver) } catch (_: Exception) {}
        removeOverlayViews()
    }

    private fun isNightGuardActive(): Boolean {
        if (!prefs.getBoolean("night_guard", false)) return false
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= 23 || hour < 7
    }

    private fun applyNightClamp(pct: Int): Int {
        return if (isNightGuardActive()) minOf(pct, prefs.getInt("night_max", 25)) else pct
    }

    private fun getMusicVolumePct(): Int {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100f) / max).roundToInt()
    }

    private fun setMusicVolumePct(pct: Int) {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((pct.coerceIn(0, 100) / 100f) * max).roundToInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }

    private fun syncPillVisibility() {
        val enabled = prefs.getBoolean("pill_enabled", true)
        if (enabled && Settings.canDrawOverlays(this)) {
            if (pillView == null) createPillView()
        } else {
            removeOverlayViews()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createPillView() {
        val density = resources.displayMetrics.density
        val wPx = (44 * density).toInt()
        val hPx = (64 * density).toInt()

        val pill = TextView(this).apply {
            text = "⚡"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            alpha = 0.35f
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#CC111827"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#F5C451"))
            }
        }

        val params = WindowManager.LayoutParams(
            wPx, hPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("pill_x", 0)
            y = prefs.getInt("pill_y", 450)
        }

        var downX = 0f
        var downY = 0f
        var startParamX = 0
        var startParamY = 0
        var lastVolY = 0f
        var isMoving = false
        var isVolSwiping = false
        var lastTapTime = 0L

        val longPressTask = Runnable {
            isMoving = true
            vibrateShort(35)
            pill.text = "✥"
        }

        val singleTapTask = Runnable {
            toggleQuickPanel()
        }

        pill.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(dimRunnable)
                    pill.animate().alpha(1f).setDuration(120).start()
                    downX = ev.rawX
                    downY = ev.rawY
                    lastVolY = ev.rawY
                    startParamX = params.x
                    startParamY = params.y
                    isMoving = false
                    isVolSwiping = false
                    handler.postDelayed(longPressTask, 450)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (isMoving) {
                        params.x = (startParamX + dx).toInt()
                        params.y = (startParamY + dy).toInt()
                        wm.updateViewLayout(pill, params)
                    } else if (hypot(dx, dy) > 18 * density) {
                        handler.removeCallbacks(longPressTask)
                        if (abs(dy) > abs(dx)) {
                            isVolSwiping = true
                            val stepPx = 28 * density
                            val diff = lastVolY - ev.rawY
                            if (abs(diff) >= stepPx) {
                                val dir = if (diff > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
                                lastVolY = ev.rawY
                                pill.text = "${getMusicVolumePct()}%"
                                pill.textSize = 11f
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressTask)
                    if (isMoving) {
                        prefs.edit().putInt("pill_x", params.x).putInt("pill_y", params.y).apply()
                    } else if (!isVolSwiping && hypot(ev.rawX - downX, ev.rawY - downY) <= 18 * density) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 280) {
                            handler.removeCallbacks(singleTapTask)
                            lockPhoneNow()
                            lastTapTime = 0L
                        } else {
                            lastTapTime = now
                            handler.postDelayed(singleTapTask, 290)
                        }
                    }
                    pill.text = if (isKeepAwake) "☀️" else "⚡"
                    pill.textSize = 18f
                    handler.postDelayed(dimRunnable, 2200)
                    true
                }

                else -> false
            }
        }

        pillView = pill
        pillParams = params
        wm.addView(pill, params)
    }

    private fun toggleQuickPanel() {
        if (panelView != null) {
            closeQuickPanel()
            return
        }
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * density
                setColor(Color.parseColor("#F0111827"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#F5C451"))
            }
        }

        fun makeTitle(txt: String) = TextView(this).apply {
            text = txt
            setTextColor(Color.parseColor("#FDE68A"))
            textSize = 13f
            setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
        }

        fun makeSlider(stream: Int): SeekBar {
            val max = am.getStreamMaxVolume(stream)
            return SeekBar(this).apply {
                this.max = max
                progress = am.getStreamVolume(stream)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) am.setStreamVolume(stream, p, 0)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
        }

        box.addView(makeTitle("🔊 صوت الفيديو والميديا"))
        box.addView(makeSlider(AudioManager.STREAM_MUSIC))
        box.addView(makeTitle("🔔 صوت الرنين"))
        box.addView(makeSlider(AudioManager.STREAM_RING))

        fun makeActionBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 13f
                isAllCaps = false
                background = GradientDrawable().apply {
                    cornerRadius = 12 * density
                    setColor(Color.parseColor(bgHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * density).toInt() }
                setOnClickListener { onClick() }
            }
        }

        box.addView(makeActionBtn("🔒 قفل الشاشة (بديل الباور)", "#1E3A8A") {
            closeQuickPanel()
            handler.postDelayed({ lockPhoneNow() }, 120)
        })

        box.addView(makeActionBtn("📸 لقطة شاشة (سكرين شوت)", "#065F46") {
            closeQuickPanel()
            handler.postDelayed({ takeScreenshotNow() }, 220)
        })

        box.addView(makeActionBtn(if (isTorchOn) "🔦 إطفاء الكشاف" else "🔦 تشغيل الكشاف", "#92400E") {
            toggleTorch()
            closeQuickPanel()
        })

        box.addView(makeActionBtn(if (isKeepAwake) "☀️ إلغاء تثبيت الإضاءة" else "☀️ تثبيت إضاءة الشاشة", "#4C1D95") {
            toggleKeepAwake()
            closeQuickPanel()
        })

        box.addView(makeActionBtn("✖️ إغلاق", "#374151") {
            closeQuickPanel()
        })

        val p = WindowManager.LayoutParams(
            (255 * density).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }

        panelView = box
        panelParams = p
        wm.addView(box, p)
    }

    private fun closeQuickPanel() {
        panelView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        panelView = null
        panelParams = null
    }

    private fun removeOverlayViews() {
        closeQuickPanel()
        pillView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        pillView = null
        pillParams = null
    }

    private fun lockPhoneNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            Toast.makeText(this, "قفل الشاشة يدعم أندرويد 9 فأحدث", Toast.LENGTH_SHORT).show()
        }
    }

    private fun takeScreenshotNow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        }
    }

    private fun toggleTorch() {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            isTorchOn = !isTorchOn
            cm.setTorchMode(camId, isTorchOn)
        } catch (_: Exception) {}
    }

    private fun toggleKeepAwake() {
        isKeepAwake = !isKeepAwake
        val pv = pillView ?: return
        val pp = pillParams ?: return
        if (isKeepAwake) {
            pp.flags = pp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            pv.text = "☀️"
            Toast.makeText(this, "☀️ الشاشة هتفضل منورة لحد ما تقفلها", Toast.LENGTH_SHORT).show()
        } else {
            pp.flags = pp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
            pv.text = "⚡"
            Toast.makeText(this, "رجع القفل التلقائي للشاشة", Toast.LENGTH_SHORT).show()
        }
        wm.updateViewLayout(pv, pp)
    }

    private fun vibrateShort(ms: Long) {
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun playAlertTone(isAlarm: Boolean) {
        vibrateShort(350)
        try {
            val uri = RingtoneManager.getDefaultUri(
                if (isAlarm) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_NOTIFICATION
            )
            val r = RingtoneManager.getRingtone(applicationContext, uri)
            r?.play()
        } catch (_: Exception) {}
    }
}
