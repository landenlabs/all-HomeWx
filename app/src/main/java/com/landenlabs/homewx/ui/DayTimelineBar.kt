// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.landenlabs.homewx.weather.SunTimes
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * A thin 24-hour bar across the top of the weather panel: left edge = midnight, right edge = the
 * next midnight. Night is dark, the sunrise-to-sunset span is bright, faint ticks mark every
 * 3 hours, and a red tick marks the current time (only when the bar shows today). Ported from
 * the DayBarView in the mac-widget-time project, using the same colors.
 */
class DayTimelineBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var sunriseFraction: Float? = null
    private var sunsetFraction: Float? = null
    private var alwaysDay = false
    private var nowFraction: Float? = null

    private val density = resources.displayMetrics.density
    private val nightPaint = fill(Color.argb(199, 0, 0, 0))        // black @ 0.78
    private val dayPaint = fill(Color.argb(140, 255, 255, 255))    // white @ 0.55
    private val tickPaint = fill(Color.argb(115, 255, 255, 255))   // white @ 0.45
    private val nowPaint = fill(Color.RED)
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(46, 255, 255, 255)                      // white @ 0.18
        style = Paint.Style.STROKE
        strokeWidth = density * 0.5f
    }
    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    /** [sun] is for the day being shown; [nowMillis] is null when that day isn't today. */
    fun bind(sun: SunTimes, nowMillis: Long?) {
        sunriseFraction = sun.sunriseMillis?.let(::dayFraction)
        sunsetFraction = sun.sunsetMillis?.let(::dayFraction)
        alwaysDay = sun.alwaysDay
        nowFraction = nowMillis?.let(::dayFraction)
        contentDescription = listOfNotNull(
            sun.sunriseMillis?.let { "Sunrise ${timeFormat.format(Date(it))}" },
            sun.sunsetMillis?.let { "sunset ${timeFormat.format(Date(it))}" }
        ).joinToString(", ")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawRect(0f, 0f, w, h, if (alwaysDay) dayPaint else nightPaint)
        val rise = sunriseFraction
        val set = sunsetFraction
        if (rise != null && set != null) {
            canvas.drawRect(minOf(rise, set) * w, 0f, maxOf(rise, set) * w, h, dayPaint)
        }

        // 3-hour ticks: every 1/8th of the bar, 45% of its height, vertically centered.
        val tickHalf = density / 2f
        for (i in 1 until 8) {
            val x = w * i / 8f
            canvas.drawRect(x - tickHalf, h * 0.275f, x + tickHalf, h * 0.725f, tickPaint)
        }

        nowFraction?.let { f ->
            val nowWidth = 2f * density
            val left = (f * w - nowWidth / 2f).coerceIn(0f, w - nowWidth)
            canvas.drawRect(left, 0f, left + nowWidth, h, nowPaint)
        }

        val inset = outlinePaint.strokeWidth / 2f
        canvas.drawRect(inset, inset, w - inset, h - inset, outlinePaint)
    }

    /** Wall-clock position within its local day, 0 = midnight, like the Swift widget's. */
    private fun dayFraction(millis: Long): Float {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        val secs = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
        return secs / 86_400f
    }
}
