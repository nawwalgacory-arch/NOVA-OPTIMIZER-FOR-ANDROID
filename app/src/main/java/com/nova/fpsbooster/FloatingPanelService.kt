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
import android.widget.TextView
import java.io.RandomAccessFile

class FloatingPanelService : Service() {
    private lateinit var wm: WindowManager
    private var root: LinearLayout? = null
    private var fpsValue: TextView? = null
    private var ramValue: TextView? = null
    private var cpuValue: TextView? = null
    private var gpuValue: TextView? = null
    private var batteryValue: TextView? = null
    private var targetPackage: String? = null
    private var previousCpu: LongArray? = null
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            val memory = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
            val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            ramValue?.text = (memory.availMem / 1048576L).toString() + " MB"
            batteryValue?.text = if (level >= 0) level.toString() + "%" else "N/A"
            cpuValue?.text = readCpuUsage()?.let { it.toString() + "%" } ?: "N/A"
            fpsValue?.text = "N/A"
            gpuValue?.text = "N/A"
            handler.postDelayed(this, 2000L)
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_TARGET_PACKAGE)?.let { targetPackage = it }
        return START_STICKY
    }

    private fun buildPanel() {
        val bubble = ImageView(this).apply {
            contentDescription = "NOVA FPS BOOSTER Floating Panel"
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
                setStroke(dp(2), Color.rgb(0, 220, 255))
            }
            clipToOutline = true
            elevation = dp(8).toFloat()
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(8, 20, 34), Color.rgb(4, 10, 18))).apply {
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.rgb(0, 190, 235))
            }
            addView(TextView(this@FloatingPanelService).apply {
                text = "NOVA GAME PANEL"; textSize = 13f
                setTextColor(Color.rgb(0, 220, 255)); typeface = Typeface.DEFAULT_BOLD
            })
            val grid = GridLayout(this@FloatingPanelService).apply { columnCount = 2; rowCount = 2 }
            fun tile(title: String, initial: String): TextView {
                val box = LinearLayout(this@FloatingPanelService).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.rgb(13, 38, 58)); cornerRadius = dp(9).toFloat()
                        setStroke(dp(1), Color.rgb(30, 83, 120))
                    }
                    addView(TextView(this@FloatingPanelService).apply {
                        text = title; textSize = 10f; setTextColor(Color.LTGRAY)
                    })
                }
                val value = TextView(this@FloatingPanelService).apply {
                    text = initial; textSize = 19f; typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(0, 220, 255))
                }
                box.addView(value)
                grid.addView(box, GridLayout.LayoutParams().apply {
                    width = dp(94); height = dp(58); setMargins(dp(3), dp(3), dp(3), dp(3))
                })
                return value
            }
            fpsValue = tile("FPS", "N/A")
            ramValue = tile("RAM", "—")
            cpuValue = tile("CPU", "—")
            gpuValue = tile("GPU", "N/A")
            addView(grid)
            addView(TextView(this@FloatingPanelService).apply {
                text = "BATTERY"; textSize = 10f; setTextColor(Color.LTGRAY)
                setPadding(dp(2), dp(8), 0, 0)
            })
            batteryValue = TextView(this@FloatingPanelService).apply {
                text = "—"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE); setPadding(dp(2), 0, 0, dp(7))
            }
            addView(batteryValue)
            addView(Button(this@FloatingPanelService).apply {
                text = "⚡  BOOST"; isAllCaps = false; setTextColor(Color.WHITE)
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.rgb(0, 111, 255), Color.rgb(0, 205, 240))).apply { cornerRadius = dp(10).toFloat() }
                setOnClickListener { launchSelectedGame() }
            }, LinearLayout.LayoutParams(-1, dp(42)))
            addView(TextView(this@FloatingPanelService).apply {
                text = "FPS/GPU N/A jika data perangkat tidak tersedia."
                textSize = 9f; setTextColor(Color.LTGRAY); setPadding(0, dp(6), 0, 0)
            })
            addView(TextView(this@FloatingPanelService).apply {
                text = "TUTUP PANEL"; textSize = 10f; setTextColor(Color.rgb(0, 220, 255))
                setPadding(0, dp(7), 0, 0); setOnClickListener { stopSelf() }
            })
        }
        card.visibility = View.GONE
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bubble, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(card, LinearLayout.LayoutParams(dp(220), -2).apply { topMargin = dp(7) })
        }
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
                MotionEvent.ACTION_MOVE -> {
                    params.x = px + (event.rawX - sx).toInt(); params.y = py + (event.rawY - sy).toInt()
                    try { wm.updateViewLayout(container, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (kotlin.math.abs(event.rawX - sx) < dp(6) && kotlin.math.abs(event.rawY - sy) < dp(6)) bubble.performClick()
                    true
                }
                else -> true
            }
        }
        root = container
        try { wm.addView(container, params) } catch (_: Exception) { root = null; stopSelf() }
    }

    private fun readCpuUsage(): Int? = try {
        RandomAccessFile("/proc/stat", "r").use { file ->
            val values = file.readLine().trim().split(Regex("\\s+")).drop(1).map { it.toLong() }
            if (values.size < 4) return null
            val idle = values[3] + values.getOrElse(4) { 0L }
            val total = values.sum()
            val old = previousCpu
            previousCpu = longArrayOf(total, idle)
            if (old == null) null else {
                val totalDelta = total - old[0]
                val idleDelta = idle - old[1]
                if (totalDelta <= 0L) null else (((totalDelta - idleDelta) * 100L) / totalDelta).toInt().coerceIn(0, 100)
            }
        }
    } catch (_: Exception) { null }

    private fun launchSelectedGame() {
        val pkg = targetPackage
        val launch = if (pkg.isNullOrBlank()) packageManager.getLaunchIntentForPackage(packageName)
            else packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val EXTRA_TARGET_PACKAGE = "nova_target_game_package" }
}