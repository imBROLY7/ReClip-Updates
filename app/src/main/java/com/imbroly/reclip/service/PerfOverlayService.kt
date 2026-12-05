package com.imbroly.reclip.service

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.imbroly.reclip.shizuku.ShizukuFpsManager
import com.imbroly.reclip.util.LangManager
import com.imbroly.reclip.util.OverlayHelper
import com.imbroly.reclip.util.PrefsManager
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.roundToInt

class PerfOverlayService : Service() {

    companion object {
        const val ACTION_REFRESH_STYLE = "com.imbroly.reclip.PERF_REFRESH_STYLE"
        const val CHANNEL_ID = "reclip_perf_channel"
        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: PrefsManager
    private lateinit var overlayView: TextView
    private lateinit var params: WindowManager.LayoutParams

    private val handler = Handler(Looper.getMainLooper())
    private var prevCpuTotal = 0L
    private var prevCpuIdle = 0L

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            updateStats()
            handler.postDelayed(this, 800L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = PrefsManager(this)
        ShizukuFpsManager.bindIfReady()

        startForegroundNotification()
        createOverlay()
        handler.post(updateRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_STYLE && ::overlayView.isInitialized) {
            applyStyleAndFlags()
            updateStats()
        }
        // START_NOT_STICKY prevents ghost state if Game Turbo / Game Genie kills the process
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayView.isInitialized) {
            overlayView.post {
                val (cx, cy) = OverlayHelper.clampToScreen(
                    this, params.x, params.y,
                    overlayView.width.coerceAtLeast(100),
                    overlayView.height.coerceAtLeast(40)
                )
                params.x = cx
                params.y = cy
                try { wm.updateViewLayout(overlayView, params) } catch (_: Throwable) {}
                updateStats()
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(updateRunnable)
        try {
            if (::overlayView.isInitialized) wm.removeView(overlayView)
        } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "ReClip Perf Monitor", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ReClip Perf/FPS")
            .setContentText("Real-time performance overlay active")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setOngoing(true)
            .build()
        startForeground(202, notif)
    }

    private fun createOverlay() {
        val density = resources.displayMetrics.density
        overlayView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setShadowLayer(3f * density, 1f, 1f, Color.BLACK)
        }

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            buildFlags(),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (16 * density).toInt()
            y = (28 * density).toInt()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f

        overlayView.setOnTouchListener { _, event ->
            if (prefs.perfClickThroughLocked) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        val (cx, cy) = OverlayHelper.clampToScreen(
                            this, startX + dx, startY + dy,
                            overlayView.width, overlayView.height
                        )
                        params.x = cx
                        params.y = cy
                        try { wm.updateViewLayout(overlayView, params) } catch (_: Throwable) {}
                    }
                    true
                }
                else -> false
            }
        }

        applyStyleAndFlags()
        wm.addView(overlayView, params)
    }

    private fun buildFlags(): Int {
        var f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (prefs.perfClickThroughLocked) {
            f = f or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return f
    }

    private fun applyStyleAndFlags() {
        val density = resources.displayMetrics.density
        val mode = prefs.perfLayoutMode
        val baseSp = prefs.perfTextSizeSp.toFloat()

        overlayView.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp)
        if (mode == 0 || mode == 2) {
            overlayView.isSingleLine = true
            overlayView.maxLines = 1
        } else {
            overlayView.isSingleLine = false
            overlayView.maxLines = 10
        }

        if (mode == 2) {
            // Transparent / No background mode: crisp text + shadow only
            overlayView.background = null
            overlayView.setPadding((4 * density).toInt(), (2 * density).toInt(), (4 * density).toInt(), (2 * density).toInt())
            overlayView.setShadowLayer(4f * density, 1.5f, 1.5f, Color.BLACK)
        } else {
            val alphaInt = ((prefs.perfBgOpacityPercent / 100f) * 230f).roundToInt().coerceIn(0, 230)
            val hPad = (8 * density).toInt()
            val vPad = (4 * density).toInt()
            overlayView.setPadding(hPad, vPad, hPad, vPad)
            overlayView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10 * density
                setColor(Color.argb(alphaInt, 11, 17, 23))
                setStroke((1 * density).toInt(), Color.argb((alphaInt + 25).coerceAtMost(255), 0, 230, 118))
            }
        }

        params.flags = buildFlags()
        try {
            if (overlayView.isAttachedToWindow) wm.updateViewLayout(overlayView, params)
        } catch (_: Throwable) {}
    }

    private fun updateStats() {
        val lang = prefs.appLang
        val sep = if (prefs.perfLayoutMode == 1) "\n" else " | "
        val sb = SpannableStringBuilder()

        fun appendMetric(label: String, value: String, color: Int) {
            if (sb.isNotEmpty()) sb.append(sep)
            sb.append(label)
            val start = sb.length
            sb.append(value)
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        if (prefs.showFps) {
            val realFps = ShizukuFpsManager.readRealFps()
            if (realFps >= 0f) {
                val fpsInt = realFps.roundToInt()
                val color = when {
                    fpsInt >= 50 -> Color.parseColor("#00E676")
                    fpsInt >= 30 -> Color.parseColor("#FFD600")
                    else -> Color.parseColor("#FF4D4F")
                }
                appendMetric("FPS: ", "$fpsInt", color)
            } else {
                appendMetric("", LangManager.t(lang, "shizuku_req"), Color.parseColor("#FFAB40"))
            }
        }

        if (prefs.showCpu) {
            val cpu = readCpuUsage()
            val color = loadColor(cpu, 60, 85)
            appendMetric("CPU: ", "$cpu%", color)
        }

        if (prefs.showGpu) {
            val gpu = readGpuUsage()
            val color = loadColor(gpu, 65, 88)
            appendMetric("GPU: ", "$gpu%", color)
        }

        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (prefs.showBatTemp) {
            val temp = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
            val color = when {
                temp >= 43f -> Color.parseColor("#FF4D4F")
                temp >= 39f -> Color.parseColor("#FFD600")
                else -> Color.parseColor("#00E676")
            }
            appendMetric("Bat: ", String.format("%.1f°C", temp), color)
        }

        if (prefs.showBatLevel) {
            val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else 0
            val color = if (pct <= 20) Color.parseColor("#FF4D4F") else Color.parseColor("#FFD600")
            appendMetric("⚡", "$pct%", color)
        }

        if (prefs.showRamFree || prefs.showRamUsed) {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val freeGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
            val usedGb = (mi.totalMem - mi.availMem) / (1024.0 * 1024.0 * 1024.0)
            if (prefs.showRamFree) {
                appendMetric("RAM Free: ", String.format("%.1fG", freeGb), Color.parseColor("#00E676"))
            }
            if (prefs.showRamUsed) {
                appendMetric("Used: ", String.format("%.1fG", usedGb), Color.parseColor("#FFD600"))
            }
        }

        if (sb.isEmpty()) sb.append("ReClip Perf")
        overlayView.text = sb

        // Auto-fit single-line bar on narrow Portrait screens so it never wraps or clips
        if (prefs.perfLayoutMode != 1) {
            val maxAllowedWidth = (resources.displayMetrics.widthPixels * 0.94f)
            var currentSp = prefs.perfTextSizeSp.toFloat()
            overlayView.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSp)
            while (currentSp > 6f && overlayView.paint.measureText(sb.toString()) + overlayView.paddingLeft + overlayView.paddingRight > maxAllowedWidth) {
                currentSp -= 0.5f
                overlayView.setTextSize(TypedValue.COMPLEX_UNIT_SP, currentSp)
            }
        }
    }

    private fun loadColor(valPct: Int, warn: Int, high: Int): Int = when {
        valPct >= high -> Color.parseColor("#FF4D4F")
        valPct >= warn -> Color.parseColor("#FFD600")
        else -> Color.parseColor("#00E676")
    }

    private fun readCpuUsage(): Int {
        return try {
            val reader = RandomAccessFile("/proc/stat", "r")
            val line = reader.readLine()
            reader.close()
            val toks = line.trim().split(Regex("\\s+"))
            val idle = toks[4].toLong() + toks.getOrElse(5) { "0" }.toLong()
            val total = toks.drop(1).take(7).sumOf { it.toLongOrNull() ?: 0L }
            val diffTotal = (total - prevCpuTotal).coerceAtLeast(1L)
            val diffIdle = (idle - prevCpuIdle).coerceAtLeast(0L)
            prevCpuTotal = total
            prevCpuIdle = idle
            (((diffTotal - diffIdle) * 100L) / diffTotal).toInt().coerceIn(0, 100)
        } catch (_: Throwable) {
            0
        }
    }

    private fun readGpuUsage(): Int {
        val paths = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/devices/platform/mali/utilization"
        )
        for (p in paths) {
            try {
                val txt = java.io.File(p).readText().trim().replace("%", "").trim()
                val v = txt.toIntOrNull()
                if (v != null) return v.coerceIn(0, 100)
            } catch (_: Throwable) {}
        }
        return 0
    }
}
