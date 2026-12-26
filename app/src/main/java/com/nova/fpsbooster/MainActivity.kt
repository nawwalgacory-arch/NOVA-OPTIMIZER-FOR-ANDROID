package com.nova.fpsbooster

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.app.AlertDialog
import android.app.ActivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.content.IntentFilter
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.net.HttpURLConnection
import java.net.URL
import android.util.Base64
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.security.SecureRandom
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val bg = Color.rgb(5, 10, 16)
    private val panel = Color.rgb(12, 22, 32)
    private val cyan = Color.rgb(0, 213, 245)
    private var selectedPackage: String? = null
    private var gameSearchQuery = ""
    private var developerUnlocked = false
    private lateinit var status: TextView
    private lateinit var gameList: LinearLayout
    private val random = SecureRandom()
    private var selectedDuration = "7 DAYS"
    private var selectedLicenseTier = "USER"
    private var deviceLimit = 1
    private lateinit var licenseClient: LicenseClient
    private var licenseValidationInProgress = false
    private var dashboardVisible = false
    private val sessionHandler = Handler(Looper.getMainLooper())
    private val sessionCheck = object : Runnable {
        override fun run() {
            validateSavedLicense()
            sessionHandler.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        // Keep landscape controls clear of display cutouts on Android 15+.
        // System bars remain immersive; only the physical cutout safe area is applied.
        window.decorView.setOnApplyWindowInsetsListener { view, insets ->
            val cutout = insets.displayCutout
            view.setPadding(
                cutout?.safeInsetLeft ?: 0,
                cutout?.safeInsetTop ?: 0,
                cutout?.safeInsetRight ?: 0,
                cutout?.safeInsetBottom ?: 0
            )
            insets
        }
        window.decorView.requestApplyInsets()

        licenseClient = LicenseClient(this)
        if (BuildConfig.DEV_EDITION) showDashboard() else showLicenseActivation("USER")
    }

    override fun onResume() {
        super.onResume()
        validateSavedLicense()
        sessionHandler.removeCallbacks(sessionCheck)
        sessionHandler.postDelayed(sessionCheck, 60_000L)
    }

    override fun onPause() {
        sessionHandler.removeCallbacks(sessionCheck)
        super.onPause()
    }

    private fun validateSavedLicense() {
        if (!::licenseClient.isInitialized || licenseValidationInProgress) return
        val tier = licenseClient.activeTier()
        if (tier != "USER" && tier != "SUPPORT") return
        licenseValidationInProgress = true
        licenseClient.revalidate { result ->
            licenseValidationInProgress = false
            if (result.ok && result.tier == tier) {
                if (tier == "USER" && !dashboardVisible) showDashboard()
                return@revalidate
            }
            if (result.reason in setOf("expired", "revoked", "not_activated_on_device", "invalid_key")) {
                licenseClient.clear()
                Toast.makeText(this, "Masa akses $tier telah berakhir atau dicabut. Akses dikunci otomatis.", Toast.LENGTH_LONG).show()
            }
            if (tier == "USER") {
                showLicenseActivation("USER", "Lisensi USER belum dapat diverifikasi. Sambungkan internet dan periksa kembali.")
            } else {
                showDashboard()
            }
        }
    }

    private fun verifyUserAccess(onValid: () -> Unit) {
        if (BuildConfig.DEV_EDITION) {
            onValid()
            return
        }
        if (licenseClient.activeTier() != "USER") {
            showLicenseActivation("USER")
            return
        }
        licenseClient.revalidate { result ->
            if (result.ok && result.tier == "USER") {
                onValid()
            } else {
                if (result.reason in setOf("expired", "revoked", "not_activated_on_device", "invalid_key")) {
                    licenseClient.clear()
                    Toast.makeText(this, "Lisensi USER berakhir atau dicabut. Kamu otomatis keluar.", Toast.LENGTH_LONG).show()
                }
                showLicenseActivation("USER", "Lisensi tidak dapat diverifikasi. Periksa koneksi internet.")
            }
        }
    }

    private fun verifySupportAccess(onValid: () -> Unit) {
        if (!BuildConfig.DEV_EDITION || licenseClient.activeTier() != "SUPPORT") {
            showDashboard()
            return
        }
        licenseClient.revalidate { result ->
            if (result.ok && result.tier == "SUPPORT") {
                onValid()
            } else {
                if (result.reason in setOf("expired", "revoked", "not_activated_on_device", "invalid_key")) licenseClient.clear()
                Toast.makeText(this, "Akses Support tidak dapat diverifikasi. Fitur dikunci.", Toast.LENGTH_LONG).show()
                showDashboard()
            }
        }
    }

    private fun showLicenseActivation(expectedTier: String, notice: String = "") {
        if (expectedTier == "USER") dashboardVisible = false
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(bg)
        }
        root.addView(label("NOVA • $expectedTier LICENSE", 24f, cyan, true))
        root.addView(label(
            if (expectedTier == "SUPPORT") "Masukkan license key Support untuk membuka Advanced Optimizer dan Graphics Unlock Center. Masa aktif 3 bulan dimulai saat aktivasi pertama."
            else "Masukkan license key USER untuk mengaktifkan NOVA FPS BOOSTER.",
            14f, Color.LTGRAY
        ))
        if (notice.isNotBlank()) root.addView(label(notice, 12f, 0xFFFFB74D.toInt()))
        val input = EditText(this).apply {
            hint = "NOVA-XXXXX-XXXXX-XXXXX-XXXXX"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(input)
        root.addView(button("ACTIVATE LICENSE") {
            val key = input.text.toString().trim()
            if (key.isBlank()) {
                Toast.makeText(this, "Masukkan license key terlebih dahulu.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Memeriksa lisensi ke server…", Toast.LENGTH_SHORT).show()
                licenseClient.activate(key) { result ->
                    if (result.ok && result.tier == expectedTier) {
                        Toast.makeText(this, "Lisensi $expectedTier berhasil diaktifkan.", Toast.LENGTH_LONG).show()
                        if (expectedTier == "USER") showDashboard() else showSupportCenter()
                    } else {
                        if (result.ok) licenseClient.clear()
                        val message = when (result.reason) {
                            "server_not_configured" -> "Server belum dikonfigurasi. Aplikasi belum dapat mengaktifkan lisensi."
                            "network_error" -> "Tidak dapat terhubung ke server. Periksa internet dan konfigurasi server."
                            "expired" -> "Lisensi sudah kedaluwarsa."
                            "revoked" -> "Lisensi telah dicabut."
                            "device_limit" -> "Batas perangkat untuk lisensi ini sudah tercapai."
                            else -> "Lisensi tidak valid atau jenis akses tidak sesuai."
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        })
        if (expectedTier == "USER" && licenseClient.hasSavedLicense()) {
            root.addView(button("RETRY LICENSE CHECK") {
                Toast.makeText(this, "Mencoba aktivasi lisensi kembali…", Toast.LENGTH_SHORT).show()
                licenseClient.retryActivation { result ->
                    if (result.ok && result.tier == "USER") {
                        Toast.makeText(this, "Lisensi USER berhasil diverifikasi.", Toast.LENGTH_LONG).show()
                        showDashboard()
                    } else {
                        if (result.ok) licenseClient.clear()
                        val message = when (result.reason) {
                            "server_not_configured" -> "Server belum dikonfigurasi."
                            "network_error" -> "Koneksi gagal. Key tersimpan aman; coba lagi saat internet tersedia."
                            "expired" -> "Lisensi sudah kedaluwarsa."
                            "revoked" -> "Lisensi telah dicabut."
                            "device_limit" -> "Batas perangkat lisensi sudah tercapai."
                            else -> "Lisensi tidak valid atau jenis akses tidak sesuai."
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }
            })
        }
        if (expectedTier == "SUPPORT") root.addView(button("BACK TO DEVELOPER MENU") { showDashboard() })
        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class CircularGaugeView(
        context: Context,
        private val caption: String,
        private val percent: Int?,
        private val valueText: String
    ) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = Color.rgb(32, 53, 68)
            strokeWidth = dp(7).toFloat()
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 17f * resources.displayMetrics.scaledDensity
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cyan
            textAlign = Paint.Align.CENTER
            textSize = 10f * resources.displayMetrics.scaledDensity
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = cyan
            strokeWidth = dp(7).toFloat()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val desiredWidth = dp(88)
            val desiredHeight = dp(126)
            setMeasuredDimension(
                resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = dp(43).toFloat()
            val radius = dp(30).toFloat()
            val bounds = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawArc(bounds, 0f, 360f, false, trackPaint)
            if (percent != null) {
                canvas.drawArc(bounds, -90f, 3.6f * percent.coerceIn(0, 100), false, arcPaint)
            } else {
                valuePaint.color = Color.LTGRAY
            }
            canvas.drawText(valueText, cx, cy + dp(6), valuePaint)
            canvas.drawText(caption, cx, cy + radius + dp(22), captionPaint)
            valuePaint.color = Color.WHITE
        }
    }

    private inner class FpsGraphView(context: Context) : View(context) {
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(45, 62, 76)
            strokeWidth = dp(1).toFloat()
        }
        private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.LTGRAY
            textSize = 10f * resources.displayMetrics.scaledDensity
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cyan
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = panel
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15f * resources.displayMetrics.scaledDensity
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cyan
            textSize = 17f * resources.displayMetrics.scaledDensity
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.LTGRAY
            textSize = 11f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
        }

        // Hanya isi dengan sampel FPS game yang benar-benar terbaca.
        private var fpsSamples: List<Int> = emptyList()

        fun setFpsSamples(samples: List<Int>) {
            fpsSamples = samples.takeLast(60).map { it.coerceIn(1, 150) }
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(
                resolveSize(dp(560), widthMeasureSpec),
                resolveSize(dp(260), heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val outer = RectF(dp(3).toFloat(), dp(3).toFloat(),
                width - dp(3).toFloat(), height - dp(3).toFloat())
            canvas.drawRoundRect(outer, dp(14).toFloat(), dp(14).toFloat(), panelPaint)
            canvas.drawText("FPS GRAPH", dp(18).toFloat(), dp(28).toFloat(), titlePaint)

            val badge = RectF(width - dp(112).toFloat(), dp(10).toFloat(),
                width - dp(14).toFloat(), dp(42).toFloat())
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(8, 37, 52)
            }
            canvas.drawRoundRect(badge, dp(8).toFloat(), dp(8).toFloat(), badgePaint)
            val current = fpsSamples.lastOrNull()?.let { "$it FPS" } ?: "N/A FPS"
            canvas.drawText(current, badge.centerX(), badge.centerY() + dp(6).toFloat(), valuePaint)

            val labels = intArrayOf(150, 120, 100, 50, 10, 1)
            val left = dp(42).toFloat()
            val right = width - dp(16).toFloat()
            val top = dp(58).toFloat()
            val bottom = height - dp(24).toFloat()
            val plotHeight = bottom - top
            labels.forEach { value ->
                // Posisi garis bantu proporsional terhadap nilai FPS 1–150.
                val y = bottom - ((value - 1f) / 149f) * plotHeight
                canvas.drawText(value.toString(), dp(10).toFloat(), y + dp(4).toFloat(), axisPaint)
                canvas.drawLine(left, y, right, y, gridPaint)
            }

            if (fpsSamples.isNotEmpty()) {
                val path = android.graphics.Path()
                fpsSamples.forEachIndexed { index, fps ->
                    val x = if (fpsSamples.size == 1) right else
                        left + (right - left) * index / (fpsSamples.size - 1)
                    val y = bottom - ((fps - 1f) / 149f) * plotHeight
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, linePaint)
            } else {
                canvas.drawText("FPS aktual menunggu sumber data game",
                    (left + right) / 2f, (top + bottom) / 2f, hintPaint)
            }
        }
    }

    private fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

    private fun button(text: String, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(14, 31, 46))
                setStroke(dp(1), Color.rgb(0, 150, 185))
            }
            isAllCaps = false
            gravity = Gravity.CENTER
            textSize = 12f
            minHeight = dp(42)
            minimumHeight = dp(42)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            stateListAnimator = null
            setOnClickListener { action() }
        }

    private fun addNavButton(nav: LinearLayout, title: String, action: () -> Unit) {
        val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
        params.bottomMargin = dp(8)
        nav.addView(button(title, action).apply {
            textSize = 11f
            letterSpacing = 0.06f
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(13, 34, 49), Color.rgb(8, 20, 31))).apply {
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(25, 91, 113))
            }
        }, params)
    }

    private fun premiumCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(12, 39, 55), Color.rgb(8, 18, 29))).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.rgb(0, 123, 157))
        }
        elevation = dp(3).toFloat()
    }

    private fun sectionCaption(text: String): TextView =
        label(text, 11f, cyan, true).apply { letterSpacing = 0.12f }

    private fun showDashboard() {
        dashboardVisible = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bg)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(panel)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        nav.addView(label("N", 34f, cyan, true))
        nav.addView(label("NOVA\nFPS BOOSTER", 16f, Color.WHITE, true))
        addNavButton(nav, "⌂  OVERVIEW") { showDashboard() }
        addNavButton(nav, "▦  GAME LIBRARY") { showGameLibrary() }
        addNavButton(nav, "◉  SYSTEM MONITOR") { showMonitorPage() }
        if (BuildConfig.DEV_EDITION) addNavButton(nav, "⚙  DEVELOPER") { showDeveloper() }
        nav.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        nav.addView(label(if (BuildConfig.DEV_EDITION) "DEV EDITION" else "USER EDITION",
            9f, cyan, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(6)) })
        root.addView(nav, LinearLayout.LayoutParams(dp(210), LinearLayout.LayoutParams.MATCH_PARENT))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
        }
        content.addView(label("GOOD GAMING. BETTER CONTROL.", 22f, Color.WHITE, true))
        content.addView(label("NOVA PERFORMANCE CONSOLE  •  ANDROID", 11f, cyan, true))
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        val selectedGameName = selectedPackage?.let { pkg ->
            try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            catch (_: Exception) { null }
        } ?: "Belum ada game dipilih"
        val quickBoostCard = premiumCard()
        quickBoostCard.addView(sectionCaption("01  /  QUICK BOOST CENTER"))
        quickBoostCard.addView(label("READY FOR YOUR NEXT MATCH", 19f, Color.WHITE, true))
        val screenRefreshRate = try { windowManager.defaultDisplay.refreshRate.toInt().coerceAtLeast(1) } catch (_: Exception) { 0 }
        val heroInfo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(8))
        }
        val gameIcon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(Color.rgb(17, 47, 64))
                setStroke(dp(1), Color.rgb(0, 150, 185))
            }
            val icon = selectedPackage?.let { pkg ->
                try { packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }
            }
            if (icon != null) setImageDrawable(icon) else setImageResource(android.R.drawable.sym_def_app_icon)
        }
        heroInfo.addView(gameIcon, LinearLayout.LayoutParams(dp(54), dp(54)).apply {
            marginEnd = dp(12)
        })
        val gameDetails = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gameDetails.addView(label("GAME TERPILIH", 10f, cyan, true))
        gameDetails.addView(label(selectedGameName, 15f, Color.WHITE, true))
        gameDetails.addView(label("Siap dioptimalkan", 10f, Color.LTGRAY))
        heroInfo.addView(gameDetails, LinearLayout.LayoutParams(0, -2, 1f))
        val refreshCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(Color.rgb(7, 31, 45))
                setStroke(dp(1), Color.rgb(0, 123, 157))
            }
        }
        refreshCard.addView(label(if (screenRefreshRate > 0) "${screenRefreshRate} Hz" else "N/A",
            20f, cyan, true).apply { gravity = Gravity.CENTER })
        refreshCard.addView(label("REFRESH LAYAR", 9f, Color.LTGRAY, true).apply { gravity = Gravity.CENTER })
        heroInfo.addView(refreshCard, LinearLayout.LayoutParams(dp(112), dp(62)))
        quickBoostCard.addView(heroInfo)
        quickBoostCard.addView(label("Refresh rate adalah potensi tampilan layar, bukan FPS aktual game.", 10f, Color.LTGRAY))
        quickBoostCard.addView(button("PILIH / GANTI GAME") { showGameLibrary() })
        quickBoostCard.addView(button("⚡  BOOST & OPEN GAME") { optimizeAndLaunch() }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(cyan)
                setStroke(dp(1), Color.WHITE)
            }
            setTextColor(Color.rgb(3, 15, 24))
            textSize = 15f
            minHeight = dp(52)
        })
        content.addView(quickBoostCard, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
        val memoryInfo = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryTemperature = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batteryTemperatureText = if (batteryTemperature >= 0) {
            String.format(Locale.ROOT, "%.1f °C", batteryTemperature / 10f)
        } else {
            "Unavailable"
        }
        val batteryLevel = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batteryScale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (batteryLevel >= 0 && batteryScale > 0) (batteryLevel * 100 / batteryScale).coerceIn(0, 100) else null
        val ramUsedPercent = if (totalRamMb > 0) (((totalRamMb - availableRamMb) * 100L) / totalRamMb).toInt().coerceIn(0, 100) else 0
        val stats = premiumCard().apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        stats.addView(CircularGaugeView(this, "CPU", null, "N/A"),
            LinearLayout.LayoutParams(0, dp(126), 1f))
        stats.addView(CircularGaugeView(this, "RAM", ramUsedPercent, "$ramUsedPercent%"),
            LinearLayout.LayoutParams(0, dp(126), 1f))
        stats.addView(CircularGaugeView(this, "BATTERY", batteryPercent, batteryPercent?.let { "$it%" } ?: "N/A"),
            LinearLayout.LayoutParams(0, dp(126), 1f))
        content.addView(sectionCaption("02  /  DEVICE STATUS"))
        content.addView(stats, LinearLayout.LayoutParams(-1, dp(142)).apply { bottomMargin = dp(10) })
        content.addView(sectionCaption("03  /  LIVE PERFORMANCE"))
        content.addView(FpsGraphView(this), LinearLayout.LayoutParams(-1, dp(260)))
        content.addView(label("RAM tersedia: $availableRamMb / $totalRamMb MB • Suhu baterai: $batteryTemperatureText", 11f, Color.LTGRAY))
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val powerModeText = if (powerManager.isPowerSaveMode) "Hemat daya AKTIF" else "Hemat daya nonaktif"
        val thermalStatusText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Sedikit meningkat"
                PowerManager.THERMAL_STATUS_MODERATE -> "Sedang"
                PowerManager.THERMAL_STATUS_SEVERE -> "Panas tinggi"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Kritis"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Darurat"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Menuju shutdown"
                else -> "Tidak diketahui"
            }
        } else {
            "Tidak didukung Android versi ini"
        }
        val readinessText = buildString {
            append("STATUS PERANGKAT • $thermalStatusText • $powerModeText")
            if (memoryInfo.lowMemory) append("\nPeringatan: Android melaporkan kondisi RAM rendah.")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                append("\nPeringatan: perangkat panas. Dinginkan sebelum bermain.")
            }
        }
        content.addView(label(readinessText, 12f, if (memoryInfo.lowMemory ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)) 0xFFFFB74D.toInt() else cyan, true))
        content.addView(label(
            "RAM, suhu baterai, status termal, dan mode hemat daya dibaca dari Android saat dashboard dibuka. FPS/CPU/GPU real-time tidak tersedia secara universal untuk aplikasi biasa.",
            11f, Color.LTGRAY
        ))
        content.addView(button("REFRESH SYSTEM METRICS") { verifyUserAccess { showDashboard() } })
        content.addView(label("GAME LIBRARY", 17f, Color.WHITE, true))
        content.addView(button("OPEN GAME LIBRARY") { showGameLibrary() })
        val dashboardScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content)
        }
        root.addView(dashboardScroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
    }


    private fun createSectionPage(title: String, subtitle: String): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bg)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(panel)
        }
        nav.addView(label("N", 34f, cyan, true))
        nav.addView(label("NOVA\nFPS BOOSTER", 15f, Color.WHITE, true))
        addNavButton(nav, "OVERVIEW") { showDashboard() }
        addNavButton(nav, "GAME LIBRARY") { showGameLibrary() }
        addNavButton(nav, "MONITOR") { showMonitorPage() }
        if (BuildConfig.DEV_EDITION) addNavButton(nav, "KEY CENTER") { showDeveloper() }
        root.addView(nav, LinearLayout.LayoutParams(dp(190), -1))
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(12), dp(12))
            addView(label(title, 22f, cyan, true))
            addView(label(subtitle, 12f, Color.LTGRAY))
        }
        root.addView(body, LinearLayout.LayoutParams(0, -1, 1f))
        setContentView(root)
        return body
    }

    private fun showGameLibrary() {
        val body = createSectionPage("GAME LIBRARY", "Pilih game yang terpasang di perangkat.")
        val search = EditText(this).apply {
            hint = "Cari nama game atau aplikasi"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setText(gameSearchQuery)
        }
        body.addView(search)
        gameList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroller = ScrollView(this)
        scroller.addView(gameList)
        body.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        status = label("Pilih game dari daftar.", 12f, cyan)
        body.addView(status)
        body.addView(button("BOOST & OPEN SELECTED GAME") { optimizeAndLaunch() })
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                gameSearchQuery = s?.toString().orEmpty()
                loadGames()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        loadGames()
    }

    private fun showOptimizerPage() {
        val body = createSectionPage("SMART OPTIMIZER", "Periksa kondisi sistem lalu buka game pilihan.")
        val chosen = selectedPackage?.let { pkg ->
            try { packageManager.getApplicationInfo(pkg, 0) } catch (_: Exception) { null }
        }
        val selectedName = chosen?.let { packageManager.getApplicationLabel(it).toString() } ?: "Belum ada game dipilih"
        body.addView(label("GAME TERPILIH", 14f, cyan, true))
        body.addView(label(selectedName, 18f, Color.WHITE, true))
        status = label("Pilih game terlebih dahulu bila belum ada pilihan.", 12f, cyan)
        body.addView(status)
        body.addView(button("PILIH / GANTI GAME") { showGameLibrary() })
        body.addView(button("BOOST & LAUNCH GAME") { optimizeAndLaunch() })
        body.addView(label("NOVA memeriksa RAM, suhu baterai, status termal, dan mode hemat daya. Android tetap mengatur CPU/GPU.", 12f, Color.LTGRAY))
    }

    private fun showMonitorPage() {
        val body = createSectionPage("SYSTEM MONITOR", "Informasi perangkat yang dapat dibaca Android.")
        val memory = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        val totalRamMb = memory.totalMem / (1024L * 1024L)
        val availableRamMb = memory.availMem / (1024L * 1024L)
        val usedRamPercent = if (totalRamMb > 0L) {
            (((totalRamMb - availableRamMb) * 100L) / totalRamMb).toInt().coerceIn(0, 100)
        } else 0

        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempText = if (temp >= 0) String.format(Locale.ROOT, "%.1f °C", temp / 10f) else "Tidak tersedia"
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) {
            (level * 100 / scale).coerceIn(0, 100)
        } else null

        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val thermalText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Sedikit meningkat"
                PowerManager.THERMAL_STATUS_MODERATE -> "Sedang"
                PowerManager.THERMAL_STATUS_SEVERE -> "Panas tinggi"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Kritis"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Darurat"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Menuju shutdown"
                else -> "Tidak diketahui"
            }
        } else "Tidak didukung Android versi ini"

        body.addView(label("CPU  •  Data real-time tidak tersedia secara universal", 15f, Color.WHITE, true))
        body.addView(label("GPU  •  Data real-time tidak tersedia secara universal", 15f, Color.WHITE, true))
        body.addView(label("RAM terpakai  •  ${usedRamPercent}% (${totalRamMb - availableRamMb} MB)", 15f, cyan, true))
        body.addView(label("RAM tersedia  •  $availableRamMb / $totalRamMb MB", 15f, cyan, true))
        body.addView(label("Baterai  •  ${batteryPercent?.let { "$it%" } ?: "Tidak tersedia"}", 15f, cyan, true))
        body.addView(label("Suhu baterai  •  $tempText", 15f, cyan, true))
        body.addView(label("Status termal  •  $thermalText", 15f, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) 0xFFFFB74D.toInt() else cyan, true))
        body.addView(label("Hemat daya  •  ${if (powerManager.isPowerSaveMode) "Aktif" else "Tidak aktif"}", 15f, Color.WHITE, true))
        body.addView(label("FPS  •  Belum diukur; Android tidak menyediakan data FPS semua game untuk aplikasi biasa.", 13f, Color.LTGRAY))
        body.addView(button("REFRESH") { showMonitorPage() })
    }

    private fun loadGames() {
        gameList.removeAllViews()
        val launchable = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != packageName && packageManager.getLaunchIntentForPackage(it.packageName) != null }
            .sortedBy { packageManager.getApplicationLabel(it).toString().lowercase() }
        val detectedGames = launchable.filter { it.category == ApplicationInfo.CATEGORY_GAME }
        val gameCandidates = if (detectedGames.isNotEmpty()) detectedGames else launchable
        val filteredApps = gameCandidates.filter { app ->
            val appName = packageManager.getApplicationLabel(app).toString()
            appName.contains(gameSearchQuery, ignoreCase = true) ||
                app.packageName.contains(gameSearchQuery, ignoreCase = true)
        }
        val displayedApps = filteredApps.take(80)
        gameList.addView(label(
            if (detectedGames.isNotEmpty()) "DETECTED GAMES • ${filteredApps.size}" else "AVAILABLE APPS • ${filteredApps.size}",
            11f, cyan, true
        ))
        if (displayedApps.isEmpty()) gameList.addView(label("No launchable apps found.", 14f))
        displayedApps.forEach { app ->
            val name = packageManager.getApplicationLabel(app).toString()
            val isGame = app.category == ApplicationInfo.CATEGORY_GAME
            val title = (if (selectedPackage == app.packageName) "✓  " else "") +
                name + if (isGame) "  • GAME" else "  • APP"
            gameList.addView(button(title) {
                selectedPackage = app.packageName
                status.text = "Selected: $name"
                loadGames()
            })
        }
    }

    private fun optimizeAndLaunch() {
        verifyUserAccess { performOptimizeAndLaunch() }
    }

    private fun performOptimizeAndLaunch() {
        val pkg = selectedPackage
        if (pkg == null) {
            if (::status.isInitialized) status.text = "Pilih game terlebih dahulu."
            showGameLibrary()
            return
        }

        val selectedAppInfo = try {
            packageManager.getApplicationInfo(pkg, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            selectedPackage = null
            if (::status.isInitialized) status.text = "Game tidak lagi terpasang. Pilih game lain."
            showGameLibrary()
            return
        }
        val appName = packageManager.getApplicationLabel(selectedAppInfo).toString()
        val memoryInfo = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val powerSaveEnabled = powerManager.isPowerSaveMode

        val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryTemperature = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batteryTemperatureText = if (batteryTemperature >= 0) {
            String.format(Locale.ROOT, "%.1f °C", batteryTemperature / 10f)
        } else {
            "Tidak tersedia"
        }

        val thermalText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Sedikit meningkat"
                PowerManager.THERMAL_STATUS_MODERATE -> "Sedang"
                PowerManager.THERMAL_STATUS_SEVERE -> "Panas tinggi"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Kritis"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "Darurat"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Perangkat menuju shutdown"
                else -> "Tidak diketahui"
            }
        } else {
            "Tidak didukung Android versi ini"
        }

        val warnings = mutableListOf<String>()
        if (memoryInfo.lowMemory) warnings.add("RAM sistem sedang rendah.")
        if (powerSaveEnabled) warnings.add("Mode hemat daya aktif; performa dapat dibatasi perangkat.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            warnings.add("Suhu perangkat tinggi. Pertimbangkan mendinginkan perangkat sebelum bermain.")
        }

        val message = buildString {
            append("Game: $appName\n")
            append("RAM tersedia: $availableRamMb MB dari $totalRamMb MB\n")
            append("Suhu baterai: $batteryTemperatureText\n")
            append("Status termal Android: $thermalText\n")
            append("Hemat daya: ")
            append(if (powerSaveEnabled) "Aktif" else "Tidak aktif")
            if (warnings.isNotEmpty()) {
                append("\n\nPERHATIAN\n")
                warnings.forEach { append("• $it\n") }
            }
            append("\nNOVA telah memeriksa kondisi sistem. Android tetap mengatur CPU/GPU; aplikasi ini tidak memaksa FPS, clock, atau menghentikan aplikasi lain.")
        }

        val summary = buildString {
            append("NOVA Smart Booster selesai memeriksa kondisi HP. RAM tersedia: ${availableRamMb} MB. Suhu baterai: ${batteryTemperatureText}. Status termal: ${thermalText}.")
            if (warnings.isNotEmpty()) append(" Perhatian: " + warnings.joinToString(" "))
            append(" Android tetap mengatur CPU/GPU; NOVA tidak memaksa FPS atau menghentikan aplikasi lain.")
        }
        Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (::status.isInitialized) status.text = "Smart check selesai. Membuka $appName."
            startActivity(launch)
        } else {
            if (::status.isInitialized) status.text = "Game ini tidak dapat dibuka."
        }
    }

    private data class DnsProvider(val name: String, val hostname: String, val endpoint: String)

    private fun runDnsAutoSelection() {
        val providers = listOf(
            DnsProvider("Cloudflare", "one.one.one.one", "https://cloudflare-dns.com/dns-query"),
            DnsProvider("Google", "dns.google", "https://dns.google/dns-query"),
            DnsProvider("Quad9", "dns.quad9.net", "https://dns.quad9.net/dns-query")
        )
        val progress = AlertDialog.Builder(this)
            .setTitle("NOVA DNS TUNER")
            .setMessage("Menguji Cloudflare, Google, dan Quad9 melalui DNS-over-HTTPS. Mohon tunggu…")
            .setCancelable(false)
            .create()
        progress.show()
        Thread {
            val results = providers.mapNotNull { provider ->
                val samples = mutableListOf<Long>()
                repeat(2) {
                    val elapsed = probeDnsOverHttps(provider)
                    if (elapsed >= 0L) samples.add(elapsed)
                }
                if (samples.isEmpty()) null
                else provider to (samples.average().toLong())
            }.sortedBy { it.second }

            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    progress.dismiss()
                    return@runOnUiThread
                }
                progress.dismiss()
                if (results.isEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("DNS TIDAK DAPAT DIUJI")
                        .setMessage("Tidak ada resolver yang berhasil merespons. Periksa internet, lalu coba lagi. NOVA belum mengubah pengaturan DNS perangkat.")
                        .setPositiveButton("COBA LAGI") { _, _ -> runDnsAutoSelection() }
                        .setNegativeButton("TUTUP", null)
                        .show()
                    return@runOnUiThread
                }
                val best = results.first()
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Private DNS hostname", best.first.hostname))
                Toast.makeText(
                    this,
                    "DNS tercepat: ${best.first.name} • ${best.second} ms. Hostname disalin; konfirmasi penerapan di pengaturan Android.",
                    Toast.LENGTH_LONG
                ).show()
                openPrivateDnsSettings()
            }
        }.start()
    }

    // Returns elapsed milliseconds, or -1 when the resolver fails or returns an invalid DNS answer.
    private fun probeDnsOverHttps(provider: DnsProvider): Long {
        var connection: HttpURLConnection? = null
        return try {
            val query = buildDnsAQuery("example.com")
            val encoded = Base64.encodeToString(query, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val started = System.nanoTime()
            connection = (URL(provider.endpoint + "?dns=" + encoded).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4500
                readTimeout = 4500
                useCaches = false
                setRequestProperty("Accept", "application/dns-message")
                setRequestProperty("User-Agent", "NOVA-FPS-BOOSTER")
            }
            val code = connection.responseCode
            if (code !in 200..299) return -1L
            val response = connection.inputStream.use { it.readBytes() }
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            if (response.size < 12) return -1L
            val responseId = ((response[0].toInt() and 0xff) shl 8) or (response[1].toInt() and 0xff)
            val responseFlags = response[3].toInt() and 0xff
            val answerCount = ((response[6].toInt() and 0xff) shl 8) or (response[7].toInt() and 0xff)
            val expectedId = ((query[0].toInt() and 0xff) shl 8) or (query[1].toInt() and 0xff)
            if (responseId != expectedId || (responseFlags and 0x0f) != 0 || answerCount < 1) -1L else elapsed
        } catch (_: Exception) {
            -1L
        } finally {
            connection?.disconnect()
        }
    }

    private fun buildDnsAQuery(hostname: String): ByteArray {
        val id = java.security.SecureRandom().nextInt(65536)
        val output = java.io.ByteArrayOutputStream()
        output.write((id shr 8) and 0xff)
        output.write(id and 0xff)
        output.write(0x01) // recursion desired
        output.write(0x00)
        output.write(0x00); output.write(0x01) // one question
        output.write(0x00); output.write(0x00) // answer count
        output.write(0x00); output.write(0x00) // authority count
        output.write(0x00); output.write(0x00) // additional count
        hostname.split(".").forEach { part ->
            val bytes = part.toByteArray(Charsets.US_ASCII)
            output.write(bytes.size)
            output.write(bytes)
        }
        output.write(0x00)
        output.write(0x00); output.write(0x01) // A record
        output.write(0x00); output.write(0x01) // IN class
        return output.toByteArray()
    }

    private fun showDnsChoices() = runDnsAutoSelection()

    private fun testCurrentDns() = runDnsAutoSelection()

    private fun openPrivateDnsSettings() {
        try {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Pengaturan Android tidak tersedia pada perangkat ini.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showDeveloper() {
        // Always require a fresh key check when entering the special-access gate.
        developerUnlocked = false
        licenseClient.adminSignOut()
        if (!BuildConfig.DEV_EDITION) {
            showDashboard()
            return
        }
        val input = EditText(this).apply {
            hint = "Developer access key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("NOVA DEVELOPER", 25f, Color.WHITE, true))
            addView(label("CONTROL CENTER  /  SECURE ACCESS", 11f, cyan, true))
            addView(label("LANGKAH 1 DARI 2  •  VERIFIKASI KUNCI DEVELOPER", 13f, Color.WHITE, true))
            addView(label("Tahap 1: masukkan Developer access key. Tahap 2: masuk dengan email dan password akun Supabase yang sudah didaftarkan sebagai admin aktif.", 12f, Color.LTGRAY))
            addView(input)
            addView(button("VERIFY DEVELOPER KEY  →") {
                val enteredKey = input.text.toString().trim()
                if (enteredKey.isBlank()) {
                    Toast.makeText(this@MainActivity, "Masukkan Developer access key.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Memverifikasi Developer access ke server…", Toast.LENGTH_SHORT).show()
                    licenseClient.verifyDeveloper(enteredKey) { valid, reason ->
                        if (valid && BuildConfig.DEV_EDITION) {
                            developerUnlocked = true
                            showKeyCenter()
                        } else {
                            val message = when (reason) {
                                "server_not_configured" -> "Secret NOVA_DEVELOPER_ACCESS_KEY belum dipasang di Supabase Edge Functions."
                                "network_error" -> "Tidak dapat terhubung ke server. Periksa internet dan URL Supabase."
                                "server_error" -> "Fungsi verifikasi Developer mengalami kesalahan di server."
                                else -> "Developer access key tidak cocok."
                            }
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            })
            addView(button("SUPPORT LICENSE LOGIN") {
                developerUnlocked = false
                showLicenseActivation("SUPPORT")
            })
            addView(button("BACK") { showDashboard() })
        }
        setContentView(root)
    }

    private fun activateSupportAccess() {
        showLicenseActivation("SUPPORT")
    }

    private fun showSupportCenter() {
        verifySupportAccess { renderSupportCenter() }
    }

    private fun renderSupportCenter() {
        val expiry = getSharedPreferences("nova_license_session", MODE_PRIVATE)
            .getString("expires_at", "Diperiksa oleh server") ?: "Diperiksa oleh server"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("NOVA • SUPPORT ACCESS", 22f, cyan, true))
            addView(label("Status: SERVER VERIFIED", 16f, Color.GREEN, true))
            addView(label("Masa akses Support: 3 bulan kalender sejak aktivasi pertama.", 14f))
            addView(label("Waktu berakhir (server): $expiry", 12f, cyan, true))
            addView(button("ADVANCED OPTIMIZER") { showSupportOptimizer() })
            addView(button("GRAPHICS UNLOCK CENTER") { showGraphicsLab() })
            addView(label("Preset adalah rekomendasi; Android tidak mengizinkan aplikasi biasa memaksa FPS atau mengubah render grafis game lain.", 12f, Color.LTGRAY))
            addView(button("LOG OUT SUPPORT") {
                licenseClient.clear()
                showDashboard()
            })
            addView(button("BACK TO DASHBOARD") { showDashboard() })
        }
        setContentView(root)
    }

    private fun showSupportOptimizer() {
        verifySupportAccess { renderSupportOptimizer() }
    }

    private fun renderSupportOptimizer() {
        val prefs = getSharedPreferences("nova_support_access", MODE_PRIVATE)
        val selected = prefs.getString("optimizer_profile", "SMART") ?: "SMART"
        val descriptions = mapOf(
            "SMART" to "Profil seimbang untuk penggunaan harian dan pengelolaan aplikasi.",
            "PERFORMANCE" to "Prioritaskan game, tutup aktivitas yang tidak diperlukan secara manual, dan gunakan mode performa bawaan perangkat bila tersedia.",
            "EXTREME" to "Profil rekomendasi agresif. Perhatikan suhu dan konsumsi baterai; tidak memaksa clock CPU/GPU."
        )
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("SUPPORT • ADVANCED OPTIMIZER", 22f, cyan, true))
            addView(label("Pilih profil optimasi", 15f, Color.WHITE, true))
        }
        listOf("SMART", "PERFORMANCE", "EXTREME").forEach { profile ->
            root.addView(button(if (selected == profile) "✓ $profile" else profile) {
                prefs.edit().putString("optimizer_profile", profile).apply()
                showSupportOptimizer()
            })
        }
        root.addView(label(descriptions[selected] ?: descriptions["SMART"]!!, 14f, Color.LTGRAY))
        root.addView(label("Status: profil tersimpan. Tindakan sistem yang tidak diizinkan Android tidak akan dijalankan.", 12f, cyan))
        root.addView(button("BACK") { showSupportCenter() })
        setContentView(root)
    }

    private fun showGraphicsLab() {
        verifySupportAccess { renderGraphicsLab() }
    }

    private fun renderGraphicsLab() {
        val prefs = getSharedPreferences("nova_support_access", MODE_PRIVATE)
        val selected = prefs.getString("graphics_profile", "STANDARD") ?: "STANDARD"
        val profiles = listOf("STANDARD", "VIVID", "HD", "ULTRA")
        val details = mapOf(
            "STANDARD" to "Tampilan standar dan kompatibilitas paling luas.",
            "VIVID" to "Rekomendasi warna lebih hidup. Hasil bergantung pada pengaturan layar/game.",
            "HD" to "Preset rekomendasi resolusi dan kualitas tekstur tinggi jika tersedia di dalam game.",
            "ULTRA" to "Preset rekomendasi kualitas tertinggi jika didukung game dan perangkat. Dapat meningkatkan panas dan konsumsi baterai."
        )
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("SUPPORT • GRAPHICS UNLOCK CENTER", 22f, cyan, true))
            addView(label("Pilih preset grafis", 15f, Color.WHITE, true))
        }
        profiles.forEach { profile ->
            root.addView(button(if (selected == profile) "✓ $profile" else profile) {
                prefs.edit().putString("graphics_profile", profile).apply()
                showGraphicsLab()
            })
        }
        root.addView(label(details[selected] ?: details["STANDARD"]!!, 14f, Color.LTGRAY))
        root.addView(label("Preset ini menyimpan pilihan dan panduan. Aplikasi tidak dapat membuka opsi grafis tersembunyi atau memaksa game lain berjalan pada HD/Ultra tanpa dukungan resmi game/GPU.", 12f, Color.LTGRAY))
        root.addView(button("BACK") { showSupportCenter() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun showKeyCenter() {
        if (!BuildConfig.DEV_EDITION || !developerUnlocked) {
            showDashboard()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("NOVA KEY CENTER", 24f, Color.WHITE, true))
            addView(label("SECURE ADMIN LOGIN  /  STEP 02", 11f, cyan, true))
            addView(label("Gunakan email dan password akun Supabase Auth. Akun juga harus terdaftar sebagai admin aktif di tabel nova_admins dan secret server harus lengkap.", 12f, Color.LTGRAY))
        }
        val email = EditText(this).apply {
            hint = "Email admin Supabase"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val password = EditText(this).apply {
            hint = "Password admin"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(email)
        root.addView(password)
        root.addView(button("SIGN IN TO KEY CENTER") {
            val e = email.text.toString().trim()
            val pw = password.text.toString()
            if (e.isBlank() || pw.isBlank()) {
                Toast.makeText(this, "Isi email dan password admin.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Memeriksa akun admin…", Toast.LENGTH_SHORT).show()
                licenseClient.adminSignIn(e, pw) { login ->
                    if (!login.ok) {
                        val message = when (login.reason) {
                            "server_not_configured" -> "Konfigurasi Supabase belum dipasang."
                            "network_error" -> "Tidak dapat terhubung ke server."
                            "invalid_login" -> "Email atau password Supabase salah."
                            else -> "Login gagal: " + login.reason
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    } else {
                        licenseClient.adminListLicenses { check ->
                            if (check.ok) showKeyCenterDashboard(check.data)
                            else {
                                licenseClient.adminSignOut()
                                val message = when (check.reason) {
                                    "unauthorized" -> "Akun benar, tetapi belum terdaftar sebagai admin aktif di nova_admins."
                                    "server_not_configured" -> "Secret SUPABASE_URL, SUPABASE_ANON_KEY, atau SUPABASE_SERVICE_ROLE_KEY belum lengkap di Edge Functions."
                                    "network_error" -> "Server admin tidak dapat dijangkau."
                                    "admin_check_failed" -> "Pemeriksaan tabel nova_admins gagal. Pastikan migrasi admin sudah dijalankan."
                                    else -> "Pemeriksaan izin admin gagal: " + check.reason
                                }
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
        })
        root.addView(button("BACK") { showDashboard() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun showKeyCenterDashboard(initialData: org.json.JSONObject?) {
        if (!BuildConfig.DEV_EDITION || !developerUnlocked) {
            licenseClient.adminSignOut()
            showDashboard()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("DEVELOPER • LICENSE KEY CENTER", 22f, cyan, true))
            addView(label("Key dibuat di server. Masa aktif dimulai saat aktivasi pertama.", 13f, Color.LTGRAY))
            addView(label("JENIS LISENSI", 14f, cyan, true))
        }
        listOf("USER", "SUPPORT").forEach { tier ->
            root.addView(button(if (selectedLicenseTier == tier) "✓ $tier" else tier) {
                selectedLicenseTier = tier
                showKeyCenterDashboard(null)
            })
        }
        root.addView(label(
            if (selectedLicenseTier == "SUPPORT") "SUPPORT • 3 bulan kalender • pilih batas perangkat"
            else "USER • pilih masa aktif • pilih batas perangkat",
            13f, Color.LTGRAY
        ))
        if (selectedLicenseTier == "USER") {
            listOf("1 DAY", "7 DAYS", "1 MONTH", "1 YEAR").forEach { duration ->
                root.addView(button(if (selectedDuration == duration) "✓ $duration" else duration) {
                    selectedDuration = duration
                    showKeyCenterDashboard(null)
                })
            }
        }
        val limitInput = EditText(this).apply {
            hint = "Batas perangkat (1–100)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(deviceLimit.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(limitInput)
        root.addView(label("DAFTAR LISENSI TERBARU", 15f, cyan, true))
        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer)
        root.addView(button("GENERATE $selectedLicenseTier LICENSE") {
            deviceLimit = limitInput.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: 1
            val days = when (selectedDuration) {
                "1 DAY" -> 1
                "1 MONTH" -> 30
                "1 YEAR" -> 365
                else -> 7
            }
            Toast.makeText(this, "Membuat lisensi di server…", Toast.LENGTH_SHORT).show()
            licenseClient.adminCreateLicense(selectedLicenseTier, days, deviceLimit) { result ->
                if (result.ok) {
                    val key = result.data?.optString("licenseKey").orEmpty()
                    AlertDialog.Builder(this)
                        .setTitle("LISENSI BERHASIL DIBUAT")
                        .setMessage("Tier: $selectedLicenseTier\nMasa aktif: " +
                            (if (selectedLicenseTier == "SUPPORT") "3 bulan kalender" else "$days hari") +
                            "\nBatas perangkat: $deviceLimit\n\nSimpan key ini sekarang. Key lengkap hanya ditampilkan sekali:\n\n$key")
                        .setPositiveButton("SALIN KEY") { _, _ ->
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("NOVA license key", key))
                            Toast.makeText(this, "Key disalin.", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("TUTUP", null).show()
                    refreshKeyList(listContainer)
                } else {
                    Toast.makeText(this, "Gagal membuat lisensi: ${result.reason}", Toast.LENGTH_LONG).show()
                }
            }
        })
        val revokeInput = EditText(this).apply {
            hint = "Masukkan key lengkap untuk dicabut"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(revokeInput)
        root.addView(button("REVOKE LICENSE") {
            val key = revokeInput.text.toString().trim()
            if (key.isBlank()) {
                Toast.makeText(this, "Masukkan key yang ingin dicabut.", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this).setTitle("CABUT LISENSI?")
                    .setMessage("Lisensi ini tidak akan bisa digunakan lagi setelah server memproses pencabutan.")
                    .setNegativeButton("BATAL", null)
                    .setPositiveButton("CABUT") { _, _ ->
                        licenseClient.adminRevokeLicense(key) { result ->
                            Toast.makeText(this, if (result.ok) "Lisensi berhasil dicabut." else "Gagal mencabut: ${result.reason}", Toast.LENGTH_LONG).show()
                            if (result.ok) {
                                revokeInput.setText("")
                                refreshKeyList(listContainer)
                            }
                        }
                    }.show()
            }
        })
        root.addView(button("REFRESH LICENSE LIST") { refreshKeyList(listContainer) })
        root.addView(button("ADMIN LOG OUT") {
            licenseClient.adminSignOut()
            developerUnlocked = false
            showDashboard()
        })
        root.addView(button("BACK TO DASHBOARD") {
            licenseClient.adminSignOut()
            developerUnlocked = false
            showDashboard()
        })
        setContentView(ScrollView(this).apply { addView(root) })
        if (initialData != null) renderLicenseList(initialData, listContainer)
        else refreshKeyList(listContainer)
    }

    private fun refreshKeyList(container: LinearLayout) {
        licenseClient.adminListLicenses { result ->
            if (result.ok) renderLicenseList(result.data, container)
            else {
                container.removeAllViews()
                container.addView(label("Tidak dapat memuat daftar lisensi: ${result.reason}", 12f, 0xFFFFB74D.toInt()))
            }
        }
    }

    private fun renderLicenseList(data: org.json.JSONObject?, container: LinearLayout) {
        container.removeAllViews()
        val items = data?.optJSONArray("licenses")
        if (items == null || items.length() == 0) {
            container.addView(label("Belum ada lisensi.", 12f, Color.LTGRAY))
            return
        }
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val expiry = item.optString("expiresAt", "Belum diaktifkan")
            val details = "Tier: ${item.optString("tier")} • Status: ${item.optString("status")}\n" +
                "Hint: ${item.optString("keyHint")} • Perangkat: ${item.optInt("deviceCount")}/${item.optInt("deviceLimit")}\n" +
                "Aktivasi: ${item.optString("activatedAt", "Belum")} • Kedaluwarsa: $expiry"
            container.addView(label(details, 12f, Color.LTGRAY))
        }
    }

    private fun createRandomKey(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val bytes = ByteArray(20)
        random.nextBytes(bytes)
        return bytes.map { alphabet[(it.toInt() and 0xff) % alphabet.length] }
            .joinToString("").chunked(5).joinToString("-")
    }
}
