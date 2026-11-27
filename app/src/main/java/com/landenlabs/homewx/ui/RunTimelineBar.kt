// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.BarSlice
import com.landenlabs.homewx.data.RunState

/**
 * One hour of furnace/AC activity as a horizontal timeline: left edge = :00, right edge = :60.
 * Each [BarSlice] is drawn at its exact position (x = fraction x width), so the filled length is
 * the real run time regardless of how many polls landed in the hour. Faint ticks mark :15/:30/:45;
 * the part of the current hour that hasn't happened yet stays blank.
 */
class RunTimelineBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var slices: List<BarSlice> = emptyList()
    private var elapsedFraction = 1f

    private val trackPaint = fill(R.color.nest_bar_track)
    private val heatPaint = fill(R.color.nest_heating)
    private val coolPaint = fill(R.color.nest_cooling)
    private val unknownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.nest_unknown)
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val tickPaint = fill(R.color.divider)

    private fun fill(colorRes: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, colorRes)
        style = Paint.Style.FILL
    }

    fun setSlices(slices: List<BarSlice>, elapsedFraction: Float) {
        this.slices = slices
        this.elapsedFraction = elapsedFraction
        contentDescription = describe()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(0f, 0f, w * elapsedFraction, h, trackPaint)
        for (slice in slices) {
            val left = slice.startFraction * w
            val right = slice.endFraction * w
            when (slice.state) {
                RunState.HEATING -> canvas.drawRect(left, 0f, right, h, heatPaint)
                RunState.COOLING -> canvas.drawRect(left, 0f, right, h, coolPaint)
                RunState.UNKNOWN -> drawHatch(canvas, left, right, h)
                RunState.IDLE -> Unit // the track already shows idle
            }
        }
        val tickWidth = resources.displayMetrics.density
        for (quarter in 1..3) {
            if (quarter / 4f > elapsedFraction) break // nothing drawn past "now" in the current hour
            val x = w * quarter / 4f
            canvas.drawRect(x - tickWidth / 2, 0f, x + tickWidth / 2, h * 0.25f, tickPaint)
        }
    }

    /** Diagonal hatching = "no data", so a poll outage never reads as "furnace off". */
    private fun drawHatch(canvas: Canvas, left: Float, right: Float, h: Float) {
        if (right - left < 1f) return
        canvas.save()
        canvas.clipRect(left, 0f, right, h)
        val step = 6 * resources.displayMetrics.density
        var x = left - h
        while (x < right) {
            canvas.drawLine(x, h, x + h, 0f, unknownPaint)
            x += step
        }
        canvas.restore()
    }

    private fun describe(): String {
        val heatMin = slices.filter { it.state == RunState.HEATING }.sumOf { ((it.endFraction - it.startFraction) * 60).toDouble() }
        val coolMin = slices.filter { it.state == RunState.COOLING }.sumOf { ((it.endFraction - it.startFraction) * 60).toDouble() }
        return buildString {
            append("Heating ${heatMin.toInt()} minutes")
            if (coolMin > 0) append(", cooling ${coolMin.toInt()} minutes")
        }
    }
}
