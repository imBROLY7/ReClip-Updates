package com.imbroly.reclip.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.imbroly.reclip.util.LangManager
import com.imbroly.reclip.util.OverlayHelper
import com.imbroly.reclip.util.PrefsManager
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.abs

class TranslateOverlayService : Service() {

    companion object {
        const val ACTION_START = "com.imbroly.reclip.TRANSLATE_START"
        const val ACTION_REFRESH_UI = "com.imbroly.reclip.TRANSLATE_REFRESH_UI"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val CHANNEL_ID = "reclip_translate_channel"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: PrefsManager
    private lateinit var pillView: LinearLayout
    private lateinit var pillParams: WindowManager.LayoutParams

    private var dropdownView: LinearLayout? = null
    private var resultCardView: View? = null
    private var mediaProjection: MediaProjection? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoCloseMenuRunnable = Runnable { closeDropdown() }
    private val worker = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = PrefsManager(this)
        startForegroundNotification()
        createPillBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REFRESH_UI -> {
                if (::pillView.isInitialized) {
                    pillView.alpha = prefs.translateBubbleOpacityPercent / 100f
                }
            }
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (code == Activity.RESULT_OK && data != null && mediaProjection == null) {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = mpm.getMediaProjection(code, data)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        closeDropdown()
        if (::pillView.isInitialized) {
            pillView.post {
                val (cx, cy) = OverlayHelper.clampToScreen(
                    this, pillParams.x, pillParams.y,
                    pillView.width.coerceAtLeast(100),
                    pillView.height.coerceAtLeast(60)
                )
                pillParams.x = cx
                pillParams.y = cy
                try { wm.updateViewLayout(pillView, pillParams) } catch (_: Throwable) {}
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        closeDropdown()
        dismissResultCard()
        try { mediaProjection?.stop() } catch (_: Throwable) {}
        worker.shutdownNow()
        try { if (::pillView.isInitialized) wm.removeView(pillView) } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "ReClip Screen Translate", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("ReClip Translate")
            .setContentText("Screen Translate bubble active")
            .setSmallIcon(android.R.drawable.ic_menu_sort_alphabetically)
            .setOngoing(true)
            .build()
        startForeground(203, notif)
    }

    private fun createPillBubble() {
        val density = resources.displayMetrics.density
        pillView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26 * density
                setColor(Color.parseColor("#E6101820"))
                setStroke((2 * density).toInt(), Color.parseColor("#00E676"))
            }
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        }

        val iconBtn = TextView(this).apply {
            text = "文A"
            setTextColor(Color.parseColor("#00E676"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            val sz = (40 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams((1 * density).toInt(), (24 * density).toInt()).apply {
                marginStart = (2 * density).toInt()
                marginEnd = (2 * density).toInt()
            }
        }

        val arrowBtn = TextView(this).apply {
            text = "▾"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams((28 * density).toInt(), (40 * density).toInt())
        }

        pillView.addView(iconBtn)
        pillView.addView(divider)
        pillView.addView(arrowBtn)

        pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (20 * density).toInt()
            y = (280 * density).toInt()
        }

        attachPillTouch(iconBtn) { triggerScreenTranslate() }
        attachPillTouch(arrowBtn) { toggleDropdown() }

        pillView.alpha = prefs.translateBubbleOpacityPercent / 100f
        wm.addView(pillView, pillParams)
    }

    private fun attachPillTouch(target: View, onTap: () -> Unit) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = pillParams.x
                    startY = pillParams.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (!prefs.translateBubbleLocked && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        closeDropdown()
                        val (cx, cy) = OverlayHelper.clampToScreen(
                            this, startX + dx, startY + dy,
                            pillView.width, pillView.height
                        )
                        pillParams.x = cx
                        pillParams.y = cy
                        try { wm.updateViewLayout(pillView, pillParams) } catch (_: Throwable) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) onTap()
                    true
                }
                else -> false
            }
        }
    }

    private fun toggleDropdown() {
        if (dropdownView != null) {
            closeDropdown()
            return
        }
        val density = resources.displayMetrics.density
        val lang = prefs.appLang

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (8 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(Color.parseColor("#F2141D26"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#00E676"))
            }
        }

        fun addMenuBtn(label: String, color: Int = Color.WHITE, onClick: () -> Unit) {
            val tv = TextView(this).apply {
                text = label
                textSize = 13.5f
                setTextColor(color)
                val hp = (16 * density).toInt()
                val vp = (9 * density).toInt()
                setPadding(hp, vp, hp, vp)
                setOnClickListener {
                    closeDropdown()
                    onClick()
                }
            }
            card.addView(tv)
        }

        addMenuBtn("🌐 " + LangManager.t(lang, "tr_full"), Color.parseColor("#00E676")) {
            triggerScreenTranslate()
        }
        addMenuBtn(
            if (prefs.translateBubbleLocked) "🔓 Unlock" else "🔒 " + LangManager.t(lang, "tr_lock")
        ) {
            prefs.translateBubbleLocked = !prefs.translateBubbleLocked
        }
        addMenuBtn("✕ " + LangManager.t(lang, "tr_close"), Color.parseColor("#FF4D4F")) {
            stopSelf()
        }

        card.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val menuW = card.measuredWidth
        val menuH = card.measuredHeight
        val dm = resources.displayMetrics
        val gap = (6 * density).toInt()

        // Strict absolute Gravity.TOP | Gravity.START anchored directly to bubble (fixes ROG Phone center jump)
        var mx = pillParams.x
        if (mx + menuW > dm.widthPixels - gap) {
            mx = (dm.widthPixels - menuW - gap).coerceAtLeast(gap)
        }
        var my = pillParams.y + pillView.height + gap
        if (my + menuH > dm.heightPixels - gap) {
            my = (pillParams.y - menuH - gap).coerceAtLeast(gap)
        }

        val menuParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = mx
            y = my
        }

        dropdownView = card
        wm.addView(card, menuParams)
        mainHandler.removeCallbacks(autoCloseMenuRunnable)
        mainHandler.postDelayed(autoCloseMenuRunnable, 5000L)
    }

    private fun closeDropdown() {
        mainHandler.removeCallbacks(autoCloseMenuRunnable)
        dropdownView?.let {
            try { wm.removeView(it) } catch (_: Throwable) {}
        }
        dropdownView = null
    }

    private fun triggerScreenTranslate() {
        // Hide menu, previous result, and bubble BEFORE capture so OCR never translates its own UI
        closeDropdown()
        dismissResultCard()
        pillView.visibility = View.INVISIBLE

        mainHandler.postDelayed({
            captureAndTranslate()
        }, 120L)
    }

    private fun captureAndTranslate() {
        val proj = mediaProjection
        if (proj == null) {
            pillView.visibility = View.VISIBLE
            OverlayHelper.showFloatingBanner(this, "⚠️ Screen capture permission needed", isError = true)
            return
        }

        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        var vd: VirtualDisplay? = null

        try {
            vd = proj.createVirtualDisplay(
                "ReClipTranslateCapture", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, mainHandler
            )
        } catch (_: Throwable) {
            pillView.visibility = View.VISIBLE
            reader.close()
            return
        }

        mainHandler.postDelayed({
            val img = reader.acquireLatestImage()
            vd?.release()
            pillView.visibility = View.VISIBLE

            if (img == null) {
                reader.close()
                return@postDelayed
            }

            try {
                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * w
                val bmp = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bmp, 0, 0, w, h)
                bmp.recycle()
                img.close()
                reader.close()

                runOcrAndTranslate(cropped)
            } catch (_: Throwable) {
                try { img.close() } catch (_: Throwable) {}
                reader.close()
            }
        }, 180L)
    }

    private fun getRecognizerForSource(srcLang: String): TextRecognizer = when (srcLang) {
        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        "hi" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun runOcrAndTranslate(bitmap: Bitmap) {
        val recognizer = getRecognizerForSource(prefs.translateSourceLang)
        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { visionText ->
                bitmap.recycle()
                val raw = visionText.text.trim()
                if (raw.isEmpty()) {
                    OverlayHelper.showFloatingBanner(this, "No text detected", isError = true)
                    return@addOnSuccessListener
                }
                translateText(raw)
            }
            .addOnFailureListener {
                bitmap.recycle()
                OverlayHelper.showFloatingBanner(this, "OCR failed", isError = true)
            }
    }

    private fun translateText(text: String) {
        val src = prefs.translateSourceLang
        val tgt = prefs.translateTargetLang

        if (prefs.translateUseOnline) {
            worker.execute {
                val online = translateGoogleOnline(text, src, tgt)
                if (online != null) {
                    mainHandler.post { showResultCard(online) }
                } else {
                    // Automatic graceful fallback to ML Kit offline
                    mainHandler.post { translateOfflineMlKit(text, src, tgt) }
                }
            }
        } else {
            translateOfflineMlKit(text, src, tgt)
        }
    }

    private fun translateGoogleOnline(text: String, src: String, tgt: String): String? {
        return try {
            val sl = if (src == "auto") "auto" else src
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tgt&dt=t&q=$encoded")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 4500
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().readText()
            val outer = JSONArray(body).getJSONArray(0)
            val sb = StringBuilder()
            for (i in 0 until outer.length()) {
                sb.append(outer.getJSONArray(i).getString(0))
            }
            sb.toString().trim().ifEmpty { null }
        } catch (_: Throwable) {
            null
        }
    }

    private fun translateOfflineMlKit(text: String, src: String, tgt: String) {
        val mlSrc = TranslateLanguage.fromLanguageTag(if (src == "auto") "en" else src) ?: TranslateLanguage.ENGLISH
        val mlTgt = TranslateLanguage.fromLanguageTag(tgt) ?: TranslateLanguage.ARABIC
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(mlSrc)
            .setTargetLanguage(mlTgt)
            .build()
        val translator = Translation.getClient(options)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                translator.translate(text)
                    .addOnSuccessListener { translated -> showResultCard(translated) }
                    .addOnFailureListener {
                        OverlayHelper.showFloatingBanner(this, "Offline pack missing", isError = true)
                    }
            }
            .addOnFailureListener {
                OverlayHelper.showFloatingBanner(this, "Offline pack download required", isError = true)
            }
    }

    private fun showResultCard(translated: String) {
        dismissResultCard()
        val density = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(Color.parseColor("#F0141D26"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#00E676"))
            }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (220 * density).toInt()
            )
        }

        val tv = TextView(this).apply {
            text = translated
            setTextColor(Color.WHITE)
            textSize = 14f
            if (LangManager.isRtl(prefs.translateTargetLang)) {
                textDirection = View.TEXT_DIRECTION_RTL
                gravity = Gravity.END
            }
        }
        scroll.addView(tv)
        container.addView(scroll)

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#00E676"))
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.END
            setPadding(0, (8 * density).toInt(), 0, 0)
            setOnClickListener { dismissResultCard() }
        }
        container.addView(closeBtn)

        val lp = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.85f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayHelper.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (64 * density).toInt()
        }

        resultCardView = container
        wm.addView(container, lp)
    }

    private fun dismissResultCard() {
        resultCardView?.let {
            try { wm.removeView(it) } catch (_: Throwable) {}
        }
        resultCardView = null
    }
}
