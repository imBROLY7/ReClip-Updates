package com.imbroly.reclip.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

class ModernSlider(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val bgTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val activeTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(4 * density, 0f, 1 * density, Color.argb(90, 0, 0, 0))
    }
    private val rect = RectF()

    var minValue: Int = 0
    var maxValue: Int = 100
    var value: Int = 50
        set(v) {
            field = v.coerceIn(minValue, maxValue)
            invalidate()
        }

    var isDarkTheme: Boolean = true
        set(v) {
            field = v
            invalidate()
        }

    var onValueChanged: ((Int, Boolean) -> Unit)? = null

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (38 * density).toInt()
        setMeasuredDimension(w, h)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, fromUser = true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromTouch(event.x, fromUser = true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromTouch(event.x, fromUser = true)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, fromUser: Boolean) {
        val pad = 12 * density
        val usable = (width - 2 * pad).coerceAtLeast(1f)
        val ratio = ((x - pad) / usable).coerceIn(0f, 1f)
        val newVal = (minValue + ratio * (maxValue - minValue)).toInt()
        if (newVal != value) {
            value = newVal
            onValueChanged?.invoke(value, fromUser)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 12 * density
        val trackHeight = 6 * density
        val cy = height / 2f
        val left = pad
        val right = width - pad
        val ratio = if (maxValue > minValue) {
            (value - minValue).toFloat() / (maxValue - minValue).toFloat()
        } else 0f
        val thumbX = left + (right - left) * ratio

        bgTrackPaint.color = if (isDarkTheme) Color.parseColor("#2A3847") else Color.parseColor("#CBD5E1")
        rect.set(left, cy - trackHeight / 2f, right, cy + trackHeight / 2f)
        canvas.drawRoundRect(rect, trackHeight / 2f, trackHeight / 2f, bgTrackPaint)

        rect.set(left, cy - trackHeight / 2f, thumbX, cy + trackHeight / 2f)
        canvas.drawRoundRect(rect, trackHeight / 2f, trackHeight / 2f, activeTrackPaint)

        canvas.drawCircle(thumbX, cy, 10 * density, thumbPaint)
    }
}
