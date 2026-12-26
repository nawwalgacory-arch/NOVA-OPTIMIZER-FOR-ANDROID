package com.nova.fpsbooster

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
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
    private lateinit var status: TextView
    private lateinit var gameList: LinearLayout
    private val random = SecureRandom()
    private var selectedDuration = "7 DAYS"
    private var deviceLimit = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        showDashboard()
    }

    private fun label(text: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(14, 10, 14, 10)
        }

    private fun button(text: String, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(0, 105, 130))
            setOnClickListener { action() }
        }

    private fun showDashboard() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(bg)
            setPadding(12, 12, 12, 12)
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(panel)
            setPadding(8, 8, 8, 8)
        }
        nav.addView(label("N", 34f, cyan, true))
        nav.addView(label("NOVA\nFPS BOOSTER", 16f, Color.WHITE, true))
        nav.addView(label("OVERVIEW", 13f, cyan, true))
        nav.addView(label("GAME LIBRARY", 13f))
        nav.addView(label("OPTIMIZER", 13f))
        nav.addView(label("MONITOR", 13f))
        if (BuildConfig.DEV_EDITION) {
            nav.addView(label("DEVELOPER", 13f, cyan, true))
            nav.addView(button("KEY CENTER") { showDeveloper() })
        }
        root.addView(nav, LinearLayout.LayoutParams(210, LinearLayout.LayoutParams.MATCH_PARENT))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 8, 8)
        }
        content.addView(label("PERFORMANCE CONTROL CENTER", 22f, cyan, true))
        content.addView(label("ANDROID GAMING • SMART OPTIMIZATION", 12f, Color.LTGRAY))
        val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("FPS" to "Not measured", "CPU" to "Device data*", "RAM" to "Memory status", "THERMAL" to "System status").forEach { (a, b) ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(panel)
                addView(label(a, 16f, cyan, true))
                addView(label(b, 12f, Color.LTGRAY))
            }
            stats.addView(card, LinearLayout.LayoutParams(0, 90, 1f).apply { setMargins(4, 4, 4, 4) })
        }
        content.addView(stats)
        content.addView(label("SELECT A GAME", 17f, Color.WHITE, true))
        gameList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(ScrollView(this).apply { addView(gameList) }, LinearLayout.LayoutParams(-1, 0, 1f))
        status = label("Choose a game before optimization.", 12f, cyan)
        content.addView(status)
        content.addView(button("OPTIMIZE  &  LAUNCH SELECTED GAME") { optimizeAndLaunch() })
        root.addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
        loadGames()
    }

    private fun loadGames() {
        gameList.removeAllViews()
        val launchable = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.packageName != packageName && packageManager.getLaunchIntentForPackage(it.packageName) != null }
            .sortedBy { packageManager.getApplicationLabel(it).toString().lowercase() }
            .take(80)
        if (launchable.isEmpty()) gameList.addView(label("No launchable apps found.", 14f))
        launchable.forEach { app ->
            val name = packageManager.getApplicationLabel(app).toString()
            gameList.addView(button(if (selectedPackage == app.packageName) "✓  $name" else name) {
                selectedPackage = app.packageName
                status.text = "Selected: $name"
                loadGames()
            })
        }
    }

    private fun optimizeAndLaunch() {
        val pkg = selectedPackage
        if (pkg == null) {
            status.text = "Select a game first."
            return
        }
        status.text = "Preparing supported app-side settings. Launching…"
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        } else status.text = "This app cannot be launched."
    }

    private fun showDeveloper() {
        val input = EditText(this).apply {
            hint = "Developer access key"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(bg)
            addView(label("DEVELOPER ACCESS", 22f, cyan, true))
            addView(input)
            addView(button("UNLOCK DEVELOPER TOOLS") {
                val enteredKey = input.text.toString().trim()
                when {
                    BuildConfig.DEV_EDITION && enteredKey == BuildConfig.DEV_ACCESS_KEY -> showKeyCenter()
                    BuildConfig.DEV_EDITION && enteredKey == BuildConfig.SUPPORT_ACCESS_KEY -> activateSupportAccess()
                    else -> Toast.makeText(this@MainActivity, "Access key tidak valid.", Toast.LENGTH_SHORT).show()
                }
            })
            addView(button("BACK") { showDashboard() })
        }
        setContentView(root)
    }

    private fun activateSupportAccess() {
        val prefs = getSharedPreferences("nova_support_access", MODE_PRIVATE)
        var expiresAt = prefs.getLong("expires_at", 0L)
        if (expiresAt == 0L) {
            val expiry = Calendar.getInstance().apply { add(Calendar.MONTH, 3) }
            expiresAt = expiry.timeInMillis
            prefs.edit()
                .putLong("activated_at", System.currentTimeMillis())
                .putLong("expires_at", expiresAt)
                .apply()
        }
        if (System.currentTimeMillis() >= expiresAt) {
            Toast.makeText(this, "Masa akses Support 3 bulan telah berakhir.", Toast.LENGTH_LONG).show()
            showDashboard()
            return
        }
        showSupportCenter(expiresAt)
    }

    private fun showSupportCenter(expiresAt: Long) {
        val formatter = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale.getDefault())
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(bg)
            addView(label("NOVA • SUPPORT ACCESS", 22f, cyan, true))
            addView(label("Status: ACTIVE", 16f, Color.GREEN, true))
            addView(label("Akses Support berlaku 3 bulan sejak aktivasi pertama.", 14f))
            addView(label("Berakhir: ${formatter.format(Date(expiresAt))}", 14f, cyan, true))
            addView(label("Catatan: prototipe ini menyimpan masa aktif di perangkat. Validasi akun/server diperlukan untuk perlindungan produksi.", 12f, Color.LTGRAY))
            addView(button("BACK TO DASHBOARD") { showDashboard() })
        }
        setContentView(root)
    }

    private fun showKeyCenter() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(bg)
        }
        root.addView(label("DEVELOPER • LICENSE KEY CENTER", 22f, cyan, true))
        root.addView(label("Pilih masa berlaku. Masa aktif dimulai saat aktivasi pertama di server.", 14f))
        listOf("1 DAY", "7 DAYS", "1 MONTH", "1 YEAR").forEach { duration ->
            root.addView(button(if (selectedDuration == duration) "✓ $duration" else duration) {
                selectedDuration = duration
                showKeyCenter()
            })
        }
        val limitInput = EditText(this).apply {
            hint = "Batas perangkat (default 1)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(deviceLimit.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        root.addView(limitInput)
        root.addView(button("GENERATE RANDOM LICENSE KEY") {
            deviceLimit = limitInput.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: 1
            val key = createRandomKey()
            root.addView(label("KEY: $key\nDurasi: $selectedDuration\nBatas perangkat: $deviceLimit\n\nDEMO: belum aktif dan belum divalidasi server.", 15f, cyan, true))
            Toast.makeText(this, "Key demo dibuat. Belum berlaku untuk aktivasi user.", Toast.LENGTH_LONG).show()
        })
        root.addView(label("Generator ini demo lokal. Aktivasi pertama, expiry, batas perangkat, daftar key aktif, dan revoke perlu backend aman.", 12f, Color.LTGRAY))
        root.addView(button("BACK") { showDashboard() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun createRandomKey(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val bytes = ByteArray(20)
        random.nextBytes(bytes)
        return bytes.map { alphabet[(it.toInt() and 0xff) % alphabet.length] }
            .joinToString("").chunked(5).joinToString("-")
    }
}
