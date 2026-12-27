package com.abooda.audiocapture

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Live amplitude bars for the recording card. */
class WaveformView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val bars = FloatArray(Level.BARS)
    var active = false

    init {
        barPaint.shader = LinearGradient(
            0f, 0f, 0f, 120f,
            intArrayOf(0xFFFF6B78.toInt(), 0xFFB4243A.toInt()),
            null, Shader.TileMode.CLAMP
        )
    }

    fun update(values: FloatArray, isActive: Boolean) {
        values.copyInto(bars, 0, 0, minOf(values.size, bars.size))
        active = isActive
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val gap = 3f * resources.displayMetrics.density
        val barW = (w - gap * (bars.size - 1)) / bars.size
        barPaint.alpha = if (active) 255 else 70
        for (i in bars.indices) {
            val v = if (active) bars[i].coerceAtLeast(0.08f) else (0.18f + 0.5f * bars[i])
            val bh = (h * v).coerceAtLeast(barW * 0.8f)
            val left = i * (barW + gap)
            rect.set(left, h - bh, left + barW, h)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
        }
    }
}
