package com.nova.fpsbooster

import android.app.*
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

class FloatingPanelService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var fpsValue: TextView? = null
    private var ramValue: TextView? = null
    private var cpuValue: TextView? = null
    private var gpuValue: TextView? = null
    private var batteryValue: TextView? = null
    private var boostStatusValue: TextView? = null
    private var clockValue: TextView? = null
    private var fpsOverlay: TextView? = null
    private var fpsOverlayParams: WindowManager.LayoutParams? = null
    private var targetPackage: String? = null
    private var previousCpu: LongArray? = null
    private var cpuSampleAttempted = false
    private var telemetryIntervalLabel: TextView? = null
    private val fpsReadInProgress = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val memory = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val usedRamMb = ((memory.totalMem - memory.availMem).coerceAtLeast(0L) / 1048576L)
            val totalRamMb = (memory.totalMem / 1048576L)
            ramValue?.text = String.format(java.util.Locale.getDefault(), "%.1f / %.1f GB", usedRamMb / 1024.0, totalRamMb / 1024.0)
            batteryValue?.text = if (level >= 0) level.toString() + "%" else "N/A"
            clockValue?.text = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
            fpsOverlay?.text = "FPS  " + (fpsValue?.text?.toString() ?: "—")
            val cpu = readCpuUsage()
            cpuValue?.text = cpu?.let { "$it%" } ?: if (cpuSampleAttempted) "TIDAK TERSEDIA" else "MENGUKUR…"
            gpuValue?.text = readGpuUsage()?.let { "$it%" } ?: "N/A"
            cpuSampleAttempted = true
            requestFpsSample()
            val refreshMs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                .getInt("hud_refresh_interval_ms", 2000).coerceIn(1000, 5000)
            telemetryIntervalLabel?.text = "AUTO • " + (refreshMs / 1000.0) + "s"
            handler.postDelayed(this, refreshMs.toLong())
        }
    }

    override fun onCreate() {
        super.onCreate()
        val channelId = "nova_floating_panel"
        if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(channelId, "NOVA Floating Panel", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, channelId).setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("NOVA Floating Panel").setContentText("Panel game sedang aktif").setOngoing(true).build()
        else @Suppress("DEPRECATION") Notification.Builder(this).setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("NOVA Floating Panel").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(7301, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(7301, notification)
        if (!android.provider.Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildPanel()
        val panelPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
        if (panelPrefs.getBoolean("fps_overlay_enabled", false)) {
            setFpsOverlayEnabled(true)
        }
        val crosshairPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
        if (crosshairPrefs.getBoolean("crosshair_enabled", false)) {
            updateCrosshairOverlay(
                true,
                crosshairPrefs.getString("crosshair_style", "Dot") ?: "Dot",
                crosshairPrefs.getInt("crosshair_x", 50),
                crosshairPrefs.getInt("crosshair_y", 50)
            )
        }
        handler.post(refresh)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val incomingPackage = intent?.getStringExtra(EXTRA_TARGET_PACKAGE)
        if (incomingPackage != null && incomingPackage != targetPackage) {
            targetPackage = incomingPackage
            fpsValue?.text = "MENGUKUR…"
            fpsOverlay?.text = "FPS  MENGUKUR…"
            updateBoostStatus("BELUM BOOST")
        }
        if (targetPackage != null) {
            requestFpsSample()
        }
        intent?.getStringExtra(EXTRA_BOOST_STATUS)?.let { updateBoostStatus(it) }
        return START_STICKY
    }

    private fun updateBoostStatus(value: String) {
        // The check mark is reserved only for a successfully completed boost action.
        boostStatusValue?.text = when (value) {
            "SUDAH BOOST" -> "BOOST  ✓"
            "BELUM BOOST" -> "BOOST"
            "BOOST GAGAL" -> "BOOST  ✕"
            else -> value
        }
        boostStatusValue?.setTextColor(
            when (value) {
                "SUDAH BOOST" -> Color.rgb(90, 235, 125)
                "BOOSTING…" -> Color.rgb(255, 193, 7)
                "BOOST GAGAL" -> Color.rgb(255, 90, 90)
                else -> Color.LTGRAY
            }
        )
    }

    private fun buildPanel() {
        val bubble = ImageView(this).apply {
            contentDescription = "NOVA FPS BOOSTER Floating Panel"
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
                setStroke(dp(2), Color.rgb(0, 190, 255))
            }
            clipToOutline = true
            elevation = dp(6).toFloat()
        }

        val panelPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
        var opacity = panelPrefs.getInt("panel_opacity", 80).coerceIn(0, 100)
        var lastVisibleOpacity = panelPrefs.getInt("panel_last_visible_opacity", 80).coerceIn(1, 100)
        var panelLocked = panelPrefs.getBoolean("panel_position_locked", false)
        lateinit var card: LinearLayout
        fun applyOpacity(value: Int) {
            opacity = value.coerceIn(0, 100)
            if (opacity > 0) lastVisibleOpacity = opacity
            panelPrefs.edit().putInt("panel_opacity", opacity)
                .putInt("panel_last_visible_opacity", lastVisibleOpacity).apply()
            val alpha = opacity / 100f
            card.alpha = alpha
            // Keep the NOVA logo bubble visible so users can restore the panel at 0%.
            bubble.alpha = if (opacity == 0) 1f else alpha
            bubble.visibility = View.VISIBLE
            if (opacity == 0) card.visibility = View.GONE
        }

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(7, 15, 29), Color.rgb(3, 8, 17))).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(0, 190, 220))
            }
            elevation = dp(10).toFloat()

            val header = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(TextView(this@FloatingPanelService).apply {
                text = "NOVA  //  GAME HUD"
                textSize = 13f
                setTextColor(Color.rgb(30, 190, 255))
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, dp(34), 1f))
            header.addView(TextView(this@FloatingPanelService).apply {
                text = "⏻"
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                contentDescription = "Matikan Floating Panel"
                setOnClickListener { stopSelf() }
            }, LinearLayout.LayoutParams(dp(38), dp(34)))
            addView(header)

            val divider = View(this@FloatingPanelService).apply {
                setBackgroundColor(Color.rgb(0, 95, 165))
            }
            addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply {
                topMargin = dp(4); bottomMargin = dp(8)
            })

            // Compact command menu: these open NOVA-owned controls, not game-internal hooks.
            fun menuButton(caption: String, action: () -> Unit) = Button(this@FloatingPanelService).apply {
                text = caption
                isAllCaps = false
                textSize = 10f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(10, 31, 52))
                    cornerRadius = dp(7).toFloat()
                    setStroke(dp(1), Color.rgb(0, 120, 175))
                }
                setOnClickListener { action() }
            }
            fun overlayDialog(dialog: android.app.AlertDialog) {
                dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
                dialog.show()
            }
            fun showSimple(title: String, message: String) {
                overlayDialog(android.app.AlertDialog.Builder(this@FloatingPanelService)
                    .setTitle(title).setMessage(message).setPositiveButton("OK", null).create())
            }
            fun showGeneralSettingsDialog() {
                val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                val form = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(5, 17, 29))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(0, 130, 185))
                    }
                }
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "PANEL PREFERENCES"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.12f
                    setTextColor(Color.rgb(0, 195, 230))
                })
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "Atur perilaku tombol dan informasi FPS pada Floating Panel."
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                    setPadding(0, dp(4), 0, dp(8))
                })
                fun preferenceRow(title: String, description: String, key: String, defaultValue: Boolean, onChanged: (Boolean) -> Unit) {
                    val row = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(8), dp(8))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(10, 30, 46))
                            cornerRadius = dp(9).toFloat()
                            setStroke(dp(1), Color.rgb(24, 75, 100))
                        }
                    }
                    val labels = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    labels.addView(TextView(this@FloatingPanelService).apply {
                        text = title
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                    })
                    labels.addView(TextView(this@FloatingPanelService).apply {
                        text = description
                        textSize = 9f
                        setTextColor(Color.LTGRAY)
                    })
                    row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                    val toggle = android.widget.Switch(this@FloatingPanelService).apply {
                        isChecked = prefs.getBoolean(key, defaultValue)
                        setOnCheckedChangeListener { _, checked ->
                            prefs.edit().putBoolean(key, checked).apply()
                            onChanged(checked)
                        }
                        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                        trackTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 135, 190))
                    }
                    row.addView(toggle)
                    form.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                }
                preferenceRow(
                    "FPS SCREEN OVERLAY",
                    "Tampilkan angka FPS di atas game.",
                    "fps_overlay_enabled",
                    false
                ) { enabled -> setFpsOverlayEnabled(enabled) }
                preferenceRow(
                    "LOCK PANEL POSITION",
                    "Cegah bubble dan jendela berpindah saat disentuh.",
                    "panel_position_locked",
                    false
                ) { locked -> panelLocked = locked }
                fun fpsPositionControl(label: String, key: String, fallback: Int) {
                    val row = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                    }
                    val valueLabel = TextView(this@FloatingPanelService).apply {
                        textSize = 10f
                        setTextColor(Color.WHITE)
                    }
                    val seek = SeekBar(this@FloatingPanelService).apply {
                        max = 100
                        progress = prefs.getInt(key, fallback).coerceIn(0, 100)
                        progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                        valueLabel.text = "$label  •  $progress%"
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                                valueLabel.text = "$label  •  $value%"
                                if (fromUser) {
                                    prefs.edit().putInt(key, value).apply()
                                    fpsOverlayParams?.let { overlayParams ->
                                        val metrics = resources.displayMetrics
                                        if (key == "fps_overlay_x") overlayParams.x = (metrics.widthPixels * value / 100f).toInt()
                                        else overlayParams.y = (metrics.heightPixels * value / 100f).toInt()
                                        fpsOverlay?.let { view -> try { wm.updateViewLayout(view, overlayParams) } catch (_: Exception) {} }
                                    }
                                }
                            }
                            override fun onStartTrackingTouch(bar: SeekBar?) {}
                            override fun onStopTrackingTouch(bar: SeekBar?) {}
                        })
                    }
                    row.addView(valueLabel)
                    row.addView(seek)
                    form.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                }
                fpsPositionControl("FPS POSITION X", "fps_overlay_x", 3)
                fpsPositionControl("FPS POSITION Y", "fps_overlay_y", 4)
                val fpsSizeTitle = TextView(this@FloatingPanelService).apply {
                    text = "FPS TEXT SIZE"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(6), dp(8), 0)
                }
                form.addView(fpsSizeTitle)
                val fpsSizeValue = TextView(this@FloatingPanelService).apply {
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }
                val fpsSizeSeek = SeekBar(this@FloatingPanelService).apply {
                    max = 24
                    progress = (prefs.getInt("fps_overlay_text_size", 13) - 10).coerceIn(0, 24)
                    progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    fpsSizeValue.text = "${progress + 10} sp"
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                            val size = value + 10
                            fpsSizeValue.text = "$size sp"
                            if (fromUser) {
                                prefs.edit().putInt("fps_overlay_text_size", size).apply()
                                fpsOverlay?.textSize = size.toFloat()
                            }
                        }
                        override fun onStartTrackingTouch(bar: SeekBar?) {}
                        override fun onStopTrackingTouch(bar: SeekBar?) {}
                    })
                }
                form.addView(fpsSizeValue)
                form.addView(fpsSizeSeek, LinearLayout.LayoutParams(-1, dp(34)))
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "FPS TEXT COLOR"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(6), dp(8), dp(3))
                })
                val colorRow = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val fpsColors = linkedMapOf("WHITE" to Color.WHITE, "CYAN" to Color.rgb(0, 220, 255), "GREEN" to Color.rgb(100, 255, 130))
                fpsColors.forEach { (name, color) ->
                    colorRow.addView(Button(this@FloatingPanelService).apply {
                        text = name
                        isAllCaps = false
                        textSize = 9f
                        setTextColor(color)
                        setOnClickListener {
                            prefs.edit().putString("fps_overlay_color", name).apply()
                            fpsOverlay?.setTextColor(color)
                        }
                    }, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                        leftMargin = dp(3); rightMargin = dp(3)
                    })
                }
                form.addView(colorRow)
                preferenceRow(
                    "AUTO OPEN GAME",
                    "Buka game terpilih saat tombol BOOST diaktifkan.",
                    "boost_auto_launch",
                    true
                ) { }
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "Catatan: hasil Boost dan data monitor bergantung pada dukungan Android/perangkat."
                    textSize = 9f
                    setTextColor(Color.LTGRAY)
                    setPadding(dp(2), dp(9), dp(2), 0)
                })
                overlayDialog(android.app.AlertDialog.Builder(this@FloatingPanelService)
                    .setTitle("GENERAL SETTINGS")
                    .setView(form)
                    .setNegativeButton("CLOSE", null)
                    .setPositiveButton("DONE", null)
                    .create())
            }
            fun showResolutionDialog() {
                val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                val form = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(5, 17, 29))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(0, 135, 190))
                    }
                }
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "DISPLAY PROFILE"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.12f
                    setTextColor(Color.rgb(0, 195, 230))
                })
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "Sesuaikan ukuran layar dan density perangkat."
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                    setPadding(0, dp(4), 0, dp(5))
                })
                fun field(label: String, hint: String, key: String): android.widget.EditText {
                    val fieldCard = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(11), dp(7), dp(11), dp(5))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(10, 30, 46))
                            cornerRadius = dp(9).toFloat()
                            setStroke(dp(1), Color.rgb(24, 75, 100))
                        }
                    }
                    fieldCard.addView(TextView(this@FloatingPanelService).apply {
                        text = label
                        textSize = 9f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.rgb(0, 190, 225))
                    })
                    val input = android.widget.EditText(this@FloatingPanelService).apply {
                        this.hint = hint
                        inputType = android.text.InputType.TYPE_CLASS_NUMBER
                        setSingleLine(true)
                        setText(prefs.getString(key, ""))
                        setTextColor(Color.WHITE)
                        setHintTextColor(Color.GRAY)
                        textSize = 14f
                        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 225))
                    }
                    fieldCard.addView(input)
                    form.addView(fieldCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                    return input
                }
                val widthInput = field("X  /  WIDTH", "Lebar layar (px)", "profile_width")
                val heightInput = field("Y  /  HEIGHT", "Tinggi layar (px)", "profile_height")
                val dpiInput = field("DISPLAY DENSITY", "DPI", "profile_dpi")
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "X/Y: 320–10000 px     •     DPI: 72–1000"
                    textSize = 9f
                    setTextColor(Color.LTGRAY)
                    setPadding(dp(2), dp(9), dp(2), 0)
                })
                overlayDialog(android.app.AlertDialog.Builder(this@FloatingPanelService)
                    .setTitle("RESOLUTION SCALE")
                    .setView(form)
                    .setNeutralButton("RESET SYSTEM") { _, _ -> resetSystemResolution() }
                    .setNegativeButton("CLOSE", null)
                    .setPositiveButton("APPLY") { _, _ ->
                        val width = widthInput.text.toString().toIntOrNull()
                        val height = heightInput.text.toString().toIntOrNull()
                        val dpi = dpiInput.text.toString().toIntOrNull()
                        if (width == null || height == null || dpi == null ||
                            width !in 320..10000 || height !in 320..10000 || dpi !in 72..1000) {
                            showSimple("INPUT TIDAK VALID", "Masukkan X/Y 320–10000 px dan DPI 72–1000.")
                        } else {
                            prefs.edit().putString("profile_width", width.toString())
                                .putString("profile_height", height.toString())
                                .putString("profile_dpi", dpi.toString()).apply()
                            applySystemResolution(width, height, dpi)
                        }
                    }.create())
            }
            fun showSensitivityDialog() {
                val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                val form = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(8))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(5, 17, 29))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(0, 125, 175))
                    }
                }
                fun sectionLabel(value: String) = TextView(this@FloatingPanelService).apply {
                    text = value
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    letterSpacing = 0.12f
                    setTextColor(Color.rgb(0, 195, 225))
                    setPadding(dp(2), dp(8), dp(2), dp(5))
                }
                form.addView(sectionLabel("AREA SENSITIVITY"))
                val areaRow = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val areaButtons = mutableMapOf<String, Button>()
                fun renderArea() {
                    val selected = prefs.getString("sensitivity_area", "ALL") ?: "ALL"
                    areaButtons.forEach { (area, button) ->
                        button.setTextColor(Color.WHITE)
                        button.background = GradientDrawable().apply {
                            setColor(if (area == selected) Color.rgb(0, 125, 180) else Color.rgb(12, 35, 52))
                            cornerRadius = dp(8).toFloat()
                            setStroke(dp(1), if (area == selected) Color.rgb(0, 220, 240) else Color.rgb(35, 82, 105))
                        }
                    }
                }
                listOf("LEFT", "ALL", "RIGHT", "CUSTOM").forEach { area ->
                    val button = Button(this@FloatingPanelService).apply {
                        text = area
                        textSize = 9f
                        isAllCaps = false
                        setPadding(dp(1), 0, dp(1), 0)
                        setOnClickListener {
                            prefs.edit().putString("sensitivity_area", area).apply()
                            renderArea()
                        }
                    }
                    areaButtons[area] = button
                    areaRow.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        leftMargin = dp(2); rightMargin = dp(2)
                    })
                }
                form.addView(areaRow)
                fun sensitivityAxis(axis: String, key: String) {
                    val card = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(9), dp(12), dp(8))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(10, 30, 46))
                            cornerRadius = dp(10).toFloat()
                            setStroke(dp(1), Color.rgb(24, 75, 100))
                        }
                    }
                    val header = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val label = TextView(this@FloatingPanelService).apply {
                        text = axis
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                    }
                    val value = TextView(this@FloatingPanelService).apply {
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.rgb(0, 210, 235))
                    }
                    header.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                    header.addView(value)
                    card.addView(header)
                    val seek = SeekBar(this@FloatingPanelService).apply {
                        max = 200
                        progress = prefs.getInt(key, 100).coerceIn(0, 200)
                        progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 195, 225))
                        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: SeekBar?, amount: Int, fromUser: Boolean) {
                                value.text = amount.toString()
                                if (fromUser) prefs.edit().putInt(key, amount).apply()
                            }
                            override fun onStartTrackingTouch(s: SeekBar?) {}
                            override fun onStopTrackingTouch(s: SeekBar?) {}
                        })
                    }
                    value.text = seek.progress.toString()
                    card.addView(seek)
                    val range = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    range.addView(TextView(this@FloatingPanelService).apply {
                        text = "0"
                        textSize = 9f
                        setTextColor(Color.LTGRAY)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    range.addView(TextView(this@FloatingPanelService).apply {
                        text = "200"
                        textSize = 9f
                        setTextColor(Color.LTGRAY)
                    })
                    card.addView(range)
                    form.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                        topMargin = dp(8)
                    })
                }
                renderArea()
                form.addView(sectionLabel("SENSITIVITY CONTROL"))
                sensitivityAxis("SENSITIVITY X", "sensitivity_x")
                sensitivityAxis("SENSITIVITY Y", "sensitivity_y")
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "Nilai ini menyimpan profil sensitivitas NOVA. Efek langsung di dalam game bergantung pada dukungan game dan tidak mengubah pengaturan internalnya."
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                    setPadding(dp(2), dp(10), dp(2), dp(2))
                })
                val dialog = android.app.AlertDialog.Builder(this@FloatingPanelService)
                    .setTitle("SENSITIVITY SETTINGS")
                    .setView(form)
                    .setPositiveButton("SAVE", null)
                    .setNegativeButton("CLOSE", null)
                    .create()
                overlayDialog(dialog)
            }
            fun showCrosshairDialog() {
                val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                val form = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(5, 17, 29))
                        cornerRadius = dp(14).toFloat()
                        setStroke(dp(1), Color.rgb(0, 125, 175))
                    }
                }
                fun heading(textValue: String) = TextView(this@FloatingPanelService).apply {
                    text = textValue
                    textSize = 10f
                    letterSpacing = 0.12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(0, 195, 225))
                    setPadding(dp(2), dp(8), dp(2), dp(5))
                }
                val enabled = android.widget.CheckBox(this@FloatingPanelService).apply {
                    text = "AKTIFKAN CROSSHAIR"
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 195, 225))
                    isChecked = prefs.getBoolean("crosshair_enabled", false)
                }
                form.addView(heading("CROSSHAIR CONTROL"))
                form.addView(enabled)
                form.addView(heading("PILIH BENTUK"))
                val styles = arrayOf("Dot", "Plus", "X", "Circle")
                var selectedStyle = prefs.getString("crosshair_style", "Dot") ?: "Dot"
                val styleRow = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                }
                val styleButtons = mutableMapOf<String, Button>()
                fun renderStyles() {
                    styleButtons.forEach { (style, button) ->
                        val active = style == selectedStyle
                        button.setTextColor(Color.WHITE)
                        button.background = GradientDrawable().apply {
                            setColor(if (active) Color.rgb(0, 125, 180) else Color.rgb(12, 35, 52))
                            cornerRadius = dp(8).toFloat()
                            setStroke(dp(1), if (active) Color.rgb(0, 220, 240) else Color.rgb(35, 82, 105))
                        }
                    }
                }
                styles.forEach { style ->
                    val button = Button(this@FloatingPanelService).apply {
                        text = style.uppercase(java.util.Locale.ROOT)
                        textSize = 9f
                        isAllCaps = false
                        setPadding(dp(1), 0, dp(1), 0)
                        setOnClickListener { selectedStyle = style; renderStyles() }
                    }
                    styleButtons[style] = button
                    styleRow.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        leftMargin = dp(2); rightMargin = dp(2)
                    })
                }
                form.addView(styleRow)
                renderStyles()
                fun positionControl(axis: String, key: String): SeekBar {
                    val card = LinearLayout(this@FloatingPanelService).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(9), dp(12), dp(8))
                        background = GradientDrawable().apply {
                            setColor(Color.rgb(10, 30, 46))
                            cornerRadius = dp(10).toFloat()
                            setStroke(dp(1), Color.rgb(24, 75, 100))
                        }
                    }
                    val title = TextView(this@FloatingPanelService).apply {
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                    }
                    val seek = SeekBar(this@FloatingPanelService).apply {
                        max = 100
                        progress = prefs.getInt(key, 50).coerceIn(0, 100)
                        progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 195, 225))
                        thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                                title.text = "$axis   $value%"
                            }
                            override fun onStartTrackingTouch(s: SeekBar?) {}
                            override fun onStopTrackingTouch(s: SeekBar?) {}
                        })
                    }
                    title.text = "$axis   ${seek.progress}%"
                    card.addView(title)
                    card.addView(seek)
                    card.addView(TextView(this@FloatingPanelService).apply {
                        text = "0%                                                            100%"
                        textSize = 9f
                        setTextColor(Color.LTGRAY)
                    })
                    form.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    return seek
                }
                form.addView(heading("POSISI CROSSHAIR"))
                val xSeek = positionControl("SENSITIVITY X / POSISI X", "crosshair_x")
                val ySeek = positionControl("SENSITIVITY Y / POSISI Y", "crosshair_y")
                form.addView(TextView(this@FloatingPanelService).apply {
                    text = "Pengaturan ini mengatur posisi overlay crosshair NOVA, bukan sensitivitas atau bidikan internal game."
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                    setPadding(dp(2), dp(10), dp(2), dp(2))
                })
                overlayDialog(android.app.AlertDialog.Builder(this@FloatingPanelService)
                    .setTitle("CROSSHAIR ASSISTANT")
                    .setView(form)
                    .setNeutralButton("RESET") { _, _ ->
                        prefs.edit().putInt("crosshair_x", 50).putInt("crosshair_y", 50)
                            .putBoolean("crosshair_enabled", false).apply()
                        updateCrosshairOverlay(false, selectedStyle, 50, 50)
                    }
                    .setNegativeButton("CLOSE", null)
                    .setPositiveButton("SAVE") { _, _ ->
                        val x = xSeek.progress
                        val y = ySeek.progress
                        prefs.edit().putString("crosshair_style", selectedStyle)
                            .putInt("crosshair_x", x).putInt("crosshair_y", y)
                            .putBoolean("crosshair_enabled", enabled.isChecked).apply()
                        updateCrosshairOverlay(enabled.isChecked, selectedStyle, x, y)
                    }.create())
            }
            val landscapePanel = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val contentRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            val detailsColumn = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
            }
            val detailsHost: LinearLayout = if (landscapePanel) detailsColumn else this
            val commandGrid = GridLayout(this@FloatingPanelService).apply {
                columnCount = 1
                rowCount = 8
                useDefaultMargins = false
            }
            val commands = listOf(
                "GENERAL SETTINGS" to { showGeneralSettingsDialog() },
                "LOCK ORIENTATION" to { showSimple("LOCK ORIENTATION", "Penguncian orientasi sistem tidak tersedia dari panel ini pada perangkat ini.") },
                "SHOW TOUCH" to { showSimple("SHOW TOUCH", "Indikator sentuhan Android dikelola melalui Opsi Developer.") },
                "CROSSHAIR ASSISTANT" to { showCrosshairDialog() },
                "SENSITIVITY SETTINGS" to { showSensitivityDialog() },
                "RESOLUTION SCALE" to { showResolutionDialog() },
                "RETURN TO APP" to {
                    try {
                        val launch = packageManager.getLaunchIntentForPackage(packageName)
                        launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        if (launch != null) startActivity(launch)
                    } catch (_: Exception) {}
                },
                "TURN OFF PANEL" to { stopSelf() }
            )
            commands.forEach { (caption, action) ->
                commandGrid.addView(menuButton(caption, action), GridLayout.LayoutParams().apply {
                    width = -1; height = dp(31)
                    setMargins(0, dp(2), 0, dp(2))
                })
            }
            val commandScroll = ScrollView(this@FloatingPanelService).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                addView(commandGrid, android.widget.FrameLayout.LayoutParams(-1, -2))
            }
            if (landscapePanel) {
                contentRow.addView(commandScroll, LinearLayout.LayoutParams(dp(150), dp(440)))
                contentRow.addView(ScrollView(this@FloatingPanelService).apply {
                    isFillViewport = false
                    isVerticalScrollBarEnabled = false
                    addView(detailsColumn, android.widget.FrameLayout.LayoutParams(-1, -2))
                }, LinearLayout.LayoutParams(dp(300), dp(440)).apply { leftMargin = dp(7) })
                addView(contentRow)
            } else {
                addView(commandScroll, LinearLayout.LayoutParams(-1, dp(150)))
            }

            val boostPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            var boostEnabled = boostPrefs.getBoolean("boost_enabled", false)
            val boostButton = Button(this@FloatingPanelService).apply {
                text = if (boostEnabled) "BOOST: ON" else "BOOST: OFF"
                isAllCaps = false
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.rgb(0, 105, 235), Color.rgb(0, 185, 235))).apply {
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    if (boostEnabled) {
                        boostEnabled = false
                        boostPrefs.edit().putBoolean("boost_enabled", false).apply()
                        text = "BOOST: OFF"
                        updateBoostStatus("BOOST OFF")
                    } else {
                        boostEnabled = true
                        boostPrefs.edit().putBoolean("boost_enabled", true).apply()
                        text = "BOOST: ON"
                        if (boostPrefs.getBoolean("boost_auto_launch", true)) launchSelectedGame()
                    }
                }
            }
            detailsHost.addView(boostButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(5) })

            // NOVA-specific telemetry deck: one prominent FPS readout plus compact system metrics.
            val telemetryCard = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(7, 25, 43), Color.rgb(5, 13, 25))).apply {
                    cornerRadius = dp(13).toFloat()
                    setStroke(dp(1), Color.rgb(0, 150, 205))
                }
            }
            val telemetryHeader = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            telemetryHeader.addView(TextView(this@FloatingPanelService).apply {
                text = "NOVA  /  LIVE TELEMETRY"
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(0, 205, 235))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            telemetryIntervalLabel = TextView(this@FloatingPanelService).apply {
                text = "AUTO • 2s"
                textSize = 8f
                setTextColor(Color.rgb(130, 165, 185))
            }
            telemetryHeader.addView(telemetryIntervalLabel)
            telemetryCard.addView(telemetryHeader)
            val fpsHero = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(8, 38, 58))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.rgb(0, 105, 155))
                }
            }
            fpsHero.addView(LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@FloatingPanelService).apply {
                    text = "GAME FRAME RATE"
                    textSize = 8f
                    letterSpacing = 0.08f
                    setTextColor(Color.rgb(155, 190, 210))
                })
                fpsValue = TextView(this@FloatingPanelService).apply {
                    text = "MENGUKUR…"
                    textSize = 25f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(70, 220, 255))
                }
                addView(fpsValue)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            fpsHero.addView(TextView(this@FloatingPanelService).apply {
                text = "FPS"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(0, 92, 135))
                    cornerRadius = dp(7).toFloat()
                }
            })
            fpsHero.visibility = if (panelPrefs.getBoolean("hud_show_fps", true)) View.VISIBLE else View.GONE
            telemetryCard.addView(fpsHero, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
            })
            val systemMetrics = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val metricBlocks = mutableMapOf<String, LinearLayout>()
            fun metricBlock(title: String, initial: String): TextView {
                val block = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(9), dp(7), dp(7), dp(7))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(10, 29, 46))
                        cornerRadius = dp(9).toFloat()
                        setStroke(dp(1), Color.rgb(25, 75, 105))
                    }
                    addView(TextView(this@FloatingPanelService).apply {
                        text = title
                        textSize = 8f
                        letterSpacing = 0.06f
                        setTextColor(Color.LTGRAY)
                    })
                }
                val value = TextView(this@FloatingPanelService).apply {
                    text = initial
                    textSize = 17f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                }
                block.addView(value)
                systemMetrics.addView(block, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    topMargin = dp(6)
                    if (title == "CPU") rightMargin = dp(4) else leftMargin = dp(4)
                })
                metricBlocks[title.substringBefore(' ')] = block
                return value
            }
            cpuValue = metricBlock("CPU LOAD", "MEMBACA…")
            ramValue = metricBlock("RAM USED", "MEMBACA…")
            gpuValue = metricBlock("GPU LOAD", "MEMBACA…")
            metricBlocks["CPU"]?.visibility = if (panelPrefs.getBoolean("hud_show_cpu", true)) View.VISIBLE else View.GONE
            metricBlocks["RAM"]?.visibility = if (panelPrefs.getBoolean("hud_show_ram", true)) View.VISIBLE else View.GONE
            metricBlocks["GPU"]?.visibility = if (panelPrefs.getBoolean("hud_show_gpu", true)) View.VISIBLE else View.GONE
            telemetryCard.addView(systemMetrics)

            // Monitoring Info owns these controls; each metric can be resized independently.
            fun addMonitoringSizeControl(label: String, key: String, fallback: Int, applySize: (Float) -> Unit) {
                val sizeLabel = TextView(this@FloatingPanelService).apply {
                    textSize = 8f
                    setTextColor(Color.rgb(150, 180, 200))
                    setPadding(dp(3), dp(4), dp(3), 0)
                }
                val sizeSeek = SeekBar(this@FloatingPanelService).apply {
                    max = 22
                    progress = panelPrefs.getInt(key, fallback).coerceIn(10, 32) - 10
                    progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    sizeLabel.text = "$label  •  ${progress + 10}sp"
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                            val size = value + 10
                            sizeLabel.text = "$label  •  ${size}sp"
                            if (fromUser) {
                                panelPrefs.edit().putInt(key, size).apply()
                                applySize(size.toFloat())
                            }
                        }
                        override fun onStartTrackingTouch(bar: SeekBar?) {}
                        override fun onStopTrackingTouch(bar: SeekBar?) {}
                    })
                }
                telemetryCard.addView(sizeLabel)
                telemetryCard.addView(sizeSeek, LinearLayout.LayoutParams(-1, dp(26)))
                applySize(panelPrefs.getInt(key, fallback).coerceIn(10, 32).toFloat())
            }
            addMonitoringSizeControl("FPS SIZE", "hud_fps_text_size", 25) { fpsValue?.textSize = it }
            addMonitoringSizeControl("CPU SIZE", "hud_cpu_text_size", 17) { cpuValue?.textSize = it }
            addMonitoringSizeControl("RAM SIZE", "hud_ram_text_size", 17) { ramValue?.textSize = it }

            // Independent visibility switches stay inside Monitoring Info.
            fun addMetricVisibilityControl(label: String, key: String, defaultValue: Boolean, target: View) {
                val row = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(3), dp(2), dp(3), dp(2))
                }
                row.addView(TextView(this@FloatingPanelService).apply {
                    text = label
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(175, 205, 220))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(android.widget.Switch(this@FloatingPanelService).apply {
                    isChecked = panelPrefs.getBoolean(key, defaultValue)
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    trackTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 135, 190))
                    setOnCheckedChangeListener { _, checked ->
                        panelPrefs.edit().putBoolean(key, checked).apply()
                        target.visibility = if (checked) View.VISIBLE else View.GONE
                    }
                })
                telemetryCard.addView(row)
            }
            addMetricVisibilityControl("SHOW FPS", "hud_show_fps", true, fpsHero)
            metricBlocks["CPU"]?.let { addMetricVisibilityControl("SHOW CPU", "hud_show_cpu", true, it) }
            metricBlocks["RAM"]?.let { addMetricVisibilityControl("SHOW RAM", "hud_show_ram", true, it) }

            fun monitoringColor(name: String): Int = when (name) {
                "CYAN" -> Color.rgb(70, 220, 255)
                "GREEN" -> Color.rgb(100, 255, 130)
                else -> Color.WHITE
            }
            fun addMetricColorControl(label: String, key: String, defaultColor: String, target: TextView) {
                val row = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(3), dp(1), dp(3), dp(1))
                }
                row.addView(TextView(this@FloatingPanelService).apply {
                    text = "$label COLOR"
                    textSize = 8f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(150, 185, 205))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val selected = panelPrefs.getString(key, defaultColor) ?: defaultColor
                listOf("WHITE", "CYAN", "GREEN").forEach { colorName ->
                    row.addView(Button(this@FloatingPanelService).apply {
                        text = colorName
                        isAllCaps = false
                        textSize = 7f
                        setPadding(dp(3), 0, dp(3), 0)
                        setTextColor(monitoringColor(colorName))
                        background = GradientDrawable().apply {
                            setColor(if (selected == colorName) Color.rgb(19, 55, 76) else Color.rgb(8, 24, 38))
                            cornerRadius = dp(5).toFloat()
                            setStroke(dp(1), if (selected == colorName) Color.rgb(0, 190, 225) else Color.rgb(35, 75, 95))
                        }
                        setOnClickListener {
                            panelPrefs.edit().putString(key, colorName).apply()
                            target.setTextColor(monitoringColor(colorName))
                            for (index in 0 until row.childCount) {
                                val child = row.getChildAt(index)
                                if (child is Button) {
                                    val active = child.text.toString() == colorName
                                    child.background = GradientDrawable().apply {
                                        setColor(if (active) Color.rgb(19, 55, 76) else Color.rgb(8, 24, 38))
                                        cornerRadius = dp(5).toFloat()
                                        setStroke(dp(1), if (active) Color.rgb(0, 190, 225) else Color.rgb(35, 75, 95))
                                    }
                                }
                            }
                        }
                    }, LinearLayout.LayoutParams(0, dp(29), 1f).apply { leftMargin = dp(2) })
                }
                target.setTextColor(monitoringColor(selected))
                telemetryCard.addView(row)
            }
            fpsValue?.let { addMetricColorControl("FPS", "hud_fps_color", "CYAN", it) }
            cpuValue?.let { addMetricColorControl("CPU", "hud_cpu_color", "WHITE", it) }
            ramValue?.let { addMetricColorControl("RAM", "hud_ram_color", "WHITE", it) }

            val refreshOptions = intArrayOf(1000, 2000, 3000, 5000)
            val refreshTitle = TextView(this@FloatingPanelService).apply {
                textSize = 9f
                setTextColor(Color.rgb(175, 205, 220))
                setPadding(dp(3), dp(5), dp(3), 0)
            }
            val refreshSeek = SeekBar(this@FloatingPanelService).apply {
                max = refreshOptions.lastIndex
                val saved = panelPrefs.getInt("hud_refresh_interval_ms", 2000)
                progress = refreshOptions.indices.minByOrNull { kotlin.math.abs(refreshOptions[it] - saved) } ?: 1
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                fun renderRefresh(value: Int) {
                    refreshTitle.text = "REFRESH RATE  •  ${refreshOptions[value] / 1000.0}s"
                }
                renderRefresh(progress)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        renderRefresh(value)
                        if (fromUser) {
                            val interval = refreshOptions[value]
                            panelPrefs.edit().putInt("hud_refresh_interval_ms", interval).apply()
                            telemetryIntervalLabel?.text = "AUTO • " + (interval / 1000.0) + "s"
                            // Apply the new interval now instead of waiting for the old timer to expire.
                            handler.removeCallbacks(refresh)
                            handler.post(refresh)
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            telemetryCard.addView(refreshTitle)
            telemetryCard.addView(refreshSeek, LinearLayout.LayoutParams(-1, dp(28)))

            detailsHost.addView(telemetryCard, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            })

            val clockRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(5))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "JAM"
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                clockValue = TextView(this@FloatingPanelService).apply {
                    text = "--:--"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(0, 190, 255))
                }
                addView(clockValue)
            }
            telemetryCard.addView(clockRow)
            val batteryRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(7), dp(5), dp(3))
            }
            batteryRow.addView(TextView(this@FloatingPanelService).apply {
                text = "BATTERY"
                textSize = 11f
                setTextColor(Color.LTGRAY)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            batteryValue = TextView(this@FloatingPanelService).apply {
                text = "—"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(90, 235, 105))
            }
            batteryRow.addView(batteryValue)
            telemetryCard.addView(batteryRow)
            val clockVisible = panelPrefs.getBoolean("hud_show_clock", true)
            val batteryVisible = panelPrefs.getBoolean("hud_show_battery", true)
            clockRow.visibility = if (clockVisible) View.VISIBLE else View.GONE
            batteryRow.visibility = if (batteryVisible) View.VISIBLE else View.GONE

            fun addSystemInfoVisibilityControl(label: String, key: String, target: View) {
                val row = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(3), dp(1), dp(3), dp(1))
                }
                row.addView(TextView(this@FloatingPanelService).apply {
                    text = label
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(175, 205, 220))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(android.widget.Switch(this@FloatingPanelService).apply {
                    isChecked = panelPrefs.getBoolean(key, true)
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    trackTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 135, 190))
                    setOnCheckedChangeListener { _, checked ->
                        panelPrefs.edit().putBoolean(key, checked).apply()
                        target.visibility = if (checked) View.VISIBLE else View.GONE
                    }
                })
                telemetryCard.addView(row)
            }
            addSystemInfoVisibilityControl("SHOW CLOCK", "hud_show_clock", clockRow)
            addSystemInfoVisibilityControl("SHOW BATTERY", "hud_show_battery", batteryRow)

            data class CleanerCandidate(val path: String, val kind: String, val sizeKb: Long)
            val cleanerCandidates = mutableListOf<CleanerCandidate>()
            val cleanerChecks = mutableListOf<android.widget.CheckBox>()
            val cleanerDetails = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(7, 16, 27))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), Color.rgb(0, 145, 190))
                }
                visibility = View.GONE
            }
            val cleanerResult = TextView(this@FloatingPanelService).apply {
                text = "Siap membersihkan • game tetap berjalan"
                textSize = 9f
                setTextColor(Color.rgb(165, 190, 205))
                setPadding(0, dp(2), 0, dp(4))
            }
            val cleanerItems = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
            }
            cleanerDetails.addView(TextView(this@FloatingPanelService).apply {
                text = "NOVA QUICK CLEAN"
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(0, 195, 230))
            })
            cleanerDetails.addView(cleanerResult)
            val cleanerItemsScroll = android.widget.ScrollView(this@FloatingPanelService).apply {
                isFillViewport = false
                addView(cleanerItems)
            }
            cleanerDetails.addView(cleanerItemsScroll, LinearLayout.LayoutParams(-1, dp(88)))
            fun cleanerActionButton(caption: String, action: () -> Unit) =
                Button(this@FloatingPanelService).apply {
                    text = caption
                    isAllCaps = false
                    textSize = 9f
                    setPadding(dp(5), 0, dp(5), 0)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(0, 92, 150))
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), Color.rgb(0, 190, 255))
                    }
                    setOnClickListener { action() }
                }
            fun cleanerShizukuReady(): Boolean = try {
                Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
            } catch (_: Exception) { false }
            fun cleanerShellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
            val deleteSelectedButton = cleanerActionButton("CLEAN") {
                val selected = cleanerChecks.mapIndexedNotNull { index, check ->
                    if (check.isChecked) cleanerCandidates.getOrNull(index) else null
                }
                if (selected.isEmpty()) {
                    cleanerResult.text = "Pilih minimal satu file atau folder kosong terlebih dahulu."
                } else if (!cleanerShizukuReady()) {
                    cleanerResult.text = "Shizuku tidak aktif. Tidak ada file yang dihapus."
                } else {
                    val description = selected.joinToString("\n") { it.path }.take(1200)
                    val dialog = android.app.AlertDialog.Builder(this@FloatingPanelService)
                        .setTitle("KONFIRMASI PEMBERSIHAN")
                        .setMessage("Item berikut akan dihapus permanen:\n\n$description\n\nPastikan tidak ada file penting yang dipilih.")
                        .setNegativeButton("BATAL", null)
                        .setPositiveButton("HAPUS TERPILIH", null)
                        .create()
                    dialog.setOnShowListener {
                        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            dialog.dismiss()
                            cleanerResult.text = "Menghapus item yang dipilih…"
                            Thread {
                                var deleted = 0
                                val failures = mutableListOf<String>()
                                selected.forEach { item ->
                                    val command = if (item.kind == "FOLDER SISA APLIKASI" && Regex("^/sdcard/Android/data/[A-Za-z0-9._]+$").matches(item.path)) {
                                        val packageName = item.path.substringAfterLast('/')
                                        "if ! pm path ${cleanerShellQuote(packageName)} >/dev/null 2>&1; then rm -r -- ${cleanerShellQuote(item.path)}; else exit 44; fi"
                                    } else if (item.kind == "FOLDER SISA APLIKASI") {
                                        failures.add(item.path)
                                        return@forEach
                                    } else if (item.kind == "FOLDER KOSONG" &&
                                        item.path.startsWith("/sdcard/") &&
                                        !item.path.contains("/Android/data/") &&
                                        !item.path.contains("/Android/obb/")) {
                                        "rmdir -- ${cleanerShellQuote(item.path)}"
                                    } else if ((item.kind == "FILE SEMENTARA" || item.kind == "APK LAMA") &&
                                        item.path.startsWith("/sdcard/") &&
                                        !item.path.contains("/Android/data/") &&
                                        !item.path.contains("/Android/obb/") &&
                                        Regex("(?i)\\.(tmp|temp|bak|old|log|apk)$").containsMatchIn(item.path) &&
                                        (item.kind != "APK LAMA" || item.path.startsWith("/sdcard/Download/"))) {
                                        "rm -- ${cleanerShellQuote(item.path)}"
                                    } else {
                                        failures.add(item.path)
                                        return@forEach
                                    }
                                    val result = runShizukuCommand("$command; echo NOVA_DELETE_EXIT:\$?")
                                    if (result?.contains("NOVA_DELETE_EXIT:0") == true) deleted++ else failures.add(item.path)
                                }
                                handler.post {
                                    cleanerResult.text = "Terhapus: $deleted dari ${selected.size} item." +
                                        if (failures.isEmpty()) " Scan ulang untuk memperbarui daftar." else "\nGagal: " + failures.take(5).joinToString(", ")
                                    cleanerItems.removeAllViews()
                                    cleanerChecks.clear()
                                    cleanerCandidates.clear()
                                }
                            }.start()
                        }
                    }
                    dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
                    dialog.show()
                }
            }
            deleteSelectedButton.visibility = View.GONE
            val cleanerActionStrip = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            cleanerActionStrip.addView(cleanerActionButton("SCAN") {
                if (!cleanerShizukuReady()) {
                    cleanerResult.text = "Shizuku belum aktif. Aktifkan melalui NOVA Settings."
                } else {
                    cleanerResult.text = "Memindai folder kosong, file sementara, APK lama, dan folder Android/data yang tidak cocok dengan aplikasi terpasang…"
                    cleanerItems.removeAllViews()
                    cleanerChecks.clear()
                    cleanerCandidates.clear()
                    deleteSelectedButton.visibility = View.GONE
                    Thread {
                        val emptyOutput = runShizukuCommand("for d in /sdcard/Download /sdcard/Documents /sdcard/DCIM /sdcard/Pictures /sdcard/Movies /sdcard/Music; do [ -d \$d ] && find \$d -type d -empty -print 2>/dev/null; done | head -60")
                        val tempOutput = runShizukuCommand("for d in /sdcard/Download /sdcard/Documents /sdcard/DCIM /sdcard/Pictures /sdcard/Movies /sdcard/Music; do [ -d \"\$d\" ] && for pattern in '*.tmp' '*.temp' '*.bak' '*.old' '*.log'; do find \"\$d\" -type f -iname \"\$pattern\" -exec du -k {} + 2>/dev/null; done; done | head -60")
                        val apkOutput = runShizukuCommand("find /sdcard/Download -type f -iname '*.apk' -exec du -k {} + 2>/dev/null | head -30")
                        val orphanOutput = runShizukuCommand("if ls /sdcard/Android/data >/dev/null 2>&1; then echo NOVA_ORPHAN_SCAN_ACCESS; for d in /sdcard/Android/data/*; do [ -d \"\$d\" ] || continue; p=$(basename \"\$d\"); if ! pm path \"\$p\" >/dev/null 2>&1; then du -sk \"\$d\" 2>/dev/null; fi; done; else echo NOVA_ORPHAN_SCAN_BLOCKED; fi | head -30")
                        val found = mutableListOf<CleanerCandidate>()
                        emptyOutput.orEmpty().lineSequence().map { it.trim() }
                            .filter { it.startsWith("/sdcard/") && !it.contains("/Android/data/") && !it.contains("/Android/obb/") }
                            .forEach { found.add(CleanerCandidate(it, "FOLDER KOSONG", 0L)) }
                        fun addDuResults(output: String?, kind: String) {
                            output.orEmpty().lineSequence().forEach { line ->
                                val match = Regex("^(\\d+)\\s+(.+)$").find(line.trim())
                                if (match != null) {
                                    val size = match.groupValues[1].toLongOrNull() ?: 0L
                                    val file = match.groupValues[2].trim()
                                    val allowedPath = if (kind == "FOLDER SISA APLIKASI") {
                                        Regex("^/sdcard/Android/data/[A-Za-z0-9._]+$").matches(file)
                                    } else {
                                        file.startsWith("/sdcard/") && !file.contains("/Android/data/") && !file.contains("/Android/obb/")
                                    }
                                    if (allowedPath && file.isNotBlank()) found.add(CleanerCandidate(file, kind, size))
                                }
                            }
                        }
                        addDuResults(tempOutput, "FILE SEMENTARA")
                        addDuResults(apkOutput, "APK LAMA")
                        addDuResults(orphanOutput, "FOLDER SISA APLIKASI")
                        val unique = found.distinctBy { it.path }.take(100)
                        handler.post {
                            cleanerCandidates.addAll(unique)
                            unique.forEach { item ->
                                val check = android.widget.CheckBox(this@FloatingPanelService).apply {
                                    text = item.kind + " • " + (if (item.sizeKb > 0L) "${item.sizeKb} KB" else "0 KB") +
                                        "\n" + item.path
                                    textSize = 8f
                                    maxLines = 2
                                    setTextColor(Color.WHITE)
                                    buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 195, 225))
                                    setPadding(0, dp(2), 0, dp(2))
                                }
                                cleanerChecks.add(check)
                                cleanerItems.addView(check)
                            }
                            val totalKb = unique.sumOf { it.sizeKb }
                            cleanerResult.text = "Ditemukan ${unique.size} item • perkiraan ${totalKb / 1024} MB. " + if (orphanOutput?.contains("NOVA_ORPHAN_SCAN_ACCESS") == true) "Folder sisa ditandai hanya jika Package Manager tidak menemukan paket terpasang." else "Android membatasi akses Android/data pada perangkat ini; folder sisa aplikasi tidak ikut dipindai."
                            deleteSelectedButton.visibility = if (unique.isEmpty()) View.GONE else View.VISIBLE
                        }
                    }.start()
                }
            })
            cleanerActionStrip.addView(deleteSelectedButton, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                leftMargin = dp(4)
            })
            cleanerDetails.addView(cleanerActionStrip)
            cleanerDetails.addView(cleanerActionButton("SYSTEM CACHE") {
                if (!cleanerShizukuReady()) {
                    cleanerResult.text = "Shizuku belum aktif. Cache sistem tidak dijalankan."
                } else {
                    cleanerResult.text = "Android sedang memangkas cache yang dinilai aman…"
                    Thread {
                        val output = runShizukuCommand("echo NOVA_BEFORE; df -k /data; pm trim-caches 2G; echo NOVA_TRIM_EXIT:\\$?; echo NOVA_AFTER; df -k /data")
                        val exitCode = output?.let { Regex("NOVA_TRIM_EXIT:(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
                        fun availableKb(marker: String): Long? {
                            val section = output?.substringAfter(marker, "") ?: return null
                            return section.lineSequence().map { it.trim().split(Regex("\\s+")) }
                                .firstNotNullOfOrNull { parts -> if (parts.lastOrNull() == "/data") parts.getOrNull(3)?.toLongOrNull() else null }
                        }
                        val before = availableKb("NOVA_BEFORE")
                        val after = availableKb("NOVA_AFTER")
                        val freed = if (before != null && after != null) ((after - before).coerceAtLeast(0L) * 1024L) else 0L
                        handler.post {
                            cleanerResult.text = if (exitCode == 0) {
                                "Pembersihan cache selesai. Ruang kosong bertambah " + (freed / 1048576L) + " MB. Data game dan file pribadi tidak disentuh."
                            } else "Pembersihan gagal. Pastikan Shizuku aktif dan izin NOVA diberikan."
                        }
                    }.start()
                }
            })
            val cleanerRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(5))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "NOVA CLEANER"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(0, 190, 255))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(cleanerActionButton("OPEN") {
                    cleanerDetails.visibility = if (cleanerDetails.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                })
            }
            detailsHost.addView(cleanerRow)
            detailsHost.addView(cleanerDetails, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(2); bottomMargin = dp(5)
            })

            val boostStatusRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(5))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "BOOST STATUS"
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                boostStatusValue = TextView(this@FloatingPanelService).apply {
                    text = "BELUM BOOST"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.LTGRAY)
                }
                addView(boostStatusValue)
            }
            detailsHost.addView(boostStatusRow)

            // DRAG FIRE is a saved user profile/level control; it does not inject input into games.
            val dragPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            var selectedDragMode = dragPrefs.getString("drag_fire_mode", "SMOOTH")?.let { if (it == "EASY") "HIGH" else it } ?: "SMOOTH"
            val dragFireTitle = TextView(this@FloatingPanelService).apply {
                text = "DRAG FIRE"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(0, 190, 255))
                setPadding(dp(4), dp(7), dp(4), dp(3))
            }
            detailsHost.addView(dragFireTitle)

            val dragModeRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val dragModeButtons = mutableMapOf<String, TextView>()
            fun renderDragModeSelection() {
                dragModeButtons.forEach { (mode, button) ->
                    val active = mode == selectedDragMode
                    button.setTextColor(if (active) Color.WHITE else Color.LTGRAY)
                    button.background = GradientDrawable().apply {
                        setColor(if (active) Color.rgb(0, 105, 190) else Color.rgb(10, 27, 46))
                        cornerRadius = dp(7).toFloat()
                        setStroke(dp(1), if (active) Color.rgb(0, 200, 255) else Color.rgb(35, 65, 95))
                    }
                }
            }
            listOf("LOW", "SMOOTH", "HIGH").forEach { mode ->
                val modeButton = TextView(this@FloatingPanelService).apply {
                    text = mode
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setPadding(dp(3), dp(8), dp(3), dp(8))
                    setOnClickListener {
                        selectedDragMode = mode
                        dragPrefs.edit().putString("drag_fire_mode", mode).apply()
                        renderDragModeSelection()
                    }
                }
                dragModeButtons[mode] = modeButton
                dragModeRow.addView(modeButton, LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    leftMargin = dp(2); rightMargin = dp(2)
                })
            }
            renderDragModeSelection()
            detailsHost.addView(dragModeRow)

            val dragValueRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), dp(2), dp(3), dp(1))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "LEVEL"
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            val dragValueLabel = TextView(this@FloatingPanelService).apply {
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            dragValueRow.addView(dragValueLabel, LinearLayout.LayoutParams(dp(38), -2))
            detailsHost.addView(dragValueRow)

            val dragLevelSeek = SeekBar(this@FloatingPanelService).apply {
                max = 99
                progress = (dragPrefs.getInt("drag_fire_level", 50).coerceIn(1, 100) - 1)
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                dragValueLabel.text = (progress + 1).toString()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val level = progress + 1
                        dragValueLabel.text = level.toString()
                        if (fromUser) dragPrefs.edit().putInt("drag_fire_level", level).apply()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            detailsHost.addView(dragLevelSeek, LinearLayout.LayoutParams(-1, dp(30)).apply {
                leftMargin = dp(2); rightMargin = dp(2); bottomMargin = dp(3)
            })

            val fpsDisplayRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(5), dp(4), dp(5))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "FPS DI LAYAR  •  KIRI BAWAH"
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(Button(this@FloatingPanelService).apply {
                    text = if (getSharedPreferences("nova_floating_panel", MODE_PRIVATE).getBoolean("fps_overlay_enabled", false)) "ON" else "OFF"
                    isAllCaps = false
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    setOnClickListener {
                        val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
                        val enabled = !prefs.getBoolean("fps_overlay_enabled", false)
                        prefs.edit().putBoolean("fps_overlay_enabled", enabled).apply()
                        text = if (enabled) "ON" else "OFF"
                        setFpsOverlayEnabled(enabled)
                    }
                }, LinearLayout.LayoutParams(dp(58), dp(32)))
            }
            detailsHost.addView(fpsDisplayRow)

            val opacityRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), dp(5), dp(7), dp(5))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(8, 27, 43))
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(1), Color.rgb(0, 105, 150))
                }
            }
            opacityRow.addView(TextView(this@FloatingPanelService).apply {
                text = "OPACITY"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(0, 195, 225))
            })
            val opacityLabel = TextView(this@FloatingPanelService).apply {
                text = "${opacity}%"
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            val opacitySeek = SeekBar(this@FloatingPanelService).apply {
                max = 100
                progress = opacity
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        opacityLabel.text = "$progress%"
                        applyOpacity(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            opacityRow.addView(opacitySeek, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                leftMargin = dp(7); rightMargin = dp(5)
            })
            opacityRow.addView(opacityLabel, LinearLayout.LayoutParams(dp(38), -2))
            detailsHost.addView(opacityRow)
            detailsHost.addView(TextView(this@FloatingPanelService).apply {
                text = "0% menyembunyikan panel • ketuk logo NOVA untuk membuka kembali"
                textSize = 9f
                setTextColor(Color.LTGRAY)
                setPadding(dp(4), dp(3), dp(4), dp(1))
            })

            val bubbleSizeRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3), dp(2), dp(3), dp(2))
                addView(TextView(this@FloatingPanelService).apply {
                    text = "BUBBLE SIZE"
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                }, LinearLayout.LayoutParams(dp(88), -2))
            }
            val bubbleSizeLabel = TextView(this@FloatingPanelService).apply {
                textSize = 10f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }
            val bubbleSizeSeek = SeekBar(this@FloatingPanelService).apply {
                max = 56
                progress = (panelPrefs.getInt("bubble_size", 48) - 32).coerceIn(0, 56)
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                bubbleSizeLabel.text = "${progress + 32}dp"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val size = progress + 32
                        bubbleSizeLabel.text = "${size}dp"
                        if (fromUser) {
                            panelPrefs.edit().putInt("bubble_size", size).apply()
                            bubble.layoutParams = (bubble.layoutParams ?: LinearLayout.LayoutParams(dp(size), dp(size))).apply {
                                width = dp(size); height = dp(size)
                            }
                            bubble.requestLayout()
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            bubbleSizeRow.addView(bubbleSizeSeek, LinearLayout.LayoutParams(0, dp(30), 1f))
            bubbleSizeRow.addView(bubbleSizeLabel, LinearLayout.LayoutParams(dp(42), -2))
            detailsHost.addView(bubbleSizeRow)

            val panelScaleRow = LinearLayout(this@FloatingPanelService).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(3), dp(5), dp(3), dp(2))
            }
            val panelScaleLabel = TextView(this@FloatingPanelService).apply {
                textSize = 10f
                setTextColor(Color.LTGRAY)
            }
            val panelScaleSeek = SeekBar(this@FloatingPanelService).apply {
                max = 60
                progress = (panelPrefs.getInt("panel_scale", 100) - 70).coerceIn(0, 60)
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                panelScaleLabel.text = "PANEL SCALE  •  ${progress + 70}%"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        val scale = value + 70
                        panelScaleLabel.text = "PANEL SCALE  •  $scale%"
                        if (fromUser) {
                            panelPrefs.edit().putInt("panel_scale", scale).apply()
                            val factor = scale / 100f
                            card.scaleX = factor
                            card.scaleY = factor
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }
            panelScaleRow.addView(panelScaleLabel)
            panelScaleRow.addView(panelScaleSeek)
            detailsHost.addView(panelScaleRow)
            val initialPanelScale = panelPrefs.getInt("panel_scale", 100).coerceIn(70, 130) / 100f
            card.scaleX = initialPanelScale
            card.scaleY = initialPanelScale

            // Width changes the measured layout; height is a minimum so content is never clipped.
            fun addPanelDimensionControl(label: String, key: String, min: Int, max: Int, fallback: Int, onValue: (Int) -> Unit) {
                val dimensionLabel = TextView(this@FloatingPanelService).apply {
                    textSize = 10f
                    setTextColor(Color.LTGRAY)
                    setPadding(dp(3), dp(5), dp(3), 0)
                }
                val dimensionSeek = SeekBar(this@FloatingPanelService).apply {
                    this.max = max - min
                    progress = (panelPrefs.getInt(key, fallback).coerceIn(min, max) - min)
                    progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(0, 175, 255))
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    dimensionLabel.text = "${label}  •  ${progress + min}dp"
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                            val dimension = value + min
                            dimensionLabel.text = "${label}  •  ${dimension}dp"
                            if (fromUser) {
                                panelPrefs.edit().putInt(key, dimension).apply()
                                onValue(dimension)
                            }
                        }
                        override fun onStartTrackingTouch(bar: SeekBar?) {}
                        override fun onStopTrackingTouch(bar: SeekBar?) {}
                    })
                }
                detailsHost.addView(dimensionLabel)
                detailsHost.addView(dimensionSeek, LinearLayout.LayoutParams(-1, dp(30)))
            }
            val screenWidthDp = resources.configuration.screenWidthDp
            val widthMin = 260
            val widthMax = minOf(520, (screenWidthDp - 24).coerceAtLeast(widthMin))
            addPanelDimensionControl("PANEL WIDTH", "panel_width_dp", widthMin, widthMax,
                if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                    (screenWidthDp - 24).coerceIn(widthMin, widthMax) else 330) { width ->
                card.layoutParams?.let { lp ->
                    lp.width = dp(width)
                    card.layoutParams = lp
                }
                card.requestLayout()
            }
            addPanelDimensionControl("PANEL MIN HEIGHT", "panel_min_height_dp", 240, 700, 300) { height ->
                card.minimumHeight = dp(height)
                card.requestLayout()
            }
            card.minimumHeight = dp(panelPrefs.getInt("panel_min_height_dp", 300).coerceIn(240, 700))

            applyOpacity(opacity)

        }

        card.visibility = View.GONE
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val bubbleSize = panelPrefs.getInt("bubble_size", 48).coerceIn(32, 88)
            addView(bubble, LinearLayout.LayoutParams(dp(bubbleSize), dp(bubbleSize)))
            val screenWidthDp = resources.configuration.screenWidthDp
            val maxPanelWidth = minOf(520, (screenWidthDp - 24).coerceAtLeast(260))
            val panelWidth = panelPrefs.getInt("panel_width_dp",
                if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                    (screenWidthDp - 24).coerceIn(260, maxPanelWidth) else 330
            ).coerceIn(260, maxPanelWidth)
            addView(card, LinearLayout.LayoutParams(dp(panelWidth), -2).apply { topMargin = dp(6) })
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Keep touches outside the actual floating panel window routed to the game.
            // Without NOT_TOUCH_MODAL, an expanded overlay can interfere with game login/taps.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = panelPrefs.getInt("panel_x", dp(8)).coerceAtLeast(0)
            y = panelPrefs.getInt("panel_y", dp(120)).coerceAtLeast(0)
        }

        fun togglePanel() {
            if (opacity == 0) {
                applyOpacity(lastVisibleOpacity.coerceAtLeast(1))
                card.visibility = View.VISIBLE
            } else {
                card.visibility = if (card.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        bubble.setOnClickListener { togglePanel() }

        var sx = 0f; var sy = 0f; var px = 0; var py = 0
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = event.rawX; sy = event.rawY; px = params.x; py = params.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!panelLocked) {
                        params.x = (px + (event.rawX - sx).toInt()).coerceAtLeast(0)
                        params.y = (py + (event.rawY - sy).toInt()).coerceAtLeast(0)
                        try { wm.updateViewLayout(container, params) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!panelLocked) panelPrefs.edit().putInt("panel_x", params.x).putInt("panel_y", params.y).apply()
                    if (kotlin.math.abs(event.rawX - sx) < dp(6) &&
                        kotlin.math.abs(event.rawY - sy) < dp(6)) bubble.performClick()
                    true
                }
                else -> true
            }
        }
        root = container
        try { wm.addView(container, params) } catch (_: Exception) { root = null; stopSelf() }
    }

    private fun applySystemResolution(width: Int, height: Int, dpi: Int) {
        if (!Shizuku.pingBinder() ||
            Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.widget.Toast.makeText(this, "Aktifkan izin Shizuku untuk menerapkan resolusi.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val currentSize = runShizukuCommand("wm size")
            val currentDensity = runShizukuCommand("wm density")
            val physicalSize = Regex("Physical size: (\\d+x\\d+)", RegexOption.IGNORE_CASE)
                .find(currentSize.orEmpty())?.groupValues?.getOrNull(1)
            val physicalDensity = Regex("Physical density: (\\d+)", RegexOption.IGNORE_CASE)
                .find(currentDensity.orEmpty())?.groupValues?.getOrNull(1)
            val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            if (physicalSize != null && physicalDensity != null) {
                prefs.edit().putString("original_physical_size", physicalSize)
                    .putString("original_physical_density", physicalDensity).apply()
            }
            val result = runShizukuCommand("wm size ${width}x${height} && wm density $dpi")
            handler.post {
                android.widget.Toast.makeText(
                    this,
                    if (result != null) "Resolusi NOVA diterapkan. Jika tampilan bermasalah, gunakan RESET SYSTEM."
                    else "Gagal menerapkan resolusi. Periksa izin Shizuku.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun resetSystemResolution() {
        if (!Shizuku.pingBinder() ||
            Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.widget.Toast.makeText(this, "Izin Shizuku diperlukan untuk reset resolusi.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val result = runShizukuCommand("wm size reset && wm density reset")
            val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            prefs.edit().remove("profile_width").remove("profile_height").remove("profile_dpi").apply()
            handler.post {
                android.widget.Toast.makeText(
                    this,
                    if (result != null) "Resolusi dan DPI dikembalikan ke nilai fisik Android."
                    else "Reset gagal. Coba lagi setelah memastikan Shizuku aktif.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private var crosshairView: View? = null
    private var crosshairParams: WindowManager.LayoutParams? = null

    private fun updateCrosshairOverlay(enabled: Boolean, style: String, xPercent: Int, yPercent: Int) {
        if (!enabled) {
            crosshairView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            crosshairView = null
            crosshairParams = null
            return
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            android.widget.Toast.makeText(this, "Izin tampil di atas aplikasi diperlukan untuk crosshair.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val size = dp(48)
        val params = WindowManager.LayoutParams(
            size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((width - size) * xPercent.coerceIn(0, 100) / 100f).toInt()
            y = ((height - size) * yPercent.coerceIn(0, 100) / 100f).toInt()
        }
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = dp(2).toFloat()
            setStyle(android.graphics.Paint.Style.STROKE)
        }
        val view = object : View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                when (style) {
                    "Dot" -> {
                        paint.style = android.graphics.Paint.Style.FILL
                        canvas.drawCircle(cx, cy, dp(3).toFloat(), paint)
                    }
                    "Plus" -> {
                        paint.style = android.graphics.Paint.Style.STROKE
                        canvas.drawLine(cx - dp(12), cy, cx + dp(12), cy, paint)
                        canvas.drawLine(cx, cy - dp(12), cx, cy + dp(12), paint)
                    }
                    "X" -> {
                        paint.style = android.graphics.Paint.Style.STROKE
                        canvas.drawLine(cx - dp(10), cy - dp(10), cx + dp(10), cy + dp(10), paint)
                        canvas.drawLine(cx + dp(10), cy - dp(10), cx - dp(10), cy + dp(10), paint)
                    }
                    else -> {
                        paint.style = android.graphics.Paint.Style.STROKE
                        canvas.drawCircle(cx, cy, dp(10).toFloat(), paint)
                    }
                }
            }
        }
        try {
            val old = crosshairView
            if (old == null) wm.addView(view, params) else {
                wm.removeView(old)
                wm.addView(view, params)
            }
            crosshairView = view
            crosshairParams = params
        } catch (_: Exception) {
            crosshairView = null
            crosshairParams = null
        }
    }

    private fun requestFpsSample() {
        // When no game is selected, monitor NOVA itself; when a game is selected, monitor that game.
        val pkg = targetPackage ?: packageName
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            fpsValue?.text = "IZIN SHIZUKU"
            fpsOverlay?.text = "FPS  IZIN SHIZUKU"
            return
        }
        if (!fpsReadInProgress.compareAndSet(false, true)) return
        fpsValue?.text = "MENGUKUR…"
        Thread {
            val fps = try {
                if (Shizuku.pingBinder() &&
                    Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
                ) readGameFps(pkg) else null
            } catch (_: Exception) {
                null
            } finally {
                fpsReadInProgress.set(false)
            }
            handler.post {
                if ((targetPackage ?: packageName) == pkg) {
                    val displayValue = fps?.let { "$it" } ?: "TIDAK TERSEDIA"
                    fpsValue?.text = displayValue
                    fpsOverlay?.text = "FPS  $displayValue"
                }
            }
        }.start()
    }

    // Reads real frame-present timestamps from SurfaceFlinger using the Shizuku shell grant.
    // Device/game layer names vary, so unsupported layers intentionally return N/A.
    // Fallback for devices where SurfaceFlinger latency is hidden or disabled.
    // gfxinfo framestats exposes real completed-frame timestamps for the target app.
    private fun readFpsFromGfxInfo(packageName: String): Int? {
        val output = runShizukuCommand("dumpsys gfxinfo '$packageName' framestats") ?: return null
        val lines = output.lineSequence().toList()
        val headerIndex = lines.indexOfFirst { it.startsWith("Flags,") || it.contains("FrameCompleted") && it.contains("IntendedVsync") }
        if (headerIndex < 0) return null
        val header = lines[headerIndex].split(',').map { it.trim().trim('"') }
        val completedIndex = header.indexOfFirst { it.equals("FrameCompleted", ignoreCase = true) }
        if (completedIndex < 0) return null
        val timestamps = lines.drop(headerIndex + 1).mapNotNull { line ->
            val columns = line.split(',')
            if (columns.size <= completedIndex) return@mapNotNull null
            columns[completedIndex].trim().trim('"').toLongOrNull()?.takeIf { it > 0L }
        }.distinct().sorted().takeLast(90)
        if (timestamps.size < 2) return null
        val newest = timestamps.last()
        val age = System.nanoTime() - newest
        if (age < 0L || age > TimeUnit.SECONDS.toNanos(3)) return null
        val recent = timestamps.takeLast(60)
        val elapsed = recent.last() - recent.first()
        if (elapsed <= 0L) return null
        val fps = (((recent.size - 1) * 1_000_000_000.0) / elapsed).toInt()
        return fps.takeIf { it in 1..240 }
    }

    private fun readGameFps(packageName: String): Int? {
        readFpsFromGfxInfo(packageName)?.let { return it }
        val layerOutput = runShizukuCommand("dumpsys SurfaceFlinger --list") ?: return null
        // Check every matching layer: the first package match is not always the layer
        // that actually presents the game's frames (some devices expose helper layers first).
        val layers = layerOutput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains(packageName, ignoreCase = true) }
            .distinct()
            .sortedByDescending { layer ->
                when {
                    layer.contains("SurfaceView", ignoreCase = true) -> 3
                    layer.contains("BLAST", ignoreCase = true) -> 2
                    layer.contains("Activity", ignoreCase = true) -> 1
                    else -> 0
                }
            }
            .take(12)
            .toList()
        if (layers.isEmpty()) return null

        var bestFps: Int? = null
        var newestValidFrameNs = 0L
        for (layer in layers) {
            val quotedLayer = layer.replace("'", "'\\''")
            val output = runShizukuCommand("dumpsys SurfaceFlinger --latency '$quotedLayer'") ?: continue
            // The first output line is the display refresh period, not a frame.
            val timestamps = output.lineSequence().mapNotNull { line ->
                val columns = line.trim().split(Regex("\\s+"))
                if (columns.size < 3) return@mapNotNull null
                // Preserve column positions: dropping a malformed token would shift
                // actual-present into the wrong slot and could fabricate an FPS result.
                val desiredPresent = columns[0].toLongOrNull() ?: return@mapNotNull null
                val actualPresent = columns[1].toLongOrNull() ?: return@mapNotNull null
                val frameReady = columns[2].toLongOrNull() ?: return@mapNotNull null
                if (desiredPresent < 0L || frameReady < 0L) null else actualPresent.takeIf { it > 0L }
            }.toList().distinct().sorted().takeLast(90)
            if (timestamps.size < 2) continue

            val newestFrameNs = timestamps.last()
            val frameAgeNs = System.nanoTime() - newestFrameNs
            if (frameAgeNs < 0L || frameAgeNs > TimeUnit.SECONDS.toNanos(3)) continue

            val recent = timestamps.takeLast(60)
            val elapsedNs = recent.last() - recent.first()
            if (elapsedNs <= 0L) continue
            val fps = (((recent.size - 1) * 1_000_000_000.0) / elapsedNs).toInt()
            if (fps in 1..240 && newestFrameNs > newestValidFrameNs) {
                bestFps = fps
                newestValidFrameNs = newestFrameNs
            }
        }
        return bestFps
    }

    private fun runShizukuCommand(command: String): String? {
        val remote = try {
            // Shizuku 13.1.5 keeps newProcess private and returns ShizukuRemoteProcess,
            // not java.lang.Process. Use reflection only for this deprecated transition API.
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            method.isAccessible = true
            method.invoke(null, arrayOf("sh", "-c", command), null, null)
        } catch (_: Exception) {
            return null
        } ?: return null

        val commandFinished = AtomicBoolean(false)
        val watchdog = Thread {
            try { Thread.sleep(10_000L) } catch (_: InterruptedException) { return@Thread }
            if (commandFinished.compareAndSet(false, true)) {
                try { remote.javaClass.getMethod("destroy").invoke(remote) } catch (_: Exception) { }
            }
        }.apply { isDaemon = true; name = "NOVA-Shizuku-watchdog" }
        watchdog.start()
        // Drain stderr concurrently so a verbose vendor shell command cannot block
        // the remote process while the caller is reading stdout.
        val stderrDrain = Thread {
            try {
                val error = remote.javaClass.getMethod("getErrorStream").invoke(remote) as java.io.InputStream
                val buffer = ByteArray(4096)
                while (error.read(buffer) >= 0) { /* discard diagnostic output */ }
            } catch (_: Exception) { }
        }.apply { isDaemon = true; name = "NOVA-Shizuku-stderr" }
        stderrDrain.start()
        return try {
            val input = remote.javaClass.getMethod("getInputStream").invoke(remote) as java.io.InputStream
            val output = input.bufferedReader().use { it.readText() }
            val exitCode = remote.javaClass.getMethod("waitFor").invoke(remote) as Int
            if (exitCode == 0) output else null
        } catch (_: Exception) {
            null
        } finally {
            commandFinished.set(true)
            watchdog.interrupt()
            try { remote.javaClass.getMethod("destroy").invoke(remote) } catch (_: Exception) { }
            try { stderrDrain.join(250L) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
    }


    private fun setFpsOverlayEnabled(enabled: Boolean) {
        if (!enabled) {
            fpsOverlay?.let { view ->
                try { wm.removeView(view) } catch (_: Exception) { }
            }
            fpsOverlay = null
            fpsOverlayParams = null
            return
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            android.widget.Toast.makeText(this, "Izinkan tampil di atas aplikasi lain untuk menampilkan FPS.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (fpsOverlay != null) return
        val view = TextView(this).apply {
            text = "FPS  " + (fpsValue?.text?.toString() ?: "—")
            val overlayPrefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            textSize = overlayPrefs.getInt("fps_overlay_text_size", 13).coerceIn(10, 34).toFloat()
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(when (overlayPrefs.getString("fps_overlay_color", "WHITE")) {
                "CYAN" -> Color.rgb(0, 220, 255)
                "GREEN" -> Color.rgb(100, 255, 130)
                else -> Color.WHITE
            })
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 5, 18, 28))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(0, 190, 230))
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            val prefs = getSharedPreferences("nova_floating_panel", MODE_PRIVATE)
            x = (resources.displayMetrics.widthPixels * prefs.getInt("fps_overlay_x", 3).coerceIn(0, 100) / 100f).toInt()
            y = (resources.displayMetrics.heightPixels * prefs.getInt("fps_overlay_y", 4).coerceIn(0, 100) / 100f).toInt()
        }
        try {
            wm.addView(view, params)
            fpsOverlay = view
            fpsOverlayParams = params
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "FPS overlay tidak dapat ditampilkan.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun readCpuUsage(): Int? = try {
        RandomAccessFile("/proc/stat", "r").use { file ->
            val rawValues = file.readLine().trim().split(Regex("\\s+")).drop(1)
            // Reject malformed rows instead of compacting fields and shifting CPU columns.
            if (rawValues.size < 4 || rawValues.any { it.toLongOrNull() == null }) return null
            val values = rawValues.map { it.toLong() }
            // Linux guest/guest_nice are already included in user/nice; exclude them
            // to avoid double-counting CPU time on Android kernels that expose them.
            val counters = values.take(8)
            val idle = counters[3] + counters.getOrElse(4) { 0L }
            val total = counters.sum()
            val old = previousCpu
            previousCpu = longArrayOf(total, idle)
            if (old == null) null else {
                val totalDelta = total - old[0]
                val idleDelta = idle - old[1]
                if (totalDelta <= 0L || idleDelta < 0L || idleDelta > totalDelta) null
                else (((totalDelta - idleDelta) * 100L) / totalDelta).toInt().coerceIn(0, 100)
            }
        }
    } catch (_: Exception) { null }

    /**
     * Read a real GPU busy counter when the kernel exposes one.
     * KGSL reports "busy total" counters; percentage is derived from their delta
     * across consecutive refreshes. If the driver hides the node, show N/A rather
     * than inventing a utilization value.
     */
    private var previousGpuCounters: LongArray? = null
    private fun readGpuUsage(): Int? = try {
        val raw = java.io.File("/sys/class/kgsl/kgsl-3d0/gpubusy")
        if (!raw.canRead()) return null
        val values = raw.readText().trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
        if (values.size < 2) return null
        val old = previousGpuCounters
        previousGpuCounters = longArrayOf(values[0], values[1])
        if (old == null) null else {
            val busyDelta = values[0] - old[0]
            val totalDelta = values[1] - old[1]
            if (busyDelta < 0L || totalDelta <= 0L || busyDelta > totalDelta) null
            else ((busyDelta * 100L) / totalDelta).toInt().coerceIn(0, 100)
        }
    } catch (_: Exception) { null }

    private fun launchSelectedGame() {
        updateBoostStatus("BOOSTING…")
        val pkg = targetPackage
        if (pkg.isNullOrBlank()) {
            updateBoostStatus("BOOST GAGAL")
            return
        }
        try {
            // Run supported Android checks before opening the selected game.
            val memory = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            val power = getSystemService(POWER_SERVICE) as PowerManager
            val thermalSevere = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch == null) {
                updateBoostStatus("BOOST GAGAL")
                return
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            // This confirms the supported checks and launch request completed; it does not claim clock or FPS changes.
            updateBoostStatus("SUDAH BOOST")
            if (memory.lowMemory || thermalSevere) {
                android.widget.Toast.makeText(
                    this,
                    if (thermalSevere) "Peringatan: suhu perangkat tinggi." else "Peringatan: RAM sistem rendah.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        } catch (_: Exception) {
            updateBoostStatus("BOOST GAGAL")
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        fpsOverlay?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        fpsOverlay = null
        fpsOverlayParams = null
        crosshairView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        crosshairView = null
        crosshairParams = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_TARGET_PACKAGE = "nova_target_game_package"
        const val EXTRA_BOOST_STATUS = "nova_boost_status"
    }
}