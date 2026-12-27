package com.abooda.audiocapture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** Two-thumb range selector used for trimming. */
class TrimBar @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    private val d = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF232C39.toInt() }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E6BFF.toInt() }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2E6BFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f * d
    }

    private var duration = 0L
    private var startMs = 0L
    private var endMs = 0L
    private var dragging = 0

    var onChanged: (() -> Unit)? = null

    fun setDuration(total: Long) {
        duration = total.coerceAtLeast(0L)
        startMs = 0L
        endMs = duration
        invalidate()
    }

    fun start(): Long = startMs
    fun end(): Long = if (duration > 0 && endMs <= 0) duration else endMs
    fun isFullRange(): Boolean = start() <= 500L && (duration - end()) <= 500L

    private fun pad() = 12f * d
    private fun usable() = (width - 2 * pad()).coerceAtLeast(1f)
    private fun xFor(ms: Long): Float = pad() + usable() * (ms.toFloat() / duration.toFloat())
    private fun msFor(x: Float): Long =
        (((x - pad()) / usable()).coerceIn(0f, 1f) * duration).toLong()

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val r = 3f * d
        val left = pad()
        val right = width - pad()
        canvas.drawRoundRect(left, cy - r, right, cy + r, r, r, trackPaint)
        if (duration > 0) {
            val sx = xFor(start())
            val ex = xFor(end())
            canvas.drawRoundRect(sx, cy - r, ex, cy + r, r, r, selPaint)
            drawThumb(canvas, sx, cy)
            drawThumb(canvas, ex, cy)
        }
    }

    private fun drawThumb(canvas: Canvas, x: Float, cy: Float) {
        canvas.drawCircle(x, cy, 10f * d, thumbPaint)
        canvas.drawCircle(x, cy, 8.5f * d, ringPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (duration <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val sx = xFor(start())
                val ex = xFor(end())
                dragging = if (abs(event.x - sx) <= abs(event.x - ex)) 1 else 2
                moveTo(event.x)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> moveTo(event.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = 0
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun moveTo(x: Float) {
        val ms = msFor(x)
        val minGap = 1000L
        if (dragging == 1) {
            startMs = ms.coerceIn(0L, (endMs - minGap).coerceAtLeast(0L))
        } else if (dragging == 2) {
            endMs = ms.coerceIn((startMs + minGap).coerceAtMost(duration), duration)
        }
        invalidate()
        onChanged?.invoke()
    }
}
