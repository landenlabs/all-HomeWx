// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.NestHvacStatus
import com.landenlabs.homewx.data.NestSample
import com.landenlabs.homewx.data.NestThermostat
import com.landenlabs.homewx.data.RunSegment
import com.landenlabs.homewx.data.RunState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Nest thermostat strip chart: indoor temperature (solid yellow line, same color as the Govee
 * sensor charts), heat/cool setpoint (dashed *stepped* lines - a setpoint jumps, it doesn't ramp),
 * and translucent vertical bands behind both while the furnace (orange) or AC (blue) runs.
 *
 * The bands are a 0/1 stepped, filled series on a hidden right axis fixed to 0..1, so they pan and
 * zoom with the chart for free. They come from the same [RunSegment]s as the hourly table's bars,
 * so the chart and the table always agree.
 */
class NestChartView(private val context: Context) {

    private val hourOnlyFormat = SimpleDateFormat("h a", Locale.getDefault())
    private val xAxisValueFormatter = object : ValueFormatter() {
        override fun getFormattedValue(value: Float): String = hourOnlyFormat.format(Date(value.toLong() * 1000L))
    }

    private val chart = LineChart(context)
    private val watermark: TextView
    private val valuesText: TextView
    private val statusText: TextView
    val view: View

    init {
        LineChartSetup.configure(chart, context, description = null, xAxisValueFormatter, extremaMarkers = false)
        chart.axisLeft.valueFormatter = object : ValueFormatter() {
            override fun getFormattedValue(value: Float): String = "${value.toInt()}°"
        }
        chart.axisRight.apply {
            isEnabled = true
            setDrawLabels(false)
            setDrawGridLines(false)
            setDrawAxisLine(false)
            axisMinimum = 0f
            axisMaximum = 1f
        }

        val (chartFrame, builtWatermark) = LineChartSetup.buildWatermarkedChartFrame(context, chart)
        watermark = builtWatermark
        val (legendRow, builtValuesText, builtStatusText) = LineChartSetup.buildLegendRow(
            context,
            listOf(
                R.color.accent_warm to context.getString(R.string.nest_legend_indoor),
                R.color.nest_heating to context.getString(R.string.nest_legend_heating),
                R.color.nest_cooling to context.getString(R.string.nest_legend_cooling)
            )
        )
        valuesText = builtValuesText
        statusText = builtStatusText

        view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(chartFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(legendRow)
        }
    }

    fun resetView() = LineChartSetup.resetView(chart)

    fun setOnLongPress(onLongPress: () -> Unit) = LineChartSetup.setOnLongPress(chart, onLongPress)

    /** Live values under the chart: current temp + target in the middle, run state and today's run time at the end. */
    fun setCurrent(thermostat: NestThermostat?, ranTodayText: String) {
        watermark.text = thermostat?.displayName.orEmpty()
        val spans = SpannableStringBuilder()
        thermostat?.temperatureF?.let {
            spans.append(formatF(it), ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent_warm)), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        thermostat?.effectiveHeatF?.let {
            spans.append("  ").append(context.getString(R.string.nest_set_short, formatF(it)),
                ForegroundColorSpan(ContextCompat.getColor(context, R.color.nest_heating)), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        thermostat?.effectiveCoolF?.let {
            spans.append("  ").append(context.getString(R.string.nest_set_short, formatF(it)),
                ForegroundColorSpan(ContextCompat.getColor(context, R.color.nest_cooling)), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        valuesText.text = spans
        val state = when {
            thermostat == null -> ""
            !thermostat.online -> context.getString(R.string.nest_state_offline)
            thermostat.hvacStatus == NestHvacStatus.HEATING -> context.getString(R.string.nest_state_heating)
            thermostat.hvacStatus == NestHvacStatus.COOLING -> context.getString(R.string.nest_state_cooling)
            else -> context.getString(R.string.nest_state_idle)
        }
        statusText.text = listOf(state, ranTodayText).filter { it.isNotBlank() }.joinToString(" · ")
    }

    /** [samples] ascending; [segments] from NestRunTimeline over the same samples; [maxGapMillis]
     *  breaks the lines across poll gaps instead of drawing a straight line through them. */
    fun render(samples: List<NestSample>, segments: List<RunSegment>, maxGapMillis: Long) {
        if (samples.size < 2) {
            chart.clear()
            return
        }
        val dataSets = mutableListOf<LineDataSet>()
        dataSets += bandSet(segments, RunState.HEATING, R.color.nest_heating_band)
        dataSets += bandSet(segments, RunState.COOLING, R.color.nest_cooling_band)
        runsOf(samples, maxGapMillis) { it.heatSetpointF }.forEach { dataSets += setpointSet(it, R.color.nest_heating) }
        runsOf(samples, maxGapMillis) { it.coolSetpointF }.forEach { dataSets += setpointSet(it, R.color.nest_cooling) }
        runsOf(samples, maxGapMillis) { it.temperatureF }.forEach { dataSets += tempSet(it) }

        chart.data = LineData(dataSets.filter { it.entryCount > 0 }.toList())
        fitTempAxis(samples)
        LineChartSetup.setLimitLines(chart, context, LineChartSetup.dayBoundaryXValues(samples.map { it.timestampMillis }))
        chart.invalidate()
    }

    /** Stepped 0/1 series: 1 from the start of each [state] segment to its end. Filled down to the
     *  right axis minimum (0), the "line" itself is transparent, so only the band shows. */
    private fun bandSet(segments: List<RunSegment>, state: RunState, colorRes: Int): LineDataSet {
        val entries = mutableListOf<Entry>()
        segments.forEach { segment ->
            entries += Entry(segment.startMillis / 1000f, if (segment.state == state) 1f else 0f)
        }
        segments.lastOrNull()?.let { entries += Entry(it.endMillis / 1000f, 0f) }
        return LineDataSet(entries, null).apply {
            axisDependency = com.github.mikephil.charting.components.YAxis.AxisDependency.RIGHT
            mode = LineDataSet.Mode.STEPPED
            color = Color.TRANSPARENT
            lineWidth = 0f
            setDrawCircles(false)
            setDrawValues(false)
            setDrawFilled(true)
            fillColor = ContextCompat.getColor(context, colorRes)
            fillAlpha = Color.alpha(fillColor)
            isHighlightEnabled = false
        }
    }

    private fun setpointSet(points: List<Pair<Long, Double>>, colorRes: Int) = LineDataSet(toEntries(points), null).apply {
        mode = LineDataSet.Mode.STEPPED
        color = ContextCompat.getColor(context, colorRes)
        lineWidth = 1.5f
        enableDashedLine(10f, 6f, 0f)
        setDrawCircles(false)
        setDrawValues(false)
        isHighlightEnabled = false
    }

    private fun tempSet(points: List<Pair<Long, Double>>) = LineDataSet(toEntries(points), null).apply {
        mode = LineDataSet.Mode.LINEAR
        color = ContextCompat.getColor(context, R.color.accent_warm)
        lineWidth = 2f
        setDrawCircles(false)
        setDrawValues(false)
    }

    private fun toEntries(points: List<Pair<Long, Double>>) = points.map { (t, v) -> Entry(t / 1000f, v.toFloat()) }

    /** Splits [samples] into contiguous runs where [value] is present and samples are no more than
     *  [maxGapMillis] apart - one data set per run, so a gap shows as a break in the line. */
    private fun runsOf(samples: List<NestSample>, maxGapMillis: Long, value: (NestSample) -> Double?): List<List<Pair<Long, Double>>> {
        val runs = mutableListOf<MutableList<Pair<Long, Double>>>()
        var lastTime: Long? = null
        for (sample in samples) {
            val v = value(sample)
            if (v == null || !sample.online) {
                lastTime = null
                continue
            }
            if (lastTime == null || sample.timestampMillis - lastTime > maxGapMillis) runs.add(mutableListOf())
            runs.last().add(sample.timestampMillis to v)
            lastTime = sample.timestampMillis
        }
        return runs
    }

    /** Fits temperature and setpoints together, at least 6° tall, on whole degrees. */
    private fun fitTempAxis(samples: List<NestSample>) {
        val values = samples.flatMap { listOfNotNull(it.temperatureF, it.heatSetpointF, it.coolSetpointF) }
        if (values.isEmpty()) return
        var low = floor(values.min()) - 1
        var high = ceil(values.max()) + 1
        if (high - low < MIN_SPAN_F) {
            val pad = (MIN_SPAN_F - (high - low)) / 2
            low -= floor(pad)
            high += ceil(pad)
        }
        chart.axisLeft.axisMinimum = low.toFloat()
        chart.axisLeft.axisMaximum = high.toFloat()
    }

    companion object {
        private const val MIN_SPAN_F = 6.0
        fun formatF(value: Double): String = "${(value * 10).roundToInt() / 10.0}°"
    }
}
