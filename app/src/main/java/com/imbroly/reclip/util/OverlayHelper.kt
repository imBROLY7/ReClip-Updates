package com.imbroly.reclip.util

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

object OverlayHelper {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE

    fun vibrateShort(context: Context, durationMs: Long = 50L) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(durationMs)
            }
        } catch (_: Throwable) { }
    }

    /**
     * Floating overlay banner rendered on TYPE_APPLICATION_OVERLAY so Game Genie / Game Turbo
     * on ROG Phone, RedMagic, Nubia etc. CANNOT suppress it like system Toasts.
     */
    fun showFloatingBanner(context: Context, message: String, isError: Boolean = false) {
        mainHandler.post {
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val density = context.resources.displayMetrics.density

                val banner = TextView(context).apply {
                    text = message
                    setTextColor(Color.WHITE)
                    textSize = 13.5f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    val hPad = (16 * density).toInt()
                    val vPad = (10 * density).toInt()
                    setPadding(hPad, vPad, hPad, vPad)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 24 * density
                        setColor(Color.parseColor("#E6101820"))
                        setStroke(
                            (1.5f * density).toInt(),
                            Color.parseColor(if (isError) "#FF4D4F" else "#00E676")
                        )
                    }
                    alpha = 0f
                }

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (56 * density).toInt()
                }

                wm.addView(banner, params)
                banner.animate().alpha(1f).setDuration(180L).start()

                mainHandler.postDelayed({
                    banner.animate().alpha(0f).setDuration(250L).withEndAction {
                        try {
                            wm.removeView(banner)
                        } catch (_: Throwable) { }
                    }.start()
                }, 2500L)
            } catch (_: Throwable) { }
        }
    }

    fun clampToScreen(
        context: Context,
        x: Int,
        y: Int,
        viewWidth: Int,
        viewHeight: Int
    ): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val maxX = (dm.widthPixels - viewWidth).coerceAtLeast(0)
        val maxY = (dm.heightPixels - viewHeight).coerceAtLeast(0)
        return Pair(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
    }
}
