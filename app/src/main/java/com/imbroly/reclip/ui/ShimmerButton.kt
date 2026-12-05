package com.imbroly.reclip.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatTextView

class ShimmerButton(context: Context) : AppCompatTextView(context) {
    private val density = resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shimmerMatrix = Matrix()
    private val boundsRect = RectF()
    private var shimmerOffset = -1f
    private var animator: ValueAnimator? = null

    init {
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#04120A"))
        textSize = 15f
        setTypeface(null, android.graphics.Typeface.BOLD)
        val vPad = (14 * density).toInt()
        val hPad = (16 * density).toInt()
        setPadding(hPad, vPad, hPad, vPad)
        isClickable = true
        isFocusable = true
    }

    fun startShimmer() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(-0.6f, 1.8f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                shimmerOffset = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopShimmer() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startShimmer()
    }

    override fun onDetachedFromWindow() {
        stopShimmer()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = 14 * density
        boundsRect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(boundsRect, radius, radius, bgPaint)

        if (width > 0 && shimmerOffset in -0.5f..1.4f) {
            val bandWidth = width * 0.35f
            val shader = LinearGradient(
                0f, 0f, bandWidth, height.toFloat() * 0.4f,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(120, 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            shimmerMatrix.reset()
            shimmerMatrix.setTranslate(shimmerOffset * width - bandWidth / 2f, 0f)
            shader.setLocalMatrix(shimmerMatrix)
            shimmerPaint.shader = shader
            canvas.drawRoundRect(boundsRect, radius, radius, shimmerPaint)
        }
        super.onDraw(canvas)
    }
}
