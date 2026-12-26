package com.nova.fpsbooster

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView

class FloatingPanelService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var details: LinearLayout? = null
    private var metrics: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val memory = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            metrics?.text = "RAM tersedia  ${memory.availMem / 1048576L} MB\nBaterai  ${if (level >= 0) "$level%" else "N/A"}"
            handler.postDelayed(this, 2500L)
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
        handler.post(refresh)
    }

    private fun buildPanel() {
        val bubble = TextView(this).apply {
            text = "N"; textSize = 21f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(0, 105, 210)); setStroke(dp(2), Color.rgb(0, 220, 255)) }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(8, 20, 34), Color.rgb(4, 10, 18))).apply {
                cornerRadius = dp(15).toFloat(); setStroke(dp(1), Color.rgb(0, 190, 235))
            }
            addView(TextView(this@FloatingPanelService).apply { text = "NOVA GAME PANEL"; textSize = 13f; setTextColor(Color.rgb(0, 220, 255)); typeface = Typeface.DEFAULT_BOLD })
            metrics = TextView(this@FloatingPanelService).apply { textSize = 12f; setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(8)) }
            addView(metrics)
            addView(TextView(this@FloatingPanelService).apply { text = "FPS game tidak tersedia melalui API Android umum."; textSize = 10f; setTextColor(Color.LTGRAY) })
            addView(TextView(this@FloatingPanelService).apply {
                text = "TUTUP PANEL"; textSize = 11f; setTextColor(Color.rgb(0, 220, 255)); setPadding(0, dp(10), 0, 0)
                setOnClickListener { stopSelf() }
            })
        }
        details = card
        card.visibility = View.GONE
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(bubble, LinearLayout.LayoutParams(dp(52), dp(52))); addView(card, LinearLayout.LayoutParams(dp(220), -2).apply { topMargin = dp(7) }) }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(120) }
        bubble.setOnClickListener { card.visibility = if (card.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        var sx = 0f; var sy = 0f; var px = 0; var py = 0
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { sx = event.rawX; sy = event.rawY; px = params.x; py = params.y; true }
                MotionEvent.ACTION_MOVE -> { params.x = px + (event.rawX - sx).toInt(); params.y = py + (event.rawY - sy).toInt(); try { wm.updateViewLayout(container, params) } catch (_: Exception) {}; true }
                MotionEvent.ACTION_UP -> { if (kotlin.math.abs(event.rawX - sx) < dp(6) && kotlin.math.abs(event.rawY - sy) < dp(6)) bubble.performClick(); true }
                else -> true
            }
        }
        root = container
        try { wm.addView(container, params) } catch (_: Exception) { root = null; stopSelf() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}