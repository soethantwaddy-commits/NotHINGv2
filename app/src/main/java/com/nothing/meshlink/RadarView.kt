package com.nothing.meshlink

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Color
import android.view.View
import android.os.SystemClock
import kotlin.math.cos
import kotlin.math.sin

class RadarView(context: Context) : View(context) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeHelper.border
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val brightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeHelper.mint
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeHelper.textPrimary
        style = Paint.Style.FILL
    }
    private val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeHelper.gray
        textAlign = Paint.Align.CENTER
        textSize = dp(10f)
    }
    var scanning = false
        private set
    var connected = false
        private set
    private var peerCount = 0
    private var connectedPeerName: String? = null

    fun setState(isScanning: Boolean, isConnected: Boolean, count: Int, peerName: String? = null) {
        scanning = isScanning
        connected = isConnected
        peerCount = count
        connectedPeerName = peerName?.take(32)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) * 0.43f).coerceAtLeast(dp(70f))
        val rings = floatArrayOf(0.28f, 0.52f, 0.76f, 1f)
        rings.forEachIndexed { index, factor ->
            canvas.drawCircle(cx, cy, radius * factor, if (index == 3) brightPaint else linePaint)
        }
        canvas.drawLine(cx - radius, cy, cx + radius, cy, linePaint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, linePaint)

        if (scanning) {
            val angle = (SystemClock.uptimeMillis() % 2600L) / 2600f * 360f
            val sweep = Path().apply {
                moveTo(cx, cy)
                val end = Math.toRadians(angle.toDouble())
                lineTo(cx + cos(end).toFloat() * radius, cy + sin(end).toFloat() * radius)
                val start = Math.toRadians((angle - 34f).toDouble())
                lineTo(cx + cos(start).toFloat() * radius, cy + sin(start).toFloat() * radius)
                close()
            }
            val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(30, Color.red(ThemeHelper.textPrimary), Color.green(ThemeHelper.textPrimary), Color.blue(ThemeHelper.textPrimary))
                style = Paint.Style.FILL
            }
            canvas.drawPath(sweep, sweepPaint)
            canvas.drawLine(
                cx, cy,
                cx + cos(Math.toRadians(angle.toDouble())).toFloat() * radius,
                cy + sin(Math.toRadians(angle.toDouble())).toFloat() * radius,
                brightPaint
            )
            postInvalidateDelayed(32L)
        }

        if (connected) {
            canvas.drawCircle(cx, cy, dp(7f), fillPaint)
            canvas.drawCircle(cx + radius * 0.62f, cy - radius * 0.48f, dp(6f), fillPaint)
            canvas.drawCircle(cx + radius * 0.62f, cy - radius * 0.48f, dp(13f), linePaint)
            val isMyanmar = context.getSharedPreferences("nothing_prefs", Context.MODE_PRIVATE)
                .getString("app_lang", "en-GB") == "my"
            canvas.drawText(if (isMyanmar) "သင်" else "YOU", cx, cy + dp(24f), mutedPaint)
            canvas.drawText(
                connectedPeerName?.take(10) ?: if (isMyanmar) "ချိတ်ဆက်" else "CONNECTED",
                cx + radius * 0.55f,
                cy - radius * 0.48f - dp(17f),
                mutedPaint
            )
        } else if (peerCount > 0) {
            val points = minOf(peerCount, 8)
            repeat(points) { index ->
                val angle = Math.toRadians((index * (360f / points) - 55f).toDouble())
                val x = cx + cos(angle).toFloat() * radius * 0.72f
                val y = cy + sin(angle).toFloat() * radius * 0.72f
                canvas.drawCircle(x, y, dp(5f), fillPaint)
                canvas.drawCircle(x, y, dp(11f), linePaint)
            }
            canvas.drawCircle(cx, cy, dp(5f), fillPaint)
        } else {
            canvas.drawCircle(cx, cy, dp(5f), fillPaint)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
