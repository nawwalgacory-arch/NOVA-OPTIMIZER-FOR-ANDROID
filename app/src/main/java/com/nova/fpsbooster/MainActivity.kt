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
import android.os.StatFs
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
import java.io.RandomAccessFile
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
import rikka.shizuku.Shizuku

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
    private var settingsPageVisible = false
    private var homeCpuGauge: CircularGaugeView? = null
    private var homeGpuGauge: CircularGaugeView? = null
    private var homeFpsValue: TextView? = null
    private val homeMetricHandler = Handler(Looper.getMainLooper())
    private val homeMetricBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val homeMetricRefresh = object : Runnable {
        override fun run() {
            if (!dashboardVisible || isFinishing) return
            if (homeMetricBusy.compareAndSet(false, true)) {
                Thread {
                    val cpu = readCpuUsagePercent()
                    val gpu = readGpuUsagePercent()
                    val fps = selectedPackage?.let { readGameFpsForDashboard(it) }
                    homeMetricHandler.post {
                        if (dashboardVisible) {
                            homeCpuGauge?.setSample(cpu)
                            homeGpuGauge?.setSample(gpu)
                            homeFpsValue?.text = fps?.let { "$it FPS" } ?: "MENUNGGU GAME / SUMBER FPS"
                        }
                        homeMetricBusy.set(false)
                    }
                }.start()
            }
            homeMetricHandler.postDelayed(this, 2500L)
        }
    }
    private val shizukuPermissionRequestCode = 7302
    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == shizukuPermissionRequestCode) {
            Toast.makeText(
                this,
                if (grantResult == PackageManager.PERMISSION_GRANTED) "Akses Shizuku diberikan." else "Izin Shizuku ditolak.",
                Toast.LENGTH_LONG
            ).show()
            if (settingsPageVisible) showSettingsPage()
        }
    }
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

        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        licenseClient = LicenseClient(this)
        if (intent?.getBooleanExtra(EXTRA_OPEN_CLEANER, false) == true) showCleanerPage() else showDashboard()
    }

    override fun onResume() {
        super.onResume()
        sessionHandler.removeCallbacks(sessionCheck)
        if (settingsPageVisible) showSettingsPage()
    }

    override fun onPause() {
        sessionHandler.removeCallbacks(sessionCheck)
        super.onPause()
    }

    private fun validateSavedLicense() {
        // DEV builds are standalone and must never be redirected to USER/SUPPORT activation.
        if (BuildConfig.DEV_EDITION) return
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
        // Semua edisi kini menggunakan akses terbuka tanpa License Key.
        onValid()
    }

    private fun verifySupportAccess(onValid: () -> Unit) {
        // GRAPHICS dan ADVANCED OPTIMIZE terbuka untuk semua pengguna.
        onValid()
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

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        super.onDestroy()
    }

    private fun shizukuIsOn(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }

    private fun shizukuStatusText(): String = try {
        when {
            !Shizuku.pingBinder() -> "SHIZUKU OFF"
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> "SHIZUKU ON"
            else -> "IZIN DIPERLUKAN"
        }
    } catch (_: Exception) {
        "SHIZUKU OFF"
    }

    private fun openShizukuAccess() {
        val managerIntent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (managerIntent == null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/")))
            } catch (_: Exception) {
                Toast.makeText(this, "Instal Shizuku dari situs resminya terlebih dahulu.", Toast.LENGTH_LONG).show()
            }
            return
        }
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Jalankan layanan Shizuku terlebih dahulu, lalu kembali ke NOVA.", Toast.LENGTH_LONG).show()
            startActivity(managerIntent)
            return
        }
        if (shizukuIsOn()) {
            Toast.makeText(this, "SHIZUKU ON — akses NOVA sudah aktif.", Toast.LENGTH_SHORT).show()
            showSettingsPage()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("IZIN SHIZUKU")
            .setMessage("Izinkan NOVA FPS BOOSTER menggunakan Shizuku untuk diagnostik FPS yang didukung perangkat. NOVA tidak akan mengubah pengaturan sistem tanpa tindakan yang sesuai.")
            .setNegativeButton("BATAL", null)
            .setPositiveButton("IZINKAN") { _, _ ->
                try {
                    Shizuku.requestPermission(shizukuPermissionRequestCode)
                } catch (_: Exception) {
                    Toast.makeText(this, "Gagal meminta izin. Pastikan layanan Shizuku masih aktif.", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class CircularGaugeView(
        context: Context,
        private val caption: String,
        private var percent: Int?,
        private var valueText: String
    ) : View(context) {
        fun setSample(value: Int?) {
            percent = value?.coerceIn(0, 100)
            valueText = value?.let { "$it%" } ?: "N/A"
            invalidate()
        }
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
            val currentPercent = percent
            if (currentPercent != null) {
                canvas.drawArc(bounds, -90f, 3.6f * currentPercent.coerceIn(0, 100), false, arcPaint)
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


    private fun readCpuCounters(): LongArray? = try {
        RandomAccessFile("/proc/stat", "r").use { file ->
            val values = file.readLine().trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (values.size < 4) null else longArrayOf(values.sum(), values[3] + values.getOrElse(4) { 0L })
        }
    } catch (_: Exception) { null }

    private fun readCpuUsagePercent(): Int? {
        val first = readCpuCounters() ?: return null
        return try {
            Thread.sleep(220L)
            val second = readCpuCounters() ?: return null
            val total = second[0] - first[0]
            val idle = second[1] - first[1]
            if (total <= 0L || idle < 0L) null
            else (((total - idle) * 100L) / total).toInt().coerceIn(0, 100)
        } catch (_: Exception) { null }
    }

    private fun readDashboardShell(command: String): String? {
        if (!shizukuIsOn()) return null
        val remote = try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            method.isAccessible = true
            method.invoke(null, arrayOf("sh", "-c", command), null, null)
        } catch (_: Exception) { return null } ?: return null
        return try {
            val input = remote.javaClass.getMethod("getInputStream").invoke(remote) as java.io.InputStream
            val output = input.bufferedReader().use { it.readText() }
            val exit = remote.javaClass.getMethod("waitFor").invoke(remote) as Int
            if (exit == 0) output else null
        } catch (_: Exception) { null }
        finally { try { remote.javaClass.getMethod("destroy").invoke(remote) } catch (_: Exception) { } }
    }

    private fun readGpuUsagePercent(): Int? {
        val command = "if [ -r /sys/class/kgsl/kgsl-3d0/gpubusy ]; then cat /sys/class/kgsl/kgsl-3d0/gpubusy; else for d in /sys/class/devfreq/*gpu* /sys/class/devfreq/*mali*; do if [ -r \"\$d/busy_time\" ] && [ -r \"\$d/total_time\" ]; then cat \"\$d/busy_time\"; cat \"\$d/total_time\"; break; fi; done; fi"
        fun counters(): LongArray? {
            val output = readDashboardShell(command) ?: run {
                // Fallback: some Android vendors expose GPU counters readable by the app UID.
                val paths = listOf("/sys/class/kgsl/kgsl-3d0/gpubusy")
                for (path in paths) {
                    try {
                        val values = java.io.File(path).readText().trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
                        if (values.size >= 2) return longArrayOf(values[values.size - 2], values.last())
                    } catch (_: Exception) { }
                }
                return null
            }
            val values = Regex("\\d+").findAll(output).mapNotNull { it.value.toLongOrNull() }.toList()
            return if (values.size >= 2) longArrayOf(values[values.size - 2], values[values.size - 1]) else null
        }
        val first = counters() ?: return null
        return try {
            Thread.sleep(300L)
            val second = counters() ?: return null
            val busy = second[0] - first[0]
            val total = second[1] - first[1]
            if (busy < 0L || total <= 0L) null else ((busy * 100L) / total).toInt().coerceIn(0, 100)
        } catch (_: Exception) { null }
    }

    private fun readGameFpsForDashboard(packageName: String): Int? {
        if (!shizukuIsOn()) return null
        val layers = readDashboardShell("dumpsys SurfaceFlinger --list")?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it.contains(packageName, ignoreCase = true) }
            ?.take(6)?.toList() ?: return null
        for (layer in layers) {
            val safeLayer = layer.replace("'", "'\\''")
            val output = readDashboardShell("dumpsys SurfaceFlinger --latency '$safeLayer'") ?: continue
            val times = output.lineSequence().mapNotNull { line ->
                line.trim().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.getOrNull(1)?.takeIf { it > 0L }
            }.distinct().toList().takeLast(60)
            if (times.size >= 2) {
                val elapsed = times.last() - times.first()
                if (elapsed > 0L) {
                    val fps = (((times.size - 1) * 1_000_000_000.0) / elapsed).toInt()
                    if (fps in 1..240) return fps
                }
            }
        }
        return null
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
        settingsPageVisible = false
        dashboardVisible = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bg)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(7, 12, 19))
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(7, 12, 19))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(27, 48, 63))
            }
        }
        nav.addView(label("N", 38f, cyan, true).apply { gravity = Gravity.CENTER })
        nav.addView(label("NOVA FPS\nBOOSTER", 14f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        })
        nav.addView(label("GAMING CENTER", 9f, Color.GRAY, true))
        val navItems = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addNavButton(navItems, "🏠  HOME") { showDashboard() }
        addNavButton(navItems, "🎮  MY GAMES") { showGameLibrary() }
        addNavButton(navItems, "🔋  BATTERY") { showBatteryPage() }
        addNavButton(navItems, "📊  FPS MONITOR") { showMonitorPage() }
        addNavButton(navItems, "⚡  OPTIMIZE") { showOptimizerPage() }
        addNavButton(navItems, "🎨  GRAPHICS") { showGraphicsLab() }
        addNavButton(navItems, "🚀  ADVANCED OPTIMIZE") { showSupportOptimizer() }
        addNavButton(navItems, "🧹  NOVA CLEANER") { showCleanerPage() }
        addNavButton(navItems, "⚙️  SETTINGS") { showSettingsPage() }
        val navScroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(navItems)
        }
        nav.addView(navScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        nav.addView(label("FULL ACCESS", 9f, cyan, true).apply { gravity = Gravity.CENTER }) 
        root.addView(nav, LinearLayout.LayoutParams(dp(184), LinearLayout.LayoutParams.MATCH_PARENT))

        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(2), dp(2))
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(8))
        }
        topBar.addView(label("◉  monitor.live", 13f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, -2, 1f))
        topBar.addView(label("● LIVE", 12f, cyan, true).apply { gravity = Gravity.CENTER_VERTICAL })
        main.addView(topBar)
        val separator = View(this).apply { setBackgroundColor(Color.rgb(29, 48, 62)) }
        main.addView(separator, LinearLayout.LayoutParams(-1, dp(1)))

        val selectedGameName = selectedPackage?.let { pkg ->
            try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            catch (_: Exception) { null }
        } ?: "Belum ada game dipilih"
        val welcome = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val welcomeText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        welcomeText.addView(label("Welcome to NOVA FPS BOOSTER", 20f, Color.WHITE, true))
        welcomeText.addView(label("Gaming performance monitor  •  $selectedGameName",
            11f, Color.LTGRAY))
        welcome.addView(welcomeText, LinearLayout.LayoutParams(0, -2, 1f))
        welcome.addView(button("PILIH GAME") { showGameLibrary() })
        welcome.addView(button("⚡ BOOST") { optimizeAndLaunch() }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(cyan)
                setStroke(dp(1), Color.WHITE)
            }
            setTextColor(Color.rgb(3, 15, 24))
        })
        main.addView(welcome)

        val memoryInfo = ActivityManager.MemoryInfo()
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        val ramUsedPercent = if (totalRamMb > 0)
            (((totalRamMb - availableRamMb) * 100L) / totalRamMb).toInt().coerceIn(0, 100) else 0
        val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryLevel = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batteryScale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (batteryLevel >= 0 && batteryScale > 0)
            (batteryLevel * 100 / batteryScale).coerceIn(0, 100) else null
        val batteryTemperature = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batteryTemperatureText = if (batteryTemperature >= 0)
            String.format(Locale.ROOT, "%.1f °C", batteryTemperature / 10f) else "Unavailable"
        val gauges = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun gaugeCard(title: String, percent: Int?, value: String, note: String): LinearLayout {
            return premiumCard().apply {
                addView(label(title, 12f, Color.WHITE, true))
                addView(CircularGaugeView(this@MainActivity, title, percent, value),
                    LinearLayout.LayoutParams(-1, dp(112)))
                addView(label(note, 10f, Color.LTGRAY))
            }
        }
        val cardParams = LinearLayout.LayoutParams(0, dp(154), 1f).apply {
            marginStart = dp(5); marginEnd = dp(5)
        }
        val cpuPercent = readCpuUsagePercent()
        val gpuPercent = readGpuUsagePercent()
        val cpuCard = gaugeCard("CPU", cpuPercent, cpuPercent?.let { "$it%" } ?: "N/A",
            if (cpuPercent != null) "Penggunaan sistem aktual" else "Membaca sensor CPU…")
        val gpuCard = gaugeCard("GPU", gpuPercent, gpuPercent?.let { "$it%" } ?: "N/A",
            if (gpuPercent != null) "Penggunaan GPU aktual" else "Menunggu akses driver GPU")
        homeCpuGauge = cpuCard.getChildAt(1) as? CircularGaugeView
        homeGpuGauge = gpuCard.getChildAt(1) as? CircularGaugeView
        gauges.addView(cpuCard, cardParams)
        gauges.addView(gpuCard,
            LinearLayout.LayoutParams(0, dp(154), 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        gauges.addView(gaugeCard("RAM", ramUsedPercent, "$ramUsedPercent%", "$availableRamMb MB tersedia"),
            LinearLayout.LayoutParams(0, dp(154), 1f).apply { marginStart = dp(5); marginEnd = dp(5) })
        main.addView(gauges, LinearLayout.LayoutParams(-1, dp(164)).apply {
            topMargin = dp(2); bottomMargin = dp(8)
        })

        val lower = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val graphPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(8, 15, 23))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(27, 48, 63))
            }
            addView(label("Performance Monitor", 16f, Color.WHITE, true))
            addView(label("FPS aktual game • pembaruan otomatis", 10f, Color.LTGRAY))
            homeFpsValue = label("MENUNGGU GAME / SUMBER FPS", 13f, cyan, true)
            addView(homeFpsValue)
            addView(FpsGraphView(this@MainActivity),
                LinearLayout.LayoutParams(-1, 0, 1f))
        }
        lower.addView(graphPanel, LinearLayout.LayoutParams(0, dp(310), 2.1f).apply {
            marginEnd = dp(8)
        })

        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            powerManager.currentThermalStatus else -1
        val thermalStatusText = when (thermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "Sedikit meningkat"
            PowerManager.THERMAL_STATUS_MODERATE -> "Sedang"
            PowerManager.THERMAL_STATUS_SEVERE -> "Panas tinggi"
            PowerManager.THERMAL_STATUS_CRITICAL -> "Kritis"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "Darurat"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Menuju shutdown"
            else -> "Tidak tersedia"
        }
        val powerModeText = if (powerManager.isPowerSaveMode) "Hemat daya aktif" else "Hemat daya nonaktif"
        val systemPanel = premiumCard().apply {
            addView(label("Device & System", 16f, Color.WHITE, true))
            addView(label("RAM TERSEDIA", 9f, cyan, true))
            addView(label("$availableRamMb MB / $totalRamMb MB", 13f, Color.WHITE, true))
            addView(label("BATTERY TEMPERATURE", 9f, cyan, true))
            addView(label(batteryTemperatureText, 13f, Color.WHITE, true))
            addView(label("THERMAL STATUS", 9f, cyan, true))
            addView(label(thermalStatusText, 13f, Color.WHITE, true))
            addView(label("POWER MODE", 9f, cyan, true))
            addView(label(powerModeText, 12f, Color.WHITE))
            addView(label("SELECTED GAME", 9f, cyan, true))
            addView(label(selectedGameName, 12f, Color.WHITE, true))
            if (memoryInfo.lowMemory || thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                addView(label("PERINGATAN: Perangkat membutuhkan perhatian sebelum bermain.",
                    10f, 0xFFFFB74D.toInt(), true))
            }
            addView(View(this@MainActivity), LinearLayout.LayoutParams(1, 0, 1f))
            addView(button("REFRESH SYSTEM DATA") { verifyUserAccess { showDashboard() } })
        }
        lower.addView(systemPanel, LinearLayout.LayoutParams(0, dp(310), 1f))
        main.addView(lower, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(label("NOVA FPS BOOSTER  •  Android system metrics  •  FPS is shown only when a valid source is available",
            9f, Color.GRAY))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(main)
        }
        root.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        setContentView(root)
        homeMetricHandler.removeCallbacks(homeMetricRefresh)
        homeMetricHandler.postDelayed(homeMetricRefresh, 250L)
    }

    private fun createSectionPage(title: String, subtitle: String): LinearLayout {
        dashboardVisible = false
        homeMetricHandler.removeCallbacks(homeMetricRefresh)
        homeCpuGauge = null
        homeGpuGauge = null
        homeFpsValue = null
        settingsPageVisible = false
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(bg); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        val nav = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(12), dp(8), dp(12)); background = GradientDrawable().apply { setColor(Color.rgb(5, 12, 22)); cornerRadius = dp(16).toFloat(); setStroke(dp(1), Color.rgb(20, 67, 105)) } }
        nav.addView(label("N", 38f, cyan, true).apply { gravity = Gravity.CENTER })
        nav.addView(label("NOVA\\nFPS BOOSTER", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER })
        val navItems = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addNavButton(navItems, "🏠  HOME") { showDashboard() }
        addNavButton(navItems, "🎮  MY GAMES") { showGameLibrary() }
        addNavButton(navItems, "🔋  BATTERY") { showBatteryPage() }
        addNavButton(navItems, "📊  FPS MONITOR") { showMonitorPage() }
        addNavButton(navItems, "⚡  OPTIMIZE") { showOptimizerPage() }
        addNavButton(navItems, "🎨  GRAPHICS") { showGraphicsLab() }
        addNavButton(navItems, "🚀  ADVANCED OPTIMIZE") { showSupportOptimizer() }
        addNavButton(navItems, "🧹  NOVA CLEANER") { showCleanerPage() }
        addNavButton(navItems, "⚙️  SETTINGS") { showSettingsPage() }
        val navScroll = ScrollView(this).apply { overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS; addView(navItems) }
        nav.addView(navScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(dp(190), -1))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(12), dp(12)); addView(label(title, 25f, Color.WHITE, true)); addView(label(subtitle, 12f, Color.LTGRAY)); addView(View(this@MainActivity).apply { setBackgroundColor(Color.rgb(18, 75, 116)) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(12) }) }
        root.addView(body, LinearLayout.LayoutParams(0, -1, 1f)); setContentView(root); return body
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
        val chosen = selectedPackage?.let { try { packageManager.getApplicationInfo(it, 0) } catch (_: Exception) { null } }
        val name = chosen?.let { packageManager.getApplicationLabel(it).toString() } ?: "Belum ada game dipilih"
        val body = createSectionPage("Optimize", "Optimalkan game yang kamu pilih sebelum bermain.")
        val game = premiumCard().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; val icon = ImageView(this@MainActivity).apply { if (chosen != null) setImageDrawable(chosen.loadIcon(packageManager)) else setImageResource(android.R.drawable.sym_def_app_icon) }; addView(icon, LinearLayout.LayoutParams(dp(64), dp(64))); val info = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; addView(label("SELECTED GAME", 10f, cyan, true)); addView(label(name, 18f, Color.WHITE, true)); addView(label(chosen?.packageName ?: "Pilih dari My Games", 10f, Color.LTGRAY)) }; addView(info, LinearLayout.LayoutParams(0, -2, 1f)); addView(button("CHANGE GAME") { showGameLibrary() }) }
        body.addView(game, LinearLayout.LayoutParams(-1, dp(100)).apply { bottomMargin = dp(10) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val boost = premiumCard().apply { gravity = Gravity.CENTER; addView(label("⚡", 48f, cyan, true).apply { gravity = Gravity.CENTER }); addView(label("OPTIMIZATION READY", 14f, Color.WHITE, true).apply { gravity = Gravity.CENTER }); addView(button("⚡  BOOST") { if (selectedPackage == null) { Toast.makeText(this@MainActivity, "Pilih game terlebih dahulu.", Toast.LENGTH_LONG).show(); showGameLibrary() } else performOptimizeAndLaunch() }.apply { textSize = 18f; background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.rgb(0, 111, 255), Color.rgb(0, 205, 240))).apply { cornerRadius = dp(14).toFloat() } }, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(12) }) }
        row.addView(boost, LinearLayout.LayoutParams(0, dp(230), 1f).apply { marginEnd = dp(8) })
        val checklist = premiumCard().apply { addView(label("BOOST CHECKLIST", 15f, cyan, true)); listOf("Read available RAM", "Read battery temperature", "Check Android thermal status", "Check battery saver state").forEach { addView(label("✓   $it", 12f, Color.WHITE)) }; addView(label("BOOST menjalankan pemeriksaan sistem lalu membuka game. Tidak mengubah clock CPU/GPU.", 10f, Color.LTGRAY)) }
        row.addView(checklist, LinearLayout.LayoutParams(0, dp(230), 1.2f)); body.addView(row, LinearLayout.LayoutParams(-1, dp(240)))
        val prefs = getSharedPreferences("nova_ui_preferences", MODE_PRIVATE); val enabled = prefs.getBoolean("auto_boost", false)
        body.addView(button(if (enabled) "⚡  AUTO BOOST: ON" else "⚡  AUTO BOOST: OFF") { prefs.edit().putBoolean("auto_boost", !enabled).apply(); showOptimizerPage() })
    }

    private fun startFloatingPanel(boostStatus: String = "BELUM BOOST") {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Izinkan NOVA tampil di atas aplikasi lain terlebih dahulu.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val serviceIntent = Intent(this, FloatingPanelService::class.java)
                .putExtra(FloatingPanelService.EXTRA_TARGET_PACKAGE, selectedPackage)
                .putExtra(FloatingPanelService.EXTRA_BOOST_STATUS, boostStatus)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent) else startService(serviceIntent)
        } catch (error: Exception) {
            Toast.makeText(this, "Floating Panel tidak dapat dijalankan: ${error.message ?: "kesalahan sistem"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSettingsPage() {
        val body = createSectionPage("Settings", "Customize your app preference")
        settingsPageVisible = true
        val prefs = getSharedPreferences("nova_ui_preferences", MODE_PRIVATE)
        val columns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        columns.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        columns.addView(right, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        fun settingCard(parent: LinearLayout, icon: String, title: String, detail: String, value: String = "", action: () -> Unit) {
            val card = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(9), dp(12), dp(9)); isClickable = true; isFocusable = true; background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(10, 27, 45), Color.rgb(7, 16, 29))).apply { cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.rgb(35, 65, 105)) } }
            card.addView(label(icon, 27f, cyan, true), LinearLayout.LayoutParams(dp(48), -2))
            val textBlock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label(title, 14f, Color.WHITE, true)); addView(label(detail, 10f, Color.LTGRAY)) }
            card.addView(textBlock, LinearLayout.LayoutParams(0, -2, 1f))
            if (value.isNotEmpty()) card.addView(label(value, 11f, cyan, true).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { setColor(Color.rgb(7, 42, 78)); cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.rgb(0, 112, 210)) } })
            card.setOnClickListener { action() }
            parent.addView(card, LinearLayout.LayoutParams(-1, dp(72)).apply { bottomMargin = dp(8) })
        }
        fun toggleCard(parent: LinearLayout, icon: String, title: String, detail: String, key: String, defaultValue: Boolean, onEnable: (() -> Unit)? = null) {
            val enabled = prefs.getBoolean(key, defaultValue)
            val state = if (enabled) "ON" else "OFF"
            settingCard(parent, icon, title, detail, state) {
                val next = !prefs.getBoolean(key, defaultValue)
                if (next && onEnable != null) onEnable() else prefs.edit().putBoolean(key, next).apply()
                showSettingsPage()
            }
        }
        val shizukuOn = shizukuIsOn()
        // Keep Shizuku visible as a full-width setting above the two-column options.
        settingCard(body, "⌁", "SHIZUKU ACCESS", "Hubungkan NOVA ke Shizuku untuk diagnostik FPS yang didukung perangkat", shizukuStatusText()) {
            openShizukuAccess()
        }
        body.addView(label(
            if (shizukuOn) "SHIZUKU ON • AKSES NOVA AKTIF" else shizukuStatusText(),
            11f,
            if (shizukuOn) Color.rgb(90, 235, 125) else 0xFFFFB74D.toInt(),
            true
        ).apply { setPadding(dp(12), 0, dp(12), dp(10)) })
        settingCard(left, "◎", "Language", "Saved language preference; full interface translation is still in progress", prefs.getString("language", "English") ?: "English") {
            val options = arrayOf("English", "Indonesia", "Japanese (日本語)", "Portuguese (Português)", "Spanish (Español)")
            AlertDialog.Builder(this).setTitle("Language").setItems(options) { _, index -> prefs.edit().putString("language", options[index]).apply(); showSettingsPage() }.show()
        }
        settingCard(left, "▤", "Clear Cache", "Free up temporary app storage", "CLEAR") {
            AlertDialog.Builder(this).setTitle("Clear Cache").setMessage("Remove temporary NOVA cache files?").setNegativeButton("CANCEL", null).setPositiveButton("CLEAR") { _, _ ->
                val count = cacheDir.listFiles()?.count { it.deleteRecursively() } ?: 0
                Toast.makeText(this, "Temporary cache cleared ($count items).", Toast.LENGTH_SHORT).show()
            }.show()
        }
        settingCard(left, "↗", "Performance Mode", "NOVA app profile preference (not a system clock change)", prefs.getString("performance_mode", "Balanced") ?: "Balanced") {
            val options = arrayOf("Balanced", "Performance", "Power Saving")
            AlertDialog.Builder(this).setTitle("Performance Mode").setItems(options) { _, index -> prefs.edit().putString("performance_mode", options[index]).apply(); showSettingsPage() }.show()
        }
        toggleCard(left, "♨", "Overheat Protection", "Include thermal warnings before launching a game", "overheat_protection", true)
        settingCard(right, "♟", "Notifications", "Manage NOVA notifications in Android settings", "SYSTEM") {
            try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (_: Exception) { Toast.makeText(this, "Open Android app notification settings manually.", Toast.LENGTH_LONG).show() }
        }
        toggleCard(right, "⚡", "Auto Boost", "Run NOVA system checks before launching the selected game from My Games", "auto_boost", false)
        val overlayEnabled = prefs.getBoolean("floating_panel_enabled", false)
        settingCard(right, "🎮", "Floating Game Panel", if (!Settings.canDrawOverlays(this)) "Allow NOVA to show a movable panel over games" else "Movable N handle with live RAM and battery status", if (!Settings.canDrawOverlays(this)) "ALLOW" else if (overlayEnabled) "ON" else "OFF") {
            if (!Settings.canDrawOverlays(this)) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))) } catch (_: Exception) { Toast.makeText(this, "Overlay permission settings unavailable.", Toast.LENGTH_LONG).show() }
            } else {
                val next = !prefs.getBoolean("floating_panel_enabled", false)
                prefs.edit().putBoolean("floating_panel_enabled", next).apply()
                if (next) startFloatingPanel() else stopService(Intent(this, FloatingPanelService::class.java))
                showSettingsPage()
            }
        }
        settingCard(right, "▥", "Performance Overlay", "Open supported system metrics (not an in-game overlay)", "OPEN  ›") { showMonitorPage() }
        body.addView(columns, LinearLayout.LayoutParams(-1, -2))
        val about = premiumCard().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; addView(label("ⓘ", 34f, cyan, true), LinearLayout.LayoutParams(dp(58), -2)); val details = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; addView(label("About NOVA FPS BOOSTER", 15f, Color.WHITE, true)); addView(label("Version: ${BuildConfig.VERSION_NAME}", 11f, Color.LTGRAY)); addView(label("Developer: NOVA", 11f, Color.LTGRAY)); addView(label("NOVA FPS BOOSTER for Android", 10f, Color.LTGRAY)) }; addView(details, LinearLayout.LayoutParams(0, -2, 1f)); addView(button("CHECK UPDATE") { Toast.makeText(this@MainActivity, "Update check is not configured yet.", Toast.LENGTH_LONG).show() }) }
        body.addView(about, LinearLayout.LayoutParams(-1, dp(100)).apply { topMargin = dp(2) })
    }

    private fun showCleanerPage() {
        val body = createSectionPage("NOVA CLEANER", "Pembersihan cache NOVA dan cache aplikasi melalui layanan Android.")
        fun cacheBytes(): Long = try {
            fun sizeOf(file: java.io.File): Long {
                if (!file.exists()) return 0L
                if (file.isFile) return file.length()
                return file.listFiles()?.sumOf { sizeOf(it) } ?: 0L
            }
            sizeOf(cacheDir)
        } catch (_: Exception) { 0L }
        fun readableSize(bytes: Long): String = when {
            bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024f * 1024f))
            bytes >= 1024L -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024f)
            else -> "$bytes B"
        }
        val resultCard = premiumCard()
        val resultValue = label(readableSize(cacheBytes()), 27f, cyan, true)
        resultCard.addView(label("CACHE INTERNAL NOVA", 12f, Color.WHITE, true))
        resultCard.addView(resultValue)
        resultCard.addView(label("Pembersihan ini hanya menyentuh file sementara milik NOVA.", 11f, Color.LTGRAY))
        body.addView(resultCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val shizukuReady = shizukuIsOn()
        val shizukuCard = premiumCard()
        shizukuCard.addView(label("SYSTEM CACHE CLEANER", 17f, Color.WHITE, true))
        shizukuCard.addView(label(
            if (shizukuReady) "SHIZUKU AKTIF • SIAP MEMBERSIHKAN CACHE APLIKASI" else shizukuStatusText(),
            13f, if (shizukuReady) Color.rgb(90, 235, 125) else 0xFFFFB74D.toInt(), true
        ))
        shizukuCard.addView(label("Dengan persetujuan Shizuku, NOVA meminta Android menjalankan Package Manager untuk memangkas cache aplikasi yang aman dihapus hingga target ruang kosong 512 MB. Android menentukan cache yang boleh dibuang. Data aplikasi, akun, foto, video, dan dokumen tidak diperintahkan untuk dihapus.", 11f, Color.LTGRAY))
        body.addView(shizukuCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        body.addView(button(if (shizukuReady) "SHIZUKU SUDAH AKTIF" else "AKTIFKAN / IZINKAN SHIZUKU") {
            openShizukuAccess()
        }.apply { isEnabled = !shizukuReady })
        body.addView(button("BERSIHKAN CACHE SISTEM (SHIZUKU)") {
            if (!shizukuIsOn()) {
                Toast.makeText(this, "Shizuku belum aktif. Aktifkan sekali melalui Settings untuk memakai SYSTEM CLEAN.", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "NOVA sedang meminta Android membersihkan cache…", Toast.LENGTH_SHORT).show()
                Thread {
                    val output = readDashboardShell("echo NOVA_BEFORE; df -k /data; pm trim-caches 512M; echo NOVA_TRIM_EXIT:\$?; echo NOVA_AFTER; df -k /data")
                    val exitCode = output?.let { Regex("NOVA_TRIM_EXIT:(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
                    fun availableKb(marker: String): Long? {
                        val section = output?.substringAfter(marker, "") ?: return null
                        return section.lineSequence().map { it.trim().split(Regex("\\s+")) }
                            .firstNotNullOfOrNull { parts -> if (parts.lastOrNull() == "/data") parts.getOrNull(3)?.toLongOrNull() else null }
                    }
                    val before = availableKb("NOVA_BEFORE")
                    val after = availableKb("NOVA_AFTER")
                    val freed = if (before != null && after != null) ((after - before).coerceAtLeast(0L) * 1024L) else 0L
                    runOnUiThread {
                        val message = if (exitCode == 0) "SYSTEM CLEAN selesai. Ruang kosong bertambah " + readableSize(freed) + "."
                            else "SYSTEM CLEAN gagal. Periksa koneksi layanan Shizuku."
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                }.start()
            }
        }.apply { isEnabled = shizukuReady })
        body.addView(button("BERSIHKAN CACHE NOVA") {
            val before = cacheBytes()
            try { cacheDir.listFiles()?.forEach { it.deleteRecursively() } } catch (_: Exception) { }
            val deleted = (before - cacheBytes()).coerceAtLeast(0L)
            resultValue.text = readableSize(cacheBytes())
            Toast.makeText(this, "Cache NOVA dibersihkan (" + readableSize(deleted) + ").", Toast.LENGTH_LONG).show()
        })
        body.addView(label("CATATAN", 11f, cyan, true))
        body.addView(label("Jika Shizuku tidak tersedia, pembersihan sistem tidak dijalankan dan NOVA tetap menyediakan pembersihan cache internal. Hasil ruang kosong diukur dari partisi /data; angka dapat 0 MB bila Android tidak menemukan cache yang aman untuk dibuang.", 11f, Color.LTGRAY))
    }

    private fun showBatteryPage() {
        val body = createSectionPage("Battery", "Status baterai, pengisian daya, dan suhu perangkat.")
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempText = if (temp >= 0) String.format(Locale.ROOT, "%.1f °C", temp / 10f) else "Unavailable"
        val voltageMv = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val voltageText = if (voltageMv > 0) String.format(Locale.ROOT, "%.2f V", voltageMv / 1000f) else "Unavailable"
        val technology = battery?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() } ?: "Unavailable"

        val health = when (battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
            else -> "Unknown"
        }
        val chargingStatus = when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            else -> "Unknown"
        }
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val powerSource = when {
            (plugged and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> "AC adapter"
            (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> "USB"
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> "Wireless"
            else -> "Not connected"
        }

        val card = premiumCard()
        card.addView(label("BATTERY LEVEL", 12f, cyan, true))
        card.addView(label(if (percent >= 0) "$percent%" else "N/A", 42f, Color.WHITE, true))
        card.addView(label("Charging status: $chargingStatus", 15f, Color.WHITE, true))
        card.addView(label("Power source: $powerSource", 13f, Color.LTGRAY))
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val details = premiumCard()
        details.addView(label("BATTERY DETAILS", 13f, cyan, true))
        details.addView(label("Temperature: $tempText", 14f, Color.WHITE))
        details.addView(label("Battery health: $health", 14f, Color.WHITE))
        details.addView(label("Voltage: $voltageText", 14f, Color.WHITE))
        details.addView(label("Technology: $technology", 14f, Color.WHITE))
        details.addView(label("Data is read from Android battery status; battery capacity/health percentage is not exposed on every device.", 11f, Color.LTGRAY))
        body.addView(details, LinearLayout.LayoutParams(-1, -2))
        body.addView(button("REFRESH") { showBatteryPage() })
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

        val cpuNow = readCpuUsagePercent()
        val gpuNow = readGpuUsagePercent()
        body.addView(label("CPU  •  ${cpuNow?.let { "$it%" } ?: "N/A"}", 15f, Color.WHITE, true))
        body.addView(label("GPU  •  ${gpuNow?.let { "$it%" } ?: "N/A"}", 15f, Color.WHITE, true))
        body.addView(label("RAM terpakai  •  ${usedRamPercent}% (${totalRamMb - availableRamMb} MB)", 15f, cyan, true))
        body.addView(label("RAM tersedia  •  $availableRamMb / $totalRamMb MB", 15f, cyan, true))
        body.addView(label("Baterai  •  ${batteryPercent?.let { "$it%" } ?: "Tidak tersedia"}", 15f, cyan, true))
        body.addView(label("Suhu baterai  •  $tempText", 15f, cyan, true))
        body.addView(label("Status termal  •  $thermalText", 15f, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) 0xFFFFB74D.toInt() else cyan, true))
        body.addView(label("Hemat daya  •  ${if (powerManager.isPowerSaveMode) "Aktif" else "Tidak aktif"}", 15f, Color.WHITE, true))
        val displayHz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.refreshRate ?: 0f
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.refreshRate
        }
        body.addView(label("Refresh rate layar  •  ${if (displayHz > 0f) String.format(Locale.ROOT, "%.0f Hz", displayHz) else "Tidak tersedia"}", 15f, cyan, true))
        val storage = StatFs(filesDir.absolutePath)
        val totalStorageMb = storage.totalBytes / (1024L * 1024L)
        val freeStorageMb = storage.availableBytes / (1024L * 1024L)
        body.addView(label("Penyimpanan tersedia  •  $freeStorageMb MB dari $totalStorageMb MB", 15f, cyan, true))
        body.addView(label("FPS game  •  Belum tersedia dari sumber pengukuran yang didukung. Refresh rate layar bukan FPS game.", 13f, Color.LTGRAY))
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
                if (getSharedPreferences("nova_ui_preferences", MODE_PRIVATE).getBoolean("floating_panel_enabled", false)) {
                    startFloatingPanel("BELUM BOOST")
                }
                loadGames()
            })
        }
        val autoBoostEnabled = getSharedPreferences("nova_ui_preferences", MODE_PRIVATE)
            .getBoolean("auto_boost", false)
        gameList.addView(button(
            if (autoBoostEnabled) "⚡  AUTO BOOST & LAUNCH SELECTED" else "▶  LAUNCH SELECTED GAME"
        ) {
            val pkg = selectedPackage
            if (pkg == null) {
                Toast.makeText(this, "Pilih game terlebih dahulu.", Toast.LENGTH_LONG).show()
            } else if (autoBoostEnabled) {
                optimizeAndLaunch()
            } else {
                if (getSharedPreferences("nova_ui_preferences", MODE_PRIVATE).getBoolean("floating_panel_enabled", false)) startFloatingPanel()
                val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) startActivity(launchIntent)
                else Toast.makeText(this, "Aplikasi ini tidak dapat dibuka.", Toast.LENGTH_LONG).show()
            }
        }.apply { textSize = 14f })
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
            if (getSharedPreferences("nova_ui_preferences", MODE_PRIVATE).getBoolean("floating_panel_enabled", false)) startFloatingPanel("BELUM BOOST")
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
        if (getSharedPreferences("nova_ui_preferences", MODE_PRIVATE).getBoolean("overheat_protection", true) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            powerManager.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            warnings.add("Overheat Protection aktif: suhu perangkat tinggi. Dinginkan perangkat sebelum bermain.")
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
        val floatingPanelEnabled = getSharedPreferences("nova_ui_preferences", MODE_PRIVATE).getBoolean("floating_panel_enabled", false)
        if (floatingPanelEnabled) startFloatingPanel("SUDAH BOOST")
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (::status.isInitialized) status.text = "Smart check selesai. Membuka $appName."
            startActivity(launch)
        } else {
            if (floatingPanelEnabled) startFloatingPanel("BOOST GAGAL")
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
        developerUnlocked = false
        licenseClient.adminSignOut()
        if (!BuildConfig.DEV_EDITION) {
            showDashboard()
            return
        }

        // DEV edition does not require a USER/SUPPORT license or a separate
        // developer access key to open the developer area. Sensitive license
        // administration remains protected by Supabase Auth + server-side
        // active-admin authorization inside Key Center.
        developerUnlocked = true
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(bg)
            addView(label("NOVA DEVELOPER", 25f, Color.WHITE, true))
            addView(label("DEV EDITION  /  DEVELOPER TOOLS", 11f, cyan, true))
            addView(label("Akses DEV tidak memerlukan License Key. Untuk membuat, melihat, atau mencabut lisensi, masuk menggunakan akun admin Supabase yang terdaftar dan aktif di server.", 13f, Color.LTGRAY))
            addView(button("OPEN DEVELOPER KEY CENTER  →") { showKeyCenter() })
            addView(button("SUPPORT LICENSE LOGIN") {
                developerUnlocked = false
                showLicenseActivation("SUPPORT")
            })
            addView(button("BACK TO DASHBOARD") {
                developerUnlocked = false
                showDashboard()
            })
        }
        setContentView(root)
    }

    private fun activateSupportAccess() {
        showLicenseActivation("SUPPORT")
    }

    private fun showSupportLockedNotice() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Fitur Terkunci")
            .setMessage("GRAPHICS dan ADVANCED OPTIMIZE tersedia untuk edisi SUPPORT dan DEV. Aktifkan akses SUPPORT untuk membuka kedua fitur ini.")
            .setPositiveButton("MENGERTI", null)
            .show()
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
        renderSupportOptimizer()
    }

    private fun renderSupportOptimizer() {
        val prefs = getSharedPreferences("nova_support_access", MODE_PRIVATE)
        val selected = prefs.getString("optimizer_profile", "SMART") ?: "SMART"
        val descriptions = mapOf(
            "SMART" to "Menjaga keseimbangan performa, suhu, dan konsumsi baterai untuk sesi bermain harian.",
            "PERFORMANCE" to "Memprioritaskan pengalaman bermain. Gunakan mode performa bawaan perangkat jika tersedia.",
            "EXTREME" to "Profil rekomendasi paling agresif. Pantau suhu dan baterai selama bermain."
        )
        val body = createSectionPage("ADVANCED OPTIMIZE", "Pilih profil optimasi lanjutan NOVA.")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        content.addView(premiumCard().apply {
            addView(sectionCaption("NOVA PERFORMANCE ENGINE"))
            addView(label("ADVANCED OPTIMIZER", 22f, Color.WHITE, true))
            addView(label("Atur profil sesuai kebutuhan bermain. Profil hanya menjalankan tindakan yang didukung Android dan perangkat.", 12f, Color.LTGRAY))
            addView(label("ACTIVE PROFILE  •  $selected", 13f, cyan, true))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        listOf("SMART", "PERFORMANCE", "EXTREME").forEach { profile ->
            val active = selected == profile
            content.addView(premiumCard().apply {
                addView(label(if (active) "✓  $profile  •  SELECTED" else profile, 16f, if (active) cyan else Color.WHITE, true))
                addView(label(descriptions[profile]!!, 12f, Color.LTGRAY))
                addView(button(if (active) "PROFILE ACTIVE" else "SELECT PROFILE") {
                    prefs.edit().putString("optimizer_profile", profile).apply()
                    renderSupportOptimizer()
                }.apply {
                    isEnabled = !active
                    alpha = if (active) 0.65f else 1f
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(button("APPLY PROFILE & START GAME") {
            if (selectedPackage == null) {
                Toast.makeText(this, "Pilih game terlebih dahulu.", Toast.LENGTH_LONG).show()
                showGameLibrary()
            } else {
                val modeNote = when (selected) {
                    "PERFORMANCE" -> "Profil PERFORMANCE dipilih. Gunakan mode performa bawaan perangkat jika tersedia."
                    "EXTREME" -> "Profil EXTREME dipilih. Periksa suhu perangkat sebelum bermain."
                    else -> "Profil SMART dipilih untuk keseimbangan performa dan suhu."
                }
                Toast.makeText(this, modeNote, Toast.LENGTH_LONG).show()
                performOptimizeAndLaunch()
            }
        })
        content.addView(label("SYSTEM LIMITATION", 11f, cyan, true))
        content.addView(label("Profil ini menyimpan preferensi dan menjalankan pemeriksaan RAM, suhu, serta mode hemat daya sebelum membuka game. Android tidak mengizinkan NOVA meng-overclock CPU/GPU atau memaksa perubahan proses game.", 12f, Color.LTGRAY))
        content.addView(button("BACK TO DASHBOARD") { showDashboard() })
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(content) },
            LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun showGraphicsLab() {
        renderGraphicsLab()
    }

    private fun renderGraphicsLab() {
        val prefs = getSharedPreferences("nova_support_access", MODE_PRIVATE)
        val selected = prefs.getString("graphics_profile", "STANDARD") ?: "STANDARD"
        val profiles = listOf("STANDARD", "VIVID", "HD", "ULTRA", "SUPER EKD")
        val details = mapOf(
            "STANDARD" to "Tampilan standar dengan kompatibilitas paling luas.",
            "VIVID" to "Panduan memilih mode warna vivid melalui pengaturan resmi layar/perangkat; tidak mengubah shader game.",
            "HD" to "Panduan memilih resolusi dan tekstur tinggi dari menu grafis resmi game jika tersedia.",
            "ULTRA" to "Panduan memilih kualitas grafis tertinggi di dalam game. Dapat meningkatkan suhu dan konsumsi baterai.",
            "SUPER EKD" to "Panduan konfigurasi visual tertinggi yang tersedia pada game dan layar. Tidak melakukan upscaling AI, ray tracing, atau DLSS."
        )
        val body = createSectionPage("GRAPHICS", "Graphics profile dan rekomendasi kualitas visual.")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        content.addView(premiumCard().apply {
            addView(sectionCaption("NOVA GRAPHICS CONTROL"))
            addView(label("GRAPHICS UNLOCK CENTER", 21f, Color.WHITE, true))
            addView(label("Kontrol mode game Android yang dapat diterapkan, ditambah profil panduan visual.", 12f, Color.LTGRAY))
            addView(label("GAME TERPILIH  •  ${selectedPackage ?: "BELUM DIPILIH"}", 12f, cyan, true))
            addView(label("CURRENT VISUAL PROFILE  •  $selected", 13f, cyan, true))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        content.addView(premiumCard().apply {
            addView(sectionCaption("ANDROID GAME MODE"))
            addView(label("APPLY REAL DEVICE GAME MODE", 17f, Color.WHITE, true))
            addView(label("Meminta Android/OEM menerapkan intervensi performa game yang didukung. Ini tidak mengubah tekstur atau menyuntikkan DLSS.", 12f, Color.LTGRAY))
            fun applyAndroidGameMode(mode: String, title: String) {
                val pkg = selectedPackage
                if (pkg.isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, "Pilih game terlebih dahulu di MY GAMES.", Toast.LENGTH_LONG).show()
                    return
                }
                if (!shizukuIsOn()) {
                    Toast.makeText(this@MainActivity, "Aktifkan dan izinkan Shizuku untuk menerapkan Game Mode.", Toast.LENGTH_LONG).show()
                    return
                }
                val safePackage = pkg.replace("'", "")
                Thread {
                    val output = readDashboardShell("cmd game mode $mode '$safePackage'; echo NOVA_GAME_MODE_EXIT:\\$?")
                    val exitCode = output?.let { Regex("NOVA_GAME_MODE_EXIT:(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
                    runOnUiThread {
                        if (exitCode == 0) {
                            prefs.edit().putString("android_game_mode", mode).apply()
                            Toast.makeText(this@MainActivity, "$title berhasil diminta ke Android untuk $safePackage.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@MainActivity, "Mode $title tidak didukung atau ditolak perangkat/game ini.", Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            addView(button("⚡ PERFORMANCE MODE") { applyAndroidGameMode("performance", "Performance Mode") })
            addView(button("BALANCED / STANDARD MODE") { applyAndroidGameMode("standard", "Standard Mode") })
            addView(button("🔋 BATTERY MODE") { applyAndroidGameMode("battery", "Battery Mode") })
            addView(label("Dampaknya bergantung pada versi Android, produsen HP, dan game. Tidak semua perangkat menerapkan perubahan visual.", 11f, Color.LTGRAY))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        profiles.forEach { profile ->
            val active = selected == profile
            content.addView(premiumCard().apply {
                addView(label(if (active) "✓  $profile  •  SELECTED" else profile, 16f, if (active) cyan else Color.WHITE, true))
                addView(label(details[profile]!!, 12f, Color.LTGRAY))
                addView(button(if (active) "PRESET ACTIVE" else "APPLY PRESET") {
                    prefs.edit().putString("graphics_profile", profile).apply()
                    renderGraphicsLab()
                }.apply {
                    isEnabled = !active
                    alpha = if (active) 0.65f else 1f
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        content.addView(label("BATAS TEKNOLOGI & HASIL", 11f, cyan, true))
        content.addView(label("Profil VIVID/HD/ULTRA/SUPER EKD adalah panduan pilihan grafis dalam game, bukan pemroses gambar. Android tidak menyediakan API aplikasi biasa untuk mengganti shader/tekstur game lain atau menambahkan DLSS 5. Peningkatan detail nyata memerlukan dukungan engine/game, GPU, dan fitur upscaling resmi.", 12f, Color.LTGRAY))
        content.addView(button("OPEN ANDROID DISPLAY SETTINGS") {
            try { startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
            catch (_: Exception) { Toast.makeText(this@MainActivity, "Pengaturan layar tidak dapat dibuka.", Toast.LENGTH_SHORT).show() }
        })
        content.addView(button("BACK TO DASHBOARD") { showDashboard() })
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(content) },
            LinearLayout.LayoutParams(-1, 0, 1f))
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

    companion object {
        const val EXTRA_OPEN_CLEANER = "nova_open_cleaner"
    }

    private fun createRandomKey(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val bytes = ByteArray(20)
        random.nextBytes(bytes)
        return bytes.map { alphabet[(it.toInt() and 0xff) % alphabet.length] }
            .joinToString("").chunked(5).joinToString("-")
    }
}
