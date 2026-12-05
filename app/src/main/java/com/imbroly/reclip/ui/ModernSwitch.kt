package com.imbroly.reclip.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator

class ModernSwitch(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val trackRect = RectF()

    private var animProgress = 0f
    private var animator: ValueAnimator? = null

    var isChecked: Boolean = false
        private set

    var isDarkTheme: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    var onCheckedChangeListener: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    fun setChecked(checked: Boolean, animate: Boolean = true, notify: Boolean = false) {
        if (isChecked == checked && !notify) return
        isChecked = checked
        val target = if (checked) 1f else 0f
        animator?.cancel()
        if (animate) {
            animator = ValueAnimator.ofFloat(animProgress, target).apply {
                duration = 180L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    animProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = target
            invalidate()
        }
        if (notify) onCheckedChangeListener?.invoke(isChecked)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (52 * density).toInt()
        val h = (30 * density).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        if (event.action == MotionEvent.ACTION_UP) {
            setChecked(!isChecked, animate = true, notify = true)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 2 * density
        trackRect.set(pad, pad, width - pad, height - pad)
        val radius = trackRect.height() / 2f

        val offColor = if (isDarkTheme) Color.parseColor("#2A3847") else Color.parseColor("#CBD5E1")
        val onColor = Color.parseColor("#00E676")
        trackPaint.color = blendColor(offColor, onColor, animProgress)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        val thumbRadius = radius - 3 * density
        val minCx = trackRect.left + radius
        val maxCx = trackRect.right - radius
        val cx = minCx + (maxCx - minCx) * animProgress
        val cy = trackRect.centerY()
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
    }

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(c1) * inv + Color.red(c2) * ratio).toInt()
        val g = (Color.green(c1) * inv + Color.green(c2) * ratio).toInt()
        val b = (Color.blue(c1) * inv + Color.blue(c2) * ratio).toInt()
        return Color.rgb(r, g, b)
    }
}
