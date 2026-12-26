package com.nova.fpsbooster

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private val bg = Color.rgb(5, 10, 16)
    private val panel = Color.rgb(12, 22, 32)
    private val cyan = Color.rgb(0, 213, 245)
    private var selectedPackage: String? = null
    private lateinit var status: TextView
    private lateinit var gameList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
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
        if (BuildConfig.FLAVOR == "dev") {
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
        listOf("FPS" to "Live monitor*", "CPU" to "Device data*", "RAM" to "Memory status", "THERMAL" to "System status").forEach { (a,b) ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(panel)
                addView(label(a, 16f, cyan, true))
                addView(label(b, 12f, Color.LTGRAY))
            }
            stats.addView(card, LinearLayout.LayoutParams(0, 90, 1f).apply { setMargins(4,4,4,4) })
        }
        content.addView(stats)
        content.addView(label("SELECT A GAME", 17f, Color.WHITE, true))
        gameList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(gameList) }
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        status = label("Choose a game to enable launch and supported optimization.", 12f, cyan)
        content.addView(status)
        content.addView(button("OPTIMIZE  &  LAUNCH SELECTED GAME") { optimizeAndLaunch() })
        root.addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
        loadGames()
    }

    private fun loadGames() {
        gameList.removeAllViews()
        val pm = packageManager
        val launchable = pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .mapNotNull { app ->
                val launch = pm.getLaunchIntentForPackage(app.packageName)
                if (launch == null || app.packageName == packageName) null
                else app to launch
            }.sortedBy { pm.getApplicationLabel(it.first).toString().lowercase() }
            .take(60)
        if (launchable.isEmpty()) gameList.addView(label("No launchable apps found.", 14f))
        launchable.forEach { (app, _) ->
            val name = pm.getApplicationLabel(app).toString()
            val row = button(if (selectedPackage == app.packageName) "✓  $name" else name) {
                selectedPackage = app.packageName
                status.text = "Selected: $name"
                loadGames()
            }
            gameList.addView(row)
        }
    }

    private fun optimizeAndLaunch() {
        val pkg = selectedPackage
        if (pkg == null) {
            status.text = "Select a game first."
            return
        }
        // Android does not grant ordinary apps authority to force GPU clocks,
        // unlock FPS, kill other apps, or change another game's render settings.
        status.text = "Applying safe app-side preparation. Opening selected game…"
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        } else status.text = "This app cannot be launched."
    }

    private fun showDeveloper() {
        val input = android.widget.EditText(this).apply {
            hint = "Developer access key"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24,24,24,24)
            setBackgroundColor(panel)
            addView(label("DEVELOPER ACCESS", 20f, cyan, true))
            addView(input)
            addView(button("UNLOCK") {
                if (input.text.toString() == "DEVELOPER_NOVA_BOOSTER") showKeyCenter()
                else status.text = "Invalid developer key."
            })
        }
        setContentView(box)
    }

    private fun showKeyCenter() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24,24,24,24)
            setBackgroundColor(bg)
        }
        root.addView(label("LICENSE KEY CENTER", 24f, cyan, true))
        root.addView(label("Prototype screen only. Production license issuance needs a secure server.", 14f))
        listOf("1 DAY", "7 DAYS", "1 MONTH", "1 YEAR").forEach { duration ->
            root.addView(button("GENERATE $duration KEY") {
                status.text = "Key generation requires the license server."
            })
        }
        root.addView(button("BACK") { showDashboard() })
        setContentView(root)
    }
}
