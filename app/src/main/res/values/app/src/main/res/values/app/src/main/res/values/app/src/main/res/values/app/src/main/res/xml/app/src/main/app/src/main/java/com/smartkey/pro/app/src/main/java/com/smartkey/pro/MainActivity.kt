package com.smartkey.pro

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var permOverlayBtn: Button
    private lateinit var permAccBtn: Button
    private lateinit var rulesContainer: LinearLayout

    private var installedApps: List<Pair<String, String>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("smartkey_prefs", Context.MODE_PRIVATE)
        loadInstalledApps()

        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (24 * d).toInt(), pad, (32 * d).toInt())
        }

        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = 16 * d
                setColor(Color.parseColor("#141B29"))
                setStroke((1 * d).toInt(), Color.parseColor("#2A3548"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * d).toInt() }
        }

        fun heading(txt: String, colorHex: String = "#F5C451") = TextView(this).apply {
            text = txt
            textSize = 16f
            setTextColor(Color.parseColor(colorHex))
            setPadding(0, 0, 0, (8 * d).toInt())
        }

        main.addView(TextView(this).apply {
            text = "⚡ زراري السحري (SmartKey Pro)"
            textSize = 21f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (16 * d).toInt())
        })

        val permCard = card()
        permCard.addView(heading("1. فعّل الإذنين دول مرة واحدة بس:"))

        permOverlayBtn = Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        permCard.addView(permOverlayBtn)

        permAccBtn = Button(this).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() }
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        permCard.addView(permAccBtn)
        main.addView(permCard)

        val featCard = card()
        featCard.addView(heading("2. أدوات حماية الأزرار والموبايل:"))

        fun addSwitch(label: String, key: String, def: Boolean) {
            val sw = Switch(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                isChecked = prefs.getBoolean(key, def)
                setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                    notifyServiceRefresh()
                }
            }
            featCard.addView(sw)
        }

        addSwitch("⚡ إظهار النقطة السحرية على الشاشة", "pill_enabled", true)
        addSwitch("🌙 حارس الصوت الليلي (11 م - 7 ص)", "night_guard", false)

        val nightLbl = TextView(this).apply {
            val v = prefs.getInt("night_max", 25)
            text = "أقصى صوت بالليل: $v%"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12.5f
        }
        val nightSeek = SeekBar(this).apply {
            max = 60
            progress = prefs.getInt("night_max", 25)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    nightLbl.text = "أقصى صوت بالليل: $p%"
                    if (fromUser) prefs.edit().putInt("night_max", p).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        featCard.addView(nightLbl)
        featCard.addView(nightSeek)

        addSwitch("🔋 تنبيه امتلاء البطارية (حماية الشاحن)", "bat_alert", false)
        val batLbl = TextView(this).apply {
            val v = prefs.getInt("bat_target", 90)
            text = "التنبيه عند شحن: $v%"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12.5f
        }
        val batSeek = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("bat_target", 90)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val clamped = p.coerceAtLeast(50)
                    batLbl.text = "التنبيه عند شحن: $clamped%"
                    if (fromUser) prefs.edit().putInt("bat_target", clamped).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        featCard.addView(batLbl)
        featCard.addView(batSeek)

        addSwitch("🚨 إنذار لو حد فصل الشاحن فجأة", "unplug_alarm", false)
        main.addView(featCard)

        val appCard = card()
        appCard.addView(heading("3. ذاكرة الصوت لكل تطبيق:"))

        val spinner = Spinner(this)
        val labels = installedApps.map { it.first }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        appCard.addView(spinner)

        var chosenVol = 40
        val appVolLbl = TextView(this).apply {
            text = "الصوت المخصص للتطبيق: 40%"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        val appVolSeek = SeekBar(this).apply {
            max = 100
            progress = 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    chosenVol = p
                    appVolLbl.text = "الصوت المخصص للتطبيق: $p%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        appCard.addView(appVolLbl)
        appCard.addView(appVolSeek)

        val saveRuleBtn = Button(this).apply {
            text = "➕ حفظ الصوت للتطبيق ده"
            isAllCaps = false
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                cornerRadius = 10 * d
                setColor(Color.parseColor("#F5C451"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() }
            setOnClickListener {
                val idx = spinner.selectedItemPosition
                if (idx in installedApps.indices) {
                    val (name, pkg) = installedApps[idx]
                    prefs.edit().putInt("app_vol_$pkg", chosenVol).putString("app_name_$pkg", name).apply()
                    renderSavedRules()
                    Toast.makeText(this@MainActivity, "✅ تم حفظ صوت $chosenVol% لـ $name", Toast.LENGTH_SHORT).show()
                }
            }
        }
        appCard.addView(saveRuleBtn)

        rulesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appCard.addView(rulesContainer)
        main.addView(appCard)

        root.addView(main)
        setContentView(root)
        renderSavedRules()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionButtons()
        notifyServiceRefresh()
    }

    private fun updatePermissionButtons() {
        val d = resources.displayMetrics.density
        val overlayOk = Settings.canDrawOverlays(this)
        permOverlayBtn.text = if (overlayOk) "✅ إذن الظهور فوق التطبيقات مفعّل" else "🔓 اضغط لتفعيل الظهور فوق التطبيقات"
        permOverlayBtn.background = GradientDrawable().apply {
            cornerRadius = 10 * d
            setColor(Color.parseColor(if (overlayOk) "#065F46" else "#B91C1C"))
        }

        val accEnabled = isAccessibilityEnabled()
        permAccBtn.text = if (accEnabled) "✅ خدمة التحكم الذكي مفعّلة" else "🔓 اضغط لتفعيل خدمة (زراري السحري)"
        permAccBtn.background = GradientDrawable().apply {
            cornerRadius = 10 * d
            setColor(Color.parseColor(if (accEnabled) "#065F46" else "#1D4ED8"))
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        return enabled?.contains(packageName) == true
    }

    private fun notifyServiceRefresh() {
        sendBroadcast(Intent("com.smartkey.pro.REFRESH").setPackage(packageName))
    }

    private fun loadInstalledApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        installedApps = list.map {
            val pkg = it.activityInfo.packageName
            val label = it.loadLabel(pm).toString()
            label to pkg
        }.distinctBy { it.second }.filter { it.second != packageName }.sortedBy { it.first }
    }

    private fun renderSavedRules() {
        rulesContainer.removeAllViews()
        val d = resources.displayMetrics.density
        prefs.all.keys.filter { it.startsWith("app_vol_") }.forEach { key ->
            val pkg = key.removePrefix("app_vol_")
            val vol = prefs.getInt(key, 50)
            val name = prefs.getString("app_name_$pkg", pkg) ?: pkg

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (8 * d).toInt(), 0, 0)
            }
            val tv = TextView(this).apply {
                text = "📱 $name ⬅️ $vol%"
                setTextColor(Color.WHITE)
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val del = Button(this).apply {
                text = "حذف"
                setTextColor(Color.parseColor("#FCA5A5"))
                background = GradientDrawable().apply {
                    cornerRadius = 8 * d
                    setColor(Color.parseColor("#3F1D2B"))
                }
                setOnClickListener {
                    prefs.edit().remove(key).remove("app_name_$pkg").apply()
                    renderSavedRules()
                }
            }
            row.addView(tv)
            row.addView(del)
            rulesContainer.addView(row)
        }
    }
}
