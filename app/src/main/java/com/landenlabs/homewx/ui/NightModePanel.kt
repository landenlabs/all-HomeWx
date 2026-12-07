// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.Color
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.WeatherMetricsPoint
import com.landenlabs.homewx.databinding.PanelNightModeBinding
import com.landenlabs.homewx.model.UiState
import com.landenlabs.homewx.settings.AppSettings
import com.landenlabs.homewx.weather.WeatherSourceConfig
import com.landenlabs.homewx.weather.WeatherSourceId
import com.landenlabs.homewx.weather.startOfHour
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Which metric the night layout's bottom third shows - see [NightModePanel.chooseSecondary]. */
enum class NightSecondary { WIND, PRECIPITATION, TEMPERATURE_READOUT }

/**
 * Full-screen layout shown in place of the normal UI while the light sensor has the app in
 * QUIET (night) mode. Top third: the time ("7:15p") in the largest font that fits. Middle
 * third: temperature, [WINDOW_HOURS] hours back and forward with the current time dead center
 * (solid green line). Bottom third: wind if it is above [WIND_MPH_THRESHOLD] now or anywhere in
 * the forecast window, else precipitation chance if above [PRECIP_PCT_THRESHOLD], else a big
 * current-temperature readout with its 4-hour trend.
 *
 * On tablets ([R.bool.night_show_4h_change]) each chart's background value also carries the
 * chart's own 4-hour change at the same font size ("72°  -5°/+4h"). On calm nights the change moves
 * out of the temperature chart and is the bottom band's only (large) text, so it shows once.
 *
 * Past values come from the recorded weather-metrics history; future ones from the hourly
 * forecast. Precipitation chance isn't an observation: its past half is the forecast chance
 * recorded with each history sample, gap-filled by any past hours the forecast itself returned.
 */
class NightModePanel(context: Context) {

    private val binding = PanelNightModeBinding.inflate(LayoutInflater.from(context))
    val root: View get() = binding.root

    private val context = binding.root.context
    private val showChange = context.resources.getBoolean(R.bool.night_show_4h_change)
    private val timeFormat = SimpleDateFormat("h:mm", Locale.getDefault())
    private val hourFormat = SimpleDateFormat("h a", Locale.getDefault())
    private val xAxisFormatter = object : ValueFormatter() {
        override fun getFormattedValue(value: Float): String = hourFormat.format(Date(value.toLong() * 1000L))
    }

    init {
        // The background text's size depends on its frame's laid-out height, so (re)size it
        // whenever that changes rather than guessing a size up front.
        binding.nightTempFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeBackgroundText(binding.nightTempBgText, binding.nightTempFrame) }
        binding.nightSecondaryFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeBackgroundText(binding.nightSecondaryBgText, binding.nightSecondaryFrame) }
    }

    fun show() {
        applyBrightness()
        // Re-read on every show so a source change in Settings is picked up.
        binding.nightSourceIcon.setImageResource(
            when (WeatherSourceConfig.getActiveSource(context)) {
                WeatherSourceId.OPEN_METEO -> R.drawable.wx_source_open_meteo
                WeatherSourceId.WXDATA -> R.drawable.wx_source_wxdata
            }
        )
        binding.root.visibility = View.VISIBLE
    }

    /** Scales the content's brightness by the user's night-brightness setting (the content sits
     *  on black, so view alpha is a straight brightness multiplier). Alpha goes on the content,
     *  never the root: the root's black background must stay opaque or the normal UI shows
     *  through it. */
    private fun applyBrightness() {
        val alpha = AppSettings.getNightBrightnessPercent(context) / 100f
        // The strip charts stay at full opacity (see dimChartChrome for their non-data parts).
        listOf(binding.nightTimeText, binding.nightTempBgText, binding.nightSecondaryBgText, binding.nightTempReadoutText, binding.nightSettingsButton)
            .forEach { it.alpha = alpha }
    }

    /** The charts aren't alpha-dimmed so their data lines stay at 100%; dim everything else
     *  (axis labels, grid, limit/threshold/marker lines) by the night-brightness setting instead. */
    private fun dimChartChrome(chart: LineChart) {
        val alpha = (AppSettings.getNightBrightnessPercent(context) * 255 / 100).coerceIn(0, 255)
        fun dim(color: Int) = ColorUtils.setAlphaComponent(color, alpha * Color.alpha(color) / 255)
        listOf(chart.xAxis, chart.axisLeft, chart.axisRight).forEach { axis ->
            axis.textColor = dim(axis.textColor)
            axis.gridColor = dim(axis.gridColor)
            axis.axisLineColor = dim(axis.axisLineColor)
            axis.limitLines.forEach { it.lineColor = dim(it.lineColor); it.textColor = dim(it.textColor) }
        }
    }
    fun setOnSettingsClick(listener: () -> Unit) {
        binding.nightSettingsButton.setOnClickListener { listener() }
    }

    fun hide() { binding.root.visibility = View.GONE }

    /** Redraws everything for [nowMillis]; cheap enough to call once a minute or on a weather update. */
    fun render(state: UiState, pastPoints: List<WeatherMetricsPoint>, nowMillis: Long = System.currentTimeMillis()) {
        applyBrightness()
        renderTime(nowMillis)

        val windowStart = nowMillis - WINDOW_MILLIS
        val windowEnd = nowMillis + WINDOW_MILLIS
        val future = state.weatherForecast?.hourly.orEmpty().filter { it.timeMillis in nowMillis..windowEnd }
        val past = pastPoints.filter { it.timestampMillis in windowStart until nowMillis }

        val temp = past.mapNotNull { p -> p.temperatureF?.let { p.timestampMillis to it } } to
            future.mapNotNull { h -> h.temperatureF?.let { h.timeMillis to it } }
        renderChart(binding.nightTempChart, temp.first, temp.second, nowMillis, R.color.accent_warm)

        val wind = past.mapNotNull { p -> p.windSpeedMph?.let { p.timestampMillis to it } } to
            future.mapNotNull { h -> h.windSpeedMph?.let { h.timeMillis to it } }
        val forecastChance = state.weatherForecast?.hourly.orEmpty()
            .filter { it.timeMillis in windowStart..windowEnd }
            .mapNotNull { h -> h.precipitationChancePct?.let { h.timeMillis to it.toDouble() } }
        // Past half: the chance recorded with each history sample (the forecast chance in
        // effect at that time), since wxdata's hourly forecast has no already-passed hours.
        // Forecast-provided past hours (Open-Meteo) only fill hours with no recorded chance.
        val recordedChance = past.mapNotNull { p -> p.precipChancePct?.let { p.timestampMillis to it.toDouble() } }
        val recordedHours = recordedChance.mapTo(HashSet()) { startOfHour(it.first) }
        val pastChance = (recordedChance + forecastChance.filter { it.first < nowMillis && startOfHour(it.first) !in recordedHours })
            .sortedBy { it.first }
        val futureChance = forecastChance.filter { it.first >= nowMillis }
        val precipChance = pastChance + futureChance

        val maxWind = maxOf(state.currentWeather?.windSpeedMph ?: 0.0, wind.second.maxOfOrNull { it.second } ?: 0.0)
        val maxPrecipPct = precipChance.filter { it.first >= nowMillis }.maxOfOrNull { it.second } ?: 0.0
        val raining = (state.currentWeather?.precipitationIn ?: 0.0) > 0.0

        val secondary = chooseSecondary(maxWind, maxPrecipPct, raining)
        val tempChange = chartChange(temp.first, temp.second, nowMillis)?.let { formatChange(it, "°") }
        val tempValue = state.currentWeather?.temperatureF?.roundToInt()?.let { "$it°" } ?: ""
        // Calm night: the change is shown alone in the bottom band instead (only one place).
        binding.nightTempBgText.text =
            if (secondary == NightSecondary.TEMPERATURE_READOUT) tempValue else withChange(tempValue, tempChange)
        sizeBackgroundText(binding.nightTempBgText, binding.nightTempFrame)

        when (secondary) {
            NightSecondary.WIND -> {
                showChart()
                binding.nightSecondaryBgText.text = withChange(
                    state.currentWeather?.windSpeedMph?.roundToInt()?.toString() ?: "",
                    chartChange(wind.first, wind.second, nowMillis)?.let { formatChange(it, "") },
                    unit = " mph"
                )
                renderChart(
                    binding.nightSecondaryChart, wind.first, wind.second, nowMillis, R.color.accent_warm,
                    thresholds = listOf(LineChartSetup.ThresholdLine(WIND_MPH_THRESHOLD.toFloat(), R.color.white))
                )
            }
            NightSecondary.PRECIPITATION -> {
                showChart()
                val chanceNow = precipChance.lastOrNull { it.first <= nowMillis }?.second
                    ?: precipChance.firstOrNull()?.second
                binding.nightSecondaryBgText.text = withChange(
                    chanceNow?.roundToInt()?.let { "$it%" } ?: "",
                    chartChange(pastChance, futureChance, nowMillis)?.let { formatChange(it, "%") }
                )
                renderChart(
                    binding.nightSecondaryChart,
                    pastChance, futureChance,
                    nowMillis, R.color.accent_cool, filled = true, fixedAxisRange = LineChartSetup.PERCENT_AXIS_RANGE,
                    thresholds = listOf(LineChartSetup.ThresholdLine(PRECIP_PCT_THRESHOLD.toFloat(), R.color.white, LineChartSetup.ThresholdDash.DOTTED))
                )
            }
            NightSecondary.TEMPERATURE_READOUT -> {
                binding.nightSecondaryChart.visibility = View.GONE
                binding.nightSecondaryBgText.text = ""
                binding.nightTempReadoutText.visibility = View.VISIBLE
                binding.nightTempReadoutText.text =
                    if (showChange) shrinkSuffix(tempChange ?: "--°$CHANGE_SUFFIX") else temperatureReadout(state)
            }
        }
        sizeBackgroundText(binding.nightSecondaryBgText, binding.nightSecondaryFrame)
    }

    /** Sizes [text] so its digits are about half [frame]'s height (digit height is roughly 0.72
     *  of the font size), shrunk further if that would make the text wider than the frame. */
    private fun sizeBackgroundText(text: TextView, frame: View) {
        val frameHeight = frame.height
        val frameWidth = frame.width
        if (frameHeight == 0 || text.text.isNullOrEmpty()) return
        var sizePx = frameHeight * TARGET_HEIGHT_FRACTION / DIGIT_HEIGHT_PER_EM
        // getDesiredWidth honors the smaller-font span on the change part (measureText wouldn't).
        val measured = Layout.getDesiredWidth(text.text, text.paint.apply { textSize = sizePx })
        if (measured > frameWidth * MAX_WIDTH_FRACTION) sizePx *= frameWidth * MAX_WIDTH_FRACTION / measured
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
    }

    private fun showChart() {
        binding.nightSecondaryChart.visibility = View.VISIBLE
        binding.nightTempReadoutText.visibility = View.GONE
    }

    private fun renderTime(nowMillis: Long) {
        val calendar = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val suffix = if (calendar.get(Calendar.AM_PM) == Calendar.AM) "a" else "p"
        binding.nightTimeText.text = timeFormat.format(Date(nowMillis)) + suffix
    }

    /** [value] + [unit], then [change] at the same font size as the value - tablets only, where
     *  [unit] is also drawn at [UNIT_TEXT_SCALE] to keep the line short. Phones get the plain
     *  full-size "[value][unit]" with no change; a missing value shows nothing. */
    private fun withChange(value: String, change: String?, unit: String = ""): CharSequence {
        if (value.isEmpty()) return ""
        if (!showChange) return value + unit
        val text = SpannableString(value + unit + (change?.let { "  $it" } ?: ""))
        if (unit.isNotEmpty()) {
            text.setSpan(RelativeSizeSpan(UNIT_TEXT_SCALE), value.length, value.length + unit.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (change != null) shrinkSuffix(text)
        return text
    }

    private fun formatChange(delta: Double, unit: String): String = "%+d%s".format(delta.roundToInt(), unit) + CHANGE_SUFFIX

    /** Draws a trailing [CHANGE_SUFFIX] at [UNIT_TEXT_SCALE]: it's constant, so once known it
     *  only needs to be legible, not big. */
    private fun shrinkSuffix(text: CharSequence): CharSequence {
        if (!text.endsWith(CHANGE_SUFFIX)) return text
        val spannable = text as? SpannableString ?: SpannableString(text)
        spannable.setSpan(RelativeSizeSpan(UNIT_TEXT_SCALE), text.length - CHANGE_SUFFIX.length, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return spannable
    }

    /** The chart line's change over the next [CHANGE_HOURS]: its value at now + [CHANGE_HOURS]
     *  minus its value at now, both read off the line exactly as [renderChart] draws it (last past
     *  sample joined to the future series). Null if the line doesn't reach that far ahead. */
    private fun chartChange(past: List<Pair<Long, Double>>, future: List<Pair<Long, Double>>, nowMillis: Long): Double? {
        val now = valueAtNow(past, future, nowMillis) ?: return null
        val line = listOfNotNull(past.lastOrNull()) + future
        val later = valueAt(line, nowMillis + CHANGE_MILLIS) ?: return null
        return later - now
    }

    /** Linear interpolation of time-sorted [points] at [timeMillis]; null outside their span. */
    private fun valueAt(points: List<Pair<Long, Double>>, timeMillis: Long): Double? {
        val i = points.indexOfFirst { it.first >= timeMillis }
        if (i < 0) return null
        val after = points[i]
        if (after.first == timeMillis) return after.second
        if (i == 0) return null
        val before = points[i - 1]
        return before.second + (after.second - before.second) * (timeMillis - before.first) / (after.first - before.first)
    }

    private fun temperatureReadout(state: UiState): String {
        val temp = state.currentWeather?.temperatureF?.roundToInt()?.let { "$it°" } ?: "--°"
        val trend = state.tempTrendNext4HourF?.roundToInt()?.let { "  %+d°/+4h".format(it) }.orEmpty()
        return temp + trend
    }

    /** Draws [past] then [future] as two series (future dashed) on [chart], x-axis pinned to
     *  [nowMillis] +/- [WINDOW_MILLIS] so "now" is always the horizontal center. */
    private fun renderChart(
        chart: LineChart,
        past: List<Pair<Long, Double>>,
        future: List<Pair<Long, Double>>,
        nowMillis: Long,
        colorRes: Int,
        filled: Boolean = false,
        fixedAxisRange: Pair<Float, Float>? = null,
        thresholds: List<LineChartSetup.ThresholdLine> = emptyList()
    ) {
        LineChartSetup.configure(chart, context, description = null, xAxisValueFormatter = xAxisFormatter,
            minMarkerAxis = YAxis.AxisDependency.LEFT.takeIf { chart === binding.nightTempChart })
        LineChartSetup.setThresholdLines(chart, context, thresholds)
        LineChartSetup.setLimitLines(chart, context, emptyList())
        LineChartSetup.addCurrentTimeMarker(chart, context, nowMillis / 1000f)
        valueAtNow(past, future, nowMillis)?.let { LineChartSetup.addCurrentValueMarker(chart, context, it, DATA_LINE_WIDTH) }

        val color = ContextCompat.getColor(context, colorRes)
        fun dataSet(points: List<Pair<Long, Double>>, dashed: Boolean): LineDataSet? {
            if (points.isEmpty()) return null
            return LineDataSet(points.map { (t, v) -> Entry(t / 1000f, v.toFloat()) }, null).apply {
                this.color = color
                lineWidth = DATA_LINE_WIDTH
                setDrawCircles(false)
                setDrawValues(false)
                if (dashed) enableDashedLine(10f, 6f, 0f)
                if (filled) {
                    setDrawFilled(true)
                    fillColor = color
                    fillAlpha = 100
                }
            }
        }
        // The two halves meet at "now": give the future series the last past sample as its
        // starting point so there's no visible gap between them.
        val joinedFuture = past.lastOrNull()?.let { listOf(it) + future } ?: future
        val dataSets = listOfNotNull(dataSet(past, dashed = false), dataSet(joinedFuture, dashed = true))
        if (dataSets.isEmpty()) {
            chart.clear()
        } else {
            // Clear the tap highlight first - it points at a data-set index, and MPAndroidChart's
            // drawMarkers NPEs if the new data has fewer sets.
            chart.highlightValues(null)
            chart.data = LineData(dataSets)
        }

        chart.xAxis.axisMinimum = (nowMillis - WINDOW_MILLIS) / 1000f
        chart.xAxis.axisMaximum = (nowMillis + WINDOW_MILLIS) / 1000f
        if (fixedAxisRange != null) {
            chart.axisLeft.axisMinimum = fixedAxisRange.first
            chart.axisLeft.axisMaximum = fixedAxisRange.second
        } else {
            chart.axisLeft.resetAxisMinimum()
            chart.axisLeft.resetAxisMaximum()
        }
        dimChartChrome(chart)
        chart.invalidate()
    }

    /** The plotted line's value at [nowMillis]: the last past sample joined to the first future
     *  one (as [renderChart] draws them), linearly interpolated, so the horizontal marker lands
     *  exactly where the vertical "now" line crosses the data. */
    private fun valueAtNow(past: List<Pair<Long, Double>>, future: List<Pair<Long, Double>>, nowMillis: Long): Float? {
        val before = past.lastOrNull()
        val after = future.firstOrNull()
        return when {
            before != null && after != null && after.first > before.first ->
                (before.second + (after.second - before.second) * (nowMillis - before.first) / (after.first - before.first)).toFloat()
            before != null -> before.second.toFloat()
            after != null -> after.second.toFloat()
            else -> null
        }
    }

    companion object {
        private const val DATA_LINE_WIDTH = 8f
        private const val TARGET_HEIGHT_FRACTION = 0.5f
        private const val DIGIT_HEIGHT_PER_EM = 0.72f
        private const val MAX_WIDTH_FRACTION = 0.9f
        /** Font size of a value's unit (wind's " mph") and of the change's [CHANGE_SUFFIX],
         *  relative to the value - tablets only. */
        private const val UNIT_TEXT_SCALE = 0.5f
        private const val CHANGE_SUFFIX = "/+4h"
        private const val CHANGE_HOURS = 4
        private const val CHANGE_MILLIS = CHANGE_HOURS * 60 * 60 * 1000L
        const val WINDOW_HOURS = 12
        private const val WINDOW_MILLIS = WINDOW_HOURS * 60 * 60 * 1000L
        const val WIND_MPH_THRESHOLD = 10.0
        const val PRECIP_PCT_THRESHOLD = 50.0

        /** Wind wins over precipitation when both qualify; precipitation also qualifies on any
         *  measured rain right now (there's no "current chance" to compare against the threshold). */
        fun chooseSecondary(maxWindMph: Double, maxPrecipChancePct: Double, raining: Boolean): NightSecondary = when {
            maxWindMph > WIND_MPH_THRESHOLD -> NightSecondary.WIND
            maxPrecipChancePct > PRECIP_PCT_THRESHOLD || raining -> NightSecondary.PRECIPITATION
            else -> NightSecondary.TEMPERATURE_READOUT
        }
    }
}
