// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.DailySnapshot
import com.landenlabs.homewx.data.WeatherMetricsPoint
import com.landenlabs.homewx.settings.AppSettings
import com.landenlabs.homewx.state.AppState
import com.landenlabs.homewx.databinding.PanelForecastGraphsBinding
import com.landenlabs.homewx.weather.DailyForecastEntry
import com.landenlabs.homewx.weather.HourlyForecastEntry
import com.landenlabs.homewx.weather.WeatherForecast
import com.landenlabs.homewx.weather.isSameDay
import com.landenlabs.homewx.weather.startOfDay
import com.landenlabs.homewx.weather.startOfHour
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.listener.ChartTouchListener
import com.github.mikephil.charting.listener.OnChartGestureListener
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Milliseconds in a day - used throughout this file's period-filtering functions and by
 *  [ForecastGraphsPanel] itself. */
private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
private const val HOUR_MILLIS = 60 * 60 * 1000L

/** Narrows the full hourly forecast down to the slice [period] asks for - ALL keeps every hour
 *  from midnight today on (the backfilled hours before midnight exist only for the 48hr window),
 *  and H24/H48 keep the hours within [HourlyGraphPeriod.windowHours] either side of the current
 *  hour. Shared by [com.landenlabs.homewx.ui.ForecastPanel] (cards/table) and [ForecastGraphsPanel]
 *  (graph) so every presentation filters identically. */
fun filterHoursForPeriod(hours: List<HourlyForecastEntry>, period: HourlyGraphPeriod): List<HourlyForecastEntry> {
    val nowMillis = System.currentTimeMillis()
    val windowMillis = period.windowHours?.let { it * HOUR_MILLIS }
        ?: return hours.filter { it.timeMillis >= startOfDay(nowMillis) }
    val nowHour = startOfHour(nowMillis)
    return hours.filter { it.timeMillis in (nowHour - windowMillis)..(nowHour + windowMillis) }
}

/** Narrows [points] to the trailing [period] window - ALL is a no-op, otherwise keeps points
 *  from the start of (today minus [PastGraphPeriod.days] - 1) onward, so e.g. DAYS_3 covers
 *  today plus the 2 previous calendar days. Shared by [com.landenlabs.homewx.ui.ForecastPanel]
 *  (cards) and [ForecastGraphsPanel] (graph) so both presentations filter identically. */
fun filterPastPointsForPeriod(points: List<WeatherMetricsPoint>, period: PastGraphPeriod): List<WeatherMetricsPoint> {
    val days = period.days ?: return points
    val cutoffMillis = startOfDay(System.currentTimeMillis()) - (days - 1) * DAY_MILLIS
    return points.filter { it.timestampMillis >= cutoffMillis }
}

/** True during the first [PREVIOUS_DAY_GRACE_HOURS] hours of a day, when the +3day graph still
 *  shows the day that just ended (e.g. 12:00am-6am Oct 23 shows Oct 22, 23 and 24). */
fun includesPreviousDay(nowMillis: Long): Boolean =
    nowMillis - startOfDay(nowMillis) < PREVIOUS_DAY_GRACE_HOURS * 3_600_000L

private const val PREVIOUS_DAY_GRACE_HOURS = 6

/** Narrows/rebuilds the full daily forecast down to the slice [period] asks for - ALL is a
 *  no-op (matches the daily cards view), PLUS_3_DAY / PLUS_5_DAY keep 3 / 5 days starting today
 *  (the first being yesterday's recorded day during the early-morning grace window), and NOW replaces [days]' own notion of "today" (a forecast value, and under some
 *  weather sources an incomplete one - see [AppState]'s [com.landenlabs.homewx.model.UiState.dailyExtremes])
 *  with a live entry built from today's actual running high/low/wind extremes (falling back to
 *  the current instantaneous reading where no extreme has been recorded yet) plus today's
 *  forecast precipitation chance (no live equivalent exists), followed by the next 2 forecast
 *  days - 3 days total. NOW starts at today, never earlier;
 *  [recentDailySnapshots] is currently unused by either. [ForecastGraphsPanel] also pins their
 *  x-axis to the start of today.
 *  Shared by [com.landenlabs.homewx.ui.ForecastPanel] (cards) and [ForecastGraphsPanel] (graph) so
 *  both presentations filter identically. */
fun buildDailyEntriesForPeriod(
    days: List<DailyForecastEntry>,
    period: DailyGraphPeriod,
    recentDailySnapshots: List<DailySnapshot>
): List<DailyForecastEntry> = when (period) {
    DailyGraphPeriod.ALL -> days
    DailyGraphPeriod.PLUS_3_DAY, DailyGraphPeriod.PLUS_5_DAY -> {
        val dayCount = if (period == DailyGraphPeriod.PLUS_5_DAY) 5 else 3
        val nowMillis = System.currentTimeMillis()
        val todayStart = startOfDay(nowMillis)
        val future = days.filter { it.dateMillis >= todayStart }
        if (includesPreviousDay(nowMillis)) {
            val yesterday = recentDailySnapshots.firstOrNull { it.dayStartMillis == todayStart - DAY_MILLIS }
            // Entries sit at noon of their day, matching the forecast's own dateMillis.
            val prevEntry = yesterday?.let {
                DailyForecastEntry(
                    dateMillis = it.dayStartMillis + DAY_MILLIS / 2,
                    highF = it.tempHighF, lowF = it.tempLowF, windMaxMph = it.windHighMph,
                    precipitationChancePct = null,
                    conditionText = it.conditionText ?: "", iconKey = it.iconKey ?: ""
                )
            }
            listOfNotNull(prevEntry) + future.take(if (prevEntry != null) dayCount - 1 else dayCount)
        } else future.take(dayCount)
    }
    DailyGraphPeriod.NOW -> {
        val nowMillis = System.currentTimeMillis()
        val todayForecast = days.firstOrNull { isSameDay(it.dateMillis, nowMillis) }
        val todayDateMillis = todayForecast?.dateMillis ?: nowMillis
        val state = AppState.uiState.value
        val extremes = state.dailyExtremes
        val current = state.currentWeather

        val todayEntry = DailyForecastEntry(
            dateMillis = todayDateMillis,
            highF = extremes.tempHighF?.value ?: current?.temperatureF,
            lowF = extremes.tempLowF?.value ?: current?.temperatureF,
            windMaxMph = extremes.windHighMph?.value ?: current?.windSpeedMph,
            precipitationChancePct = todayForecast?.precipitationChancePct,
            conditionText = current?.conditionText ?: todayForecast?.conditionText ?: "",
            iconKey = current?.iconKey ?: todayForecast?.iconKey ?: ""
        )
        val futureEntries = days.filter { it.dateMillis > todayDateMillis && !isSameDay(it.dateMillis, todayDateMillis) }.take(2)

        listOf(todayEntry) + futureEntries
    }
}

/**
 * Temperature / wind / precipitation / pressure line graphs for the forecast panel's Past,
 * Hourly or Daily range - up to 4 strip charts spanning the panel width, stacked with equal
 * vertical space (pressure only appears for Past; Hourly/Daily show the first 3). Each chart's
 * title is drawn in the app's blue accent, matching every other graph in the app. Data lines are
 * yellow, except the daily temperature chart's minimum-temperature line, which is light blue.
 *
 * A chart with fewer than 2 data points, or (for wind/precipitation) whose entire dataset is
 * exactly zero, collapses to just its title plus a "No <metric> data"/"No <metric>
 * expected|recorded" statement, and gives up its share of vertical space to the other charts -
 * e.g. Past's temperature chart collapses on any device that hasn't yet recorded 2 samples
 * since the history store started tracking temperature.
 */
class ForecastGraphsPanel(container: ViewGroup) {

    private val context = container.context
    private val binding = PanelForecastGraphsBinding.inflate(LayoutInflater.from(context), container, false)
    val root: View get() = binding.root

    private val collapsedEmptyTextPaddingPx = (12 * context.resources.displayMetrics.density).toInt()
    /** Matches graph_scroll_section's minHeight - restored when a collapsed section expands again. */
    private val graphMinHeightPx = context.resources.getDimensionPixelSize(R.dimen.graph_min_height)

    private val hourFormat = SimpleDateFormat("h a", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("EEE", Locale.getDefault())

    /** Past's x-axis labels - one sample per day, so no time-of-day component: "Sat 3" normally,
     *  or "Oct 13" once the displayed range spans more than a month (where the day-of-week alone
     *  stops being enough to place a point in time). */
    private val pastDayFormat = SimpleDateFormat("EEE d", Locale.getDefault())
    private val pastMonthFormat = SimpleDateFormat("MMM d", Locale.getDefault())

    init {
        container.addView(root)
        // Titles live in their own TextView below each chart rather than MPAndroidChart's
        // built-in description (drawn inside the chart's own bottom-right corner), which
        // overlapped the hourly view's day-of-week axis labels there.
        binding.forecastTempTitleText.text = context.getString(R.string.forecast_graph_temperature)
        binding.forecastWindTitleText.text = context.getString(R.string.weather_graph_wind_speed)
        binding.forecastPressureTitleText.text = context.getString(R.string.weather_graph_pressure)
        // Precip's title (and watermark) depend on range - Hourly/Daily show a percentage chance,
        // Past shows recorded inches - so those two are set per-render instead of here.

        val watermarkTextColor = ColorUtils.setAlphaComponent(ContextCompat.getColor(context, R.color.text_secondary), WATERMARK_ALPHA)
        listOf(
            binding.forecastTempWatermarkText to binding.forecastTempTitleText,
            binding.forecastWindWatermarkText to binding.forecastWindTitleText,
            binding.forecastPressureWatermarkText to binding.forecastPressureTitleText
        ).forEach { (watermark, title) ->
            watermark.setTextColor(watermarkTextColor)
            watermark.text = title.text
        }
        binding.forecastPrecipWatermarkText.setTextColor(watermarkTextColor)
    }

    private val sectionsByChart: Map<LineChart, LinearLayout> = mapOf(
        binding.forecastTempChartView to binding.forecastTempSection,
        binding.forecastWindChartView to binding.forecastWindSection,
        binding.forecastPrecipChartView to binding.forecastPrecipSection,
        binding.forecastPressureChartView to binding.forecastPressureSection
    )

    /** The chart currently expanded to fill the whole panel (via long-press), or null when all
     *  sections show in their normal stacked row layout. */
    private var fullscreenChart: LineChart? = null
    private var currentRange = ForecastRange.HOURLY

    init {
        // Long-press toggles a chart between its row in the stack and filling the whole panel.
        sectionsByChart.keys.forEach { chart ->
            chart.onChartGestureListener = object : OnChartGestureListener {
                override fun onChartLongPressed(me: MotionEvent) = toggleFullscreen(chart)
                override fun onChartGestureStart(me: MotionEvent, lastPerformedGesture: ChartTouchListener.ChartGesture) {}
                override fun onChartGestureEnd(me: MotionEvent, lastPerformedGesture: ChartTouchListener.ChartGesture) {}
                override fun onChartDoubleTapped(me: MotionEvent) {}
                override fun onChartSingleTapped(me: MotionEvent) {}
                override fun onChartFling(me1: MotionEvent, me2: MotionEvent, velocityX: Float, velocityY: Float) {}
                override fun onChartScale(me: MotionEvent, scaleX: Float, scaleY: Float) {}
                override fun onChartTranslate(me: MotionEvent, dX: Float, dY: Float) {}
            }
        }
    }

    /** Called when the panel is made visible - drops any pan/zoom and returns to the row layout. */
    fun resetView() {
        sectionsByChart.keys.forEach { LineChartSetup.resetView(it) }
        fullscreenChart = null
        applySectionVisibility()
        binding.root.scrollTo(0, 0)
    }

    private fun toggleFullscreen(chart: LineChart) {
        fullscreenChart = if (fullscreenChart === chart) null else chart
        applySectionVisibility()
    }

    /** Shows every section the current range normally shows (pressure is Past-only), or - while
     *  [fullscreenChart] is set - just that chart's section, which then takes the whole panel. */
    private fun applySectionVisibility() {
        val full = fullscreenChart
        sectionsByChart.forEach { (chart, section) ->
            val shownByRange = chart !== binding.forecastPressureChartView || currentRange == ForecastRange.PAST
            section.visibility = if (shownByRange && (full == null || full === chart)) View.VISIBLE else View.GONE
        }
    }

    /** [hourlyPeriod]/[dailyPeriod]/[pastPeriod] are owned by [com.landenlabs.homewx.ui.ForecastPanel]
     *  (whose radio buttons sit above both the cards and this graph presentation, so the same
     *  selection filters either one) and passed in here rather than tracked locally. */
    fun render(
        range: ForecastRange,
        forecast: WeatherForecast,
        pastPoints: List<WeatherMetricsPoint>,
        recentDailySnapshots: List<DailySnapshot>,
        hourlyPeriod: HourlyGraphPeriod,
        dailyPeriod: DailyGraphPeriod,
        pastPeriod: PastGraphPeriod
    ) {
        currentRange = range
        applySectionVisibility()

        // Computed up front (not just inside the PAST branch below) so the x-axis formatter,
        // shared across all ranges, can pick its Past-specific pattern based on what's actually
        // about to be plotted.
        val displayedPastPoints = filterPastPointsForPeriod(pastPoints, pastPeriod)
        val pastFormat = if (spansMoreThanAMonth(displayedPastPoints)) pastMonthFormat else pastDayFormat

        binding.forecastPrecipTitleText.text = context.getString(
            if (range == ForecastRange.PAST) R.string.weather_graph_precipitation else R.string.forecast_graph_precipitation_chance
        )
        binding.forecastPrecipWatermarkText.text = binding.forecastPrecipTitleText.text

        val xAxisValueFormatter = object : ValueFormatter() {
            override fun getFormattedValue(value: Float): String {
                val date = Date(value.toLong() * 1000L)
                return when (range) {
                    ForecastRange.PAST -> pastFormat.format(date)
                    ForecastRange.HOURLY -> hourFormat.format(date)
                    ForecastRange.DAILY, ForecastRange.RAIN -> dayFormat.format(date)
                }
            }
        }
        listOfNotNull(
            binding.forecastTempChartView,
            binding.forecastWindChartView,
            binding.forecastPrecipChartView,
            binding.forecastPressureChartView.takeIf { range == ForecastRange.PAST }
        ).forEach {
            LineChartSetup.configure(
                it, context, description = null, xAxisValueFormatter,
                minMarkerAxis = YAxis.AxisDependency.LEFT.takeIf { _ -> it === binding.forecastTempChartView }
            )
        }

        LineChartSetup.setThresholdLines(binding.forecastTempChartView, context, TEMPERATURE_THRESHOLDS)
        LineChartSetup.setThresholdLines(binding.forecastWindChartView, context, WIND_THRESHOLDS)
        // Precipitation chance is a percentage for Hourly/Daily but inches of rain for Past, so
        // the percent thresholds only make sense on the former.
        LineChartSetup.setThresholdLines(
            binding.forecastPrecipChartView, context,
            if (range == ForecastRange.PAST) emptyList() else PRECIPITATION_CHANCE_THRESHOLDS
        )
        LineChartSetup.resetOverlayAxes(binding.forecastPrecipChartView)

        when (range) {
            ForecastRange.HOURLY -> hourlyPeriod.windowHours?.let { windowHours ->
                renderCenteredHourly(
                    forecast.hourly, pastPoints, windowHours * HOUR_MILLIS,
                    shownHours = filterHoursForPeriod(forecast.hourly, hourlyPeriod)
                )
            } ?: run {
                // ALL spans many days, where a single "Mon"/"Tue" label per day (centered on that
                // day's noon) is what matters.
                val hours = filterHoursForPeriod(forecast.hourly, hourlyPeriod)
                val dayBoundaries = dayBoundaryXValues(hours)
                val xLabels = noonDayOfWeekLabels(hours)
                val nowMillis = System.currentTimeMillis()
                val showNowMarker = hours.isNotEmpty() && nowMillis in hours.first().timeMillis..hours.last().timeMillis
                listOf(binding.forecastTempChartView, binding.forecastWindChartView, binding.forecastPrecipChartView).forEach { chart ->
                    // The default hour-by-hour tick labels ("3 PM") land wherever MPAndroidChart's
                    // automatic grid computation happens to fall, which reads as near-random -
                    // replaced with explicit markers positioned/thinned by [xLabels] instead.
                    chart.xAxis.setDrawLabels(false)
                    // Start at midnight today even if the first (recorded/backfilled) hour is later.
                    chart.xAxis.axisMinimum = startOfDay(nowMillis) / 1000f
                    LineChartSetup.setLimitLines(chart, context, dayBoundaries)
                    LineChartSetup.addAxisLabelMarkers(chart, context, xLabels)
                    if (showNowMarker) LineChartSetup.addCurrentTimeMarker(chart, context, nowMillis / 1000f)
                }

                renderSingleLineTemp(hours.mapNotNull { h -> h.temperatureF?.let { h.timeMillis to it } })
                renderMetric(
                    binding.forecastWindSection, binding.forecastWindChartFrame, binding.forecastWindChartView, binding.forecastWindEmptyText, binding.forecastWindMaxValueText,
                    binding.forecastWindWatermarkText, binding.forecastWindTitleText,
                    hours.mapNotNull { h -> h.windSpeedMph?.let { h.timeMillis to it } },
                    R.string.forecast_no_wind_data, R.string.forecast_no_wind,
                    valueFormatter = windValueFormatter, currentValue = currentConditions?.windSpeedMph
                )
                // Pressure rides along as a 2nd line on the left axis, pushing the percentage to the
                // right axis - so the percent thresholds move with it.
                val pressureOverlay = hours.mapNotNull { h -> h.pressureInHg?.let { h.timeMillis to it } }.takeIf { it.size >= 2 }.orEmpty()
                val hourlyPrecip = hours.mapNotNull { h -> h.precipitationChancePct?.let { h.timeMillis to it.toDouble() } }
                if (pressureOverlay.isNotEmpty()) {
                    binding.forecastPrecipWatermarkText.setText(R.string.forecast_graph_precipitation_chance_pressure_watermark)
                    LineChartSetup.setThresholdLines(binding.forecastPrecipChartView, context, emptyList())
                    LineChartSetup.setThresholdLines(
                        binding.forecastPrecipChartView, context, PRECIPITATION_CHANCE_THRESHOLDS, binding.forecastPrecipChartView.axisRight
                    )
                }
                renderMetric(
                    binding.forecastPrecipSection, binding.forecastPrecipChartFrame, binding.forecastPrecipChartView, binding.forecastPrecipEmptyText, binding.forecastPrecipMaxValueText,
                    binding.forecastPrecipWatermarkText, binding.forecastPrecipTitleText,
                    hourlyPrecip,
                    R.string.forecast_no_precipitation_data, R.string.forecast_no_precipitation,
                    R.color.accent_cool, filled = true, valueFormatter = pctValueFormatter,
                    currentValue = valueNearNow(hourlyPrecip, HOUR_MILLIS / 2),
                    fixedAxisRange = LineChartSetup.PERCENT_AXIS_RANGE, leftOverlayPoints = pressureOverlay
                )
            }
            ForecastRange.DAILY -> {
                val days = buildDailyEntriesForPeriod(forecast.daily, dailyPeriod, recentDailySnapshots)
                // Each entry's dateMillis is noon of that day (matching where the data itself
                // gets plotted), so feeding it straight into the shared day-boundary detector
                // would draw the green divider at noon, right on top of the data, instead of at
                // the midnight transition between days. Shift back half a day first so the
                // detector's per-entry timestamp lands on midnight of that same calendar day.
                val dayBoundaries = LineChartSetup.dayBoundaryXValues(days.map { it.dateMillis - DAY_MILLIS / 2 })
                val dayLabels = dayOfWeekLabels(days)
                // NOW, +3day and +5day always start at the beginning of the current day (midnight), not
                // at the first data point (noon of today), so today's chart starts flush left.
                val pinToStartOfToday = dailyPeriod != DailyGraphPeriod.ALL
                val nowMillis = System.currentTimeMillis()
                // +3day/+5day also start a day earlier during the first hours after midnight.
                val showPrevDay = (dailyPeriod == DailyGraphPeriod.PLUS_3_DAY || dailyPeriod == DailyGraphPeriod.PLUS_5_DAY) && includesPreviousDay(nowMillis) &&
                    days.firstOrNull()?.let { it.dateMillis < startOfDay(nowMillis) } == true
                val axisStartMillis = startOfDay(nowMillis) - if (showPrevDay) DAY_MILLIS else 0L
                // Entries sit at noon, so each day spans half a day either side of its entry.
                val showNowMarker = days.isNotEmpty() &&
                    nowMillis in (days.first().dateMillis - DAY_MILLIS / 2)..(days.last().dateMillis + DAY_MILLIS / 2)
                listOf(binding.forecastTempChartView, binding.forecastWindChartView, binding.forecastPrecipChartView).forEach { chart ->
                    // As with Hourly's noon labels, the default per-tick axis labels can't be
                    // colored individually, so they're replaced with explicit markers to
                    // highlight today's label in green.
                    chart.xAxis.setDrawLabels(false)
                    if (pinToStartOfToday) chart.xAxis.axisMinimum = axisStartMillis / 1000f
                    LineChartSetup.setLimitLines(chart, context, dayBoundaries)
                    LineChartSetup.addAxisLabelMarkers(chart, context, dayLabels)
                    if (showNowMarker) LineChartSetup.addCurrentTimeMarker(chart, context, nowMillis / 1000f)
                }

                val spline = AppSettings.isDailyWeatherSplineEnabled(context)

                // NOW/+3day plot today as its whole 24 hours (recorded hours already backfilled
                // into [forecast].hourly, forecast hours for the rest of the day) instead of one
                // day-level point, so the line starts at midnight rather than at noon/"now".
                val todayStart = startOfDay(System.currentTimeMillis())
                val todayHours = if (pinToStartOfToday) {
                    forecast.hourly.filter { it.timeMillis in todayStart until todayStart + DAY_MILLIS }
                } else emptyList()
                fun series(hourly: (HourlyForecastEntry) -> Double?, daily: (DailyForecastEntry) -> Double?): List<Pair<Long, Double>> {
                    val todayPoints = todayHours.mapNotNull { h -> hourly(h)?.let { h.timeMillis to it } }
                    return todayPoints + days
                        .filter { todayPoints.isEmpty() || it.dateMillis < todayStart || it.dateMillis >= todayStart + DAY_MILLIS }
                        .mapNotNull { d -> daily(d)?.let { d.dateMillis to it } }
                }
                val highSeries = series({ it.temperatureF }, { it.highF })
                val lowSeries = series({ it.temperatureF }, { it.lowF })
                val windSeries = series({ it.windSpeedMph }, { it.windMaxMph })
                val precipSeries = series({ it.precipitationChancePct?.toDouble() }, { it.precipitationChancePct?.toDouble() })
                // Pressure rides along as a 2nd (yellow) line on the left axis, as on Hourly. Only
                // wxdata fills the daily noon pressure; Open-Meteo days contribute nothing.
                val pressureOverlay = series({ it.pressureInHg }, { it.pressureAtNoonInHg }).takeIf { it.size >= 2 }.orEmpty()
                if (pressureOverlay.isNotEmpty()) {
                    binding.forecastPrecipWatermarkText.setText(R.string.forecast_graph_precipitation_chance_pressure_watermark)
                    LineChartSetup.setThresholdLines(binding.forecastPrecipChartView, context, emptyList())
                    LineChartSetup.setThresholdLines(
                        binding.forecastPrecipChartView, context, PRECIPITATION_CHANCE_THRESHOLDS, binding.forecastPrecipChartView.axisRight
                    )
                }
                renderDailyTemp(
                    highSeries, lowSeries, spline
                )
                renderMetric(
                    binding.forecastWindSection, binding.forecastWindChartFrame, binding.forecastWindChartView, binding.forecastWindEmptyText, binding.forecastWindMaxValueText,
                    binding.forecastWindWatermarkText, binding.forecastWindTitleText,
                    windSeries,
                    R.string.forecast_no_wind_data, R.string.forecast_no_wind,
                    spline = spline, valueFormatter = windValueFormatter, currentValue = currentConditions?.windSpeedMph
                )
                renderMetric(
                    binding.forecastPrecipSection, binding.forecastPrecipChartFrame, binding.forecastPrecipChartView, binding.forecastPrecipEmptyText, binding.forecastPrecipMaxValueText,
                    binding.forecastPrecipWatermarkText, binding.forecastPrecipTitleText,
                    precipSeries,
                    R.string.forecast_no_precipitation_data, R.string.forecast_no_precipitation,
                    R.color.accent_cool, filled = true, spline = spline, valueFormatter = pctValueFormatter,
                    currentValue = valueNearNow(precipSeries, DAY_MILLIS / 2),
                    fixedAxisRange = LineChartSetup.PERCENT_AXIS_RANGE, leftOverlayPoints = pressureOverlay
                )
            }
            ForecastRange.PAST -> {
                val dayBoundaries = LineChartSetup.dayBoundaryXValues(displayedPastPoints.map { it.timestampMillis })
                listOf(binding.forecastTempChartView, binding.forecastWindChartView, binding.forecastPrecipChartView, binding.forecastPressureChartView).forEach { chart ->
                    chart.xAxis.setDrawLabels(true)
                    LineChartSetup.setLimitLines(chart, context, dayBoundaries)
                }

                // A short Past range - too few samples for a line to read as a trend on its own -
                // gets the same optional spline smoothing Daily's graphs use, gated by the same
                // Settings toggle.
                val splineEnabled = AppSettings.isDailyWeatherSplineEnabled(context)
                fun useSpline(points: List<Pair<Long, Double>>) = splineEnabled && points.size < PAST_SPLINE_MAX_POINTS

                val tempPoints = displayedPastPoints.mapNotNull { p -> p.temperatureF?.let { p.timestampMillis to it } }
                renderSingleLineTemp(tempPoints, useSpline(tempPoints))

                val windPoints = displayedPastPoints.mapNotNull { p -> p.windSpeedMph?.let { p.timestampMillis to it } }
                renderMetric(
                    binding.forecastWindSection, binding.forecastWindChartFrame, binding.forecastWindChartView, binding.forecastWindEmptyText, binding.forecastWindMaxValueText,
                    binding.forecastWindWatermarkText, binding.forecastWindTitleText,
                    windPoints,
                    R.string.forecast_no_wind_data, R.string.forecast_no_wind_recorded,
                    valueFormatter = windValueFormatter, currentValue = currentConditions?.windSpeedMph, spline = useSpline(windPoints)
                )
                val precipPoints = displayedPastPoints.mapNotNull { p -> p.precipitationIn?.let { p.timestampMillis to it } }
                renderMetric(
                    binding.forecastPrecipSection, binding.forecastPrecipChartFrame, binding.forecastPrecipChartView, binding.forecastPrecipEmptyText, binding.forecastPrecipMaxValueText,
                    binding.forecastPrecipWatermarkText, binding.forecastPrecipTitleText,
                    precipPoints,
                    R.string.forecast_no_precipitation_data, R.string.forecast_no_precipitation_recorded,
                    R.color.accent_cool, filled = true, valueFormatter = precipInValueFormatter, currentValue = currentConditions?.precipitationIn, spline = useSpline(precipPoints)
                )
                val pressurePoints = displayedPastPoints.mapNotNull { p -> p.pressureInHg?.let { p.timestampMillis to it } }
                renderMetric(
                    binding.forecastPressureSection, binding.forecastPressureChartFrame, binding.forecastPressureChartView, binding.forecastPressureEmptyText, binding.forecastPressureMaxValueText,
                    binding.forecastPressureWatermarkText, binding.forecastPressureTitleText,
                    pressurePoints,
                    R.string.forecast_no_pressure_data, allZeroMessageRes = null,
                    valueFormatter = pressureValueFormatter, currentValue = currentConditions?.pressureInHg, spline = useSpline(pressurePoints)
                )
            }
            // Rain has its own panel ([RainChartPanel]) and never reaches the strip charts.
            ForecastRange.RAIN -> Unit
        }

        // A chart that's since collapsed (no data) or isn't part of this range can't stay expanded.
        fullscreenChart?.let { full ->
            if (full.visibility != View.VISIBLE || (full === binding.forecastPressureChartView && range != ForecastRange.PAST)) {
                fullscreenChart = null
                applySectionVisibility()
            }
        }
    }

    /** x-values (matching [LineChartSetup]'s seconds-since-epoch convention) where one calendar
     *  day's hours end and the next day's begin - skips the very first hour, which isn't a
     *  "change". */
    private fun dayBoundaryXValues(hours: List<HourlyForecastEntry>): List<Float> =
        LineChartSetup.dayBoundaryXValues(hours.map { it.timeMillis })

    /** Whether [points] cover more than a month, at which point Past's axis labels switch from
     *  "day of week + day of month" (ambiguous once the same weekday/day-of-month recurs within
     *  the range) to "month + day of month". */
    private fun spansMoreThanAMonth(points: List<WeatherMetricsPoint>): Boolean {
        val first = points.firstOrNull()?.timestampMillis ?: return false
        val last = points.lastOrNull()?.timestampMillis ?: return false
        return last - first > PAST_MONTH_SPAN_MILLIS
    }

    /** One (x, "Mon") label per calendar day in [hours], positioned at that day's noon - only
     *  when noon actually falls within the covered data range, and skipped near the very start
     *  or end of that range where there's not enough width for the label to sit without
     *  crowding the chart edge. The label for today (if present) is [LineChartSetup.AxisLabel.highlighted]
     *  so it draws in the "current" green accent. */
    private fun noonDayOfWeekLabels(hours: List<HourlyForecastEntry>): List<LineChartSetup.AxisLabel> {
        if (hours.isEmpty()) return emptyList()
        val dataMinMillis = hours.first().timeMillis
        val dataMaxMillis = hours.last().timeMillis
        val totalRangeMillis = (dataMaxMillis - dataMinMillis).toDouble()
        if (totalRangeMillis <= 0) return emptyList()

        val now = System.currentTimeMillis()
        val calendar = Calendar.getInstance()
        val seenDayKeys = mutableSetOf<Int>()
        val labels = mutableListOf<LineChartSetup.AxisLabel>()
        for (entry in hours) {
            calendar.timeInMillis = entry.timeMillis
            val dayKey = calendar.get(Calendar.YEAR) * 1000 + calendar.get(Calendar.DAY_OF_YEAR)
            if (!seenDayKeys.add(dayKey)) continue

            calendar.set(Calendar.HOUR_OF_DAY, 12)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            val noonMillis = calendar.timeInMillis
            if (noonMillis < dataMinMillis || noonMillis > dataMaxMillis) continue

            val edgeFraction = (noonMillis - dataMinMillis) / totalRangeMillis
            if (edgeFraction < EDGE_MARGIN_FRACTION || edgeFraction > 1.0 - EDGE_MARGIN_FRACTION) continue

            labels.add(
                LineChartSetup.AxisLabel(noonMillis / 1000f, dayFormat.format(Date(noonMillis)), isSameDay(noonMillis, now))
            )
        }
        return labels
    }

    /** Hourly 24hr/48hr: night-mode style, with "now" pinned to the horizontal center - the
     *  left half is the past [windowMillis] (solid line), the right half the next [windowMillis]
     *  of forecast (dashed). The past half plots the fine-grained recorded history (as the Past
     *  range and night mode do), with any hour that has no recorded sample for a metric
     *  gap-filled from [hourly] (a backfilled or source-provided past hour). Precipitation chance
     *  isn't an observation, so its past half is the forecast chance recorded with each sample.
     *  [shownHours] are the hourly entries the cards/table show for this period - the temperature
     *  title's min/max comes from them, so all three presentations state the same low and high. */
    private fun renderCenteredHourly(
        hourly: List<HourlyForecastEntry>,
        recorded: List<WeatherMetricsPoint>,
        windowMillis: Long,
        shownHours: List<HourlyForecastEntry>
    ) {
        val nowMillis = System.currentTimeMillis()
        val startMillis = nowMillis - windowMillis
        val endMillis = nowMillis + windowMillis
        val pastRecorded = recorded.filter { it.timestampMillis in startMillis until nowMillis }
        // One hour of slack either side so the line runs all the way to both chart edges
        // (hourly entries sit on the hour; the chart clips whatever lands outside the axis).
        val pastHourly = hourly.filter { it.timeMillis in (startMillis - HOUR_MILLIS) until nowMillis }
        val futureHourly = hourly.filter { it.timeMillis in nowMillis..(endMillis + HOUR_MILLIS) }

        fun series(fromRecorded: (WeatherMetricsPoint) -> Double?, fromHourly: (HourlyForecastEntry) -> Double?): List<Pair<Long, Double>> {
            val recordedSeries = pastRecorded.mapNotNull { p -> fromRecorded(p)?.let { p.timestampMillis to it } }
            val recordedHours = recordedSeries.mapTo(HashSet()) { startOfHour(it.first) }
            val gapFill = pastHourly.mapNotNull { h ->
                if (startOfHour(h.timeMillis) in recordedHours) null else fromHourly(h)?.let { h.timeMillis to it }
            }
            val future = futureHourly.mapNotNull { h -> fromHourly(h)?.let { h.timeMillis to it } }
            return (recordedSeries + gapFill).sortedBy { it.first } + future
        }

        val dayBoundaries = midnightsBetween(startMillis, endMillis).map { it / 1000f }
        val xLabels = windowHourLabels(startMillis, endMillis, nowMillis)
        listOf(binding.forecastTempChartView, binding.forecastWindChartView, binding.forecastPrecipChartView).forEach { chart ->
            chart.xAxis.setDrawLabels(false)
            chart.xAxis.axisMinimum = startMillis / 1000f
            chart.xAxis.axisMaximum = endMillis / 1000f
            LineChartSetup.setLimitLines(chart, context, dayBoundaries)
            LineChartSetup.addAxisLabelMarkers(chart, context, xLabels)
            LineChartSetup.addCurrentTimeMarker(chart, context, nowMillis / 1000f)
        }

        renderSingleLineTemp(
            series({ it.temperatureF }, { it.temperatureF }), dashedFromMillis = nowMillis,
            rangeValues = shownHours.mapNotNull { it.temperatureF }
        )
        renderMetric(
            binding.forecastWindSection, binding.forecastWindChartFrame, binding.forecastWindChartView, binding.forecastWindEmptyText, binding.forecastWindMaxValueText,
            binding.forecastWindWatermarkText, binding.forecastWindTitleText,
            series({ it.windSpeedMph }, { it.windSpeedMph }),
            R.string.forecast_no_wind_data, R.string.forecast_no_wind,
            valueFormatter = windValueFormatter, currentValue = currentConditions?.windSpeedMph, dashedFromMillis = nowMillis
        )
        val pressureOverlay = series({ it.pressureInHg }, { it.pressureInHg }).takeIf { it.size >= 2 }.orEmpty()
        val centeredPrecip = series({ it.precipChancePct?.toDouble() }, { it.precipitationChancePct?.toDouble() })
        if (pressureOverlay.isNotEmpty()) {
            binding.forecastPrecipWatermarkText.setText(R.string.forecast_graph_precipitation_chance_pressure_watermark)
            LineChartSetup.setThresholdLines(binding.forecastPrecipChartView, context, emptyList())
            LineChartSetup.setThresholdLines(
                binding.forecastPrecipChartView, context, PRECIPITATION_CHANCE_THRESHOLDS, binding.forecastPrecipChartView.axisRight
            )
        }
        renderMetric(
            binding.forecastPrecipSection, binding.forecastPrecipChartFrame, binding.forecastPrecipChartView, binding.forecastPrecipEmptyText, binding.forecastPrecipMaxValueText,
            binding.forecastPrecipWatermarkText, binding.forecastPrecipTitleText,
            centeredPrecip,
            R.string.forecast_no_precipitation_data, R.string.forecast_no_precipitation,
            R.color.accent_cool, filled = true, valueFormatter = pctValueFormatter,
            currentValue = valueNearNow(centeredPrecip, HOUR_MILLIS / 2),
            fixedAxisRange = LineChartSetup.PERCENT_AXIS_RANGE, leftOverlayPoints = pressureOverlay,
            dashedFromMillis = nowMillis
        )
    }

    /** Local midnights strictly inside ([startMillis], [endMillis]) - the 24hr/48hr day dividers.
     *  Steps via startOfDay(+26h) rather than a fixed +24h so DST's 23/25-hour days still land on
     *  the next midnight. */
    private fun midnightsBetween(startMillis: Long, endMillis: Long): List<Long> {
        val result = mutableListOf<Long>()
        var t = startOfDay(startMillis)
        while (t < endMillis) {
            if (t > startMillis) result.add(t)
            t = startOfDay(t + DAY_MILLIS + 2 * HOUR_MILLIS)
        }
        return result
    }

    /** "3 PM"-style labels across the 24hr/48hr window, one per round hour - thinned to every
     *  2nd/3rd/4th/6th/12th hour (whichever is the smallest step keeping the count at or under
     *  [MAX_HOURLY_LABELS]); a label survives thinning by its hour-of-day being a multiple of the
     *  step, so the survivors read as round clock times (12/3/6/9 for step 3). Labels within
     *  [EDGE_MARGIN_FRACTION] of the right edge are dropped - the text draws to the right of its
     *  x and would be clipped. The current hour's label (if it survives) is highlighted green. */
    private fun windowHourLabels(startMillis: Long, endMillis: Long, nowMillis: Long): List<LineChartSetup.AxisLabel> {
        val step = hourLabelStep(((endMillis - startMillis) / HOUR_MILLIS).toInt())
        val nowHourStart = startOfHour(nowMillis)
        val lastLabelMillis = endMillis - ((endMillis - startMillis) * EDGE_MARGIN_FRACTION).toLong()
        val calendar = Calendar.getInstance()
        val labels = mutableListOf<LineChartSetup.AxisLabel>()
        var hourMillis = startOfHour(startMillis) + HOUR_MILLIS
        while (hourMillis <= lastLabelMillis) {
            calendar.timeInMillis = hourMillis
            if (calendar.get(Calendar.HOUR_OF_DAY) % step == 0) {
                labels.add(LineChartSetup.AxisLabel(hourMillis / 1000f, hourFormat.format(Date(hourMillis)), hourMillis == nowHourStart))
            }
            hourMillis += HOUR_MILLIS
        }
        return labels
    }

    /** Smallest of [HOUR_LABEL_STEPS] that keeps roughly [hourCount] hours' worth of labels down
     *  to [MAX_HOURLY_LABELS] or fewer, falling back to the largest step if even that isn't
     *  enough (only possible for an implausibly long "hourly" window). */
    private fun hourLabelStep(hourCount: Int): Int =
        HOUR_LABEL_STEPS.firstOrNull { step -> (hourCount + step - 1) / step <= MAX_HOURLY_LABELS } ?: HOUR_LABEL_STEPS.last()

    /** One (x, "Mon") label per entry in [days], positioned at that day's dateMillis (noon,
     *  matching where the data itself is plotted) - today's label is highlighted green. */
    private fun dayOfWeekLabels(days: List<DailyForecastEntry>): List<LineChartSetup.AxisLabel> {
        val now = System.currentTimeMillis()
        return days.map { d ->
            LineChartSetup.AxisLabel(d.dateMillis / 1000f, dayFormat.format(Date(d.dateMillis)), isSameDay(d.dateMillis, now))
        }
    }

    /** [rangeValues] are the temperatures the title's min/max is taken from, when that isn't simply
     *  the plotted [points] (see [renderCenteredHourly]); empty falls back to [points]. */
    private fun renderSingleLineTemp(
        points: List<Pair<Long, Double>>,
        spline: Boolean = false,
        dashedFromMillis: Long? = null,
        rangeValues: List<Double> = emptyList()
    ) {
        val collapse = points.size < 2
        setSectionCollapsed(
            binding.forecastTempSection, binding.forecastTempChartFrame, binding.forecastTempEmptyText,
            binding.forecastTempWatermarkText, binding.forecastTempTitleText, collapse
        )
        if (collapse) {
            binding.forecastTempChartView.visibility = View.GONE
            binding.forecastTempEmptyText.visibility = View.VISIBLE
            binding.forecastTempEmptyText.setText(R.string.forecast_no_temperature_data)
            binding.forecastTempMaxValueText.text = ""
        } else {
            binding.forecastTempChartView.visibility = View.VISIBLE
            binding.forecastTempEmptyText.visibility = View.GONE
            LineChartSetup.render(binding.forecastTempChartView, context, points, spline = spline, dashedFromMillis = dashedFromMillis)
            val values = rangeValues.ifEmpty { points.map { it.second } }
            setTempRangeText(values.max(), values.min())
        }
    }

    /** "min / current / max" in the temperature chart's title row. min and max are the extremes
     *  of the whole graph (of the hourly values for Hourly 24hr/48hr, so the raw-sample line and its
     *  triangles can go slightly past them), each colored to match its triangle marker (see
     *  [ExtremaMarkerRenderer]): min purple, max yellow. current is the live current-conditions temperature, colored green
     *  like the chart's "now" marker line; "--°" when no current reading is loaded. */
    private fun setTempRangeText(max: Double, min: Double) {
        val current = AppState.uiState.value.currentWeather?.temperatureF
        binding.forecastTempMaxValueText.text = SpannableStringBuilder().apply {
            append(tempValueFormatter(min), ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent_purple)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" / ")
            append(current?.let(tempValueFormatter) ?: "--°", ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent_day_marker)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" / ")
            append(tempValueFormatter(max), ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent_warm)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun renderDailyTemp(highs: List<Pair<Long, Double>>, lows: List<Pair<Long, Double>>, spline: Boolean = false) {
        val collapse = highs.size < 2 && lows.size < 2
        setSectionCollapsed(
            binding.forecastTempSection, binding.forecastTempChartFrame, binding.forecastTempEmptyText,
            binding.forecastTempWatermarkText, binding.forecastTempTitleText, collapse
        )
        if (collapse) {
            binding.forecastTempChartView.visibility = View.GONE
            binding.forecastTempEmptyText.visibility = View.VISIBLE
            binding.forecastTempEmptyText.setText(R.string.forecast_no_temperature_data)
            binding.forecastTempMaxValueText.text = ""
        } else {
            binding.forecastTempChartView.visibility = View.VISIBLE
            binding.forecastTempEmptyText.visibility = View.GONE
            LineChartSetup.renderSeries(
                binding.forecastTempChartView,
                context,
                listOf(highs to R.color.accent_warm, lows to R.color.accent_cool),
                spline
            )
            setTempRangeText((highs + lows).maxOf { it.second }, (highs + lows).minOf { it.second })
        }
    }

    /** Shared renderer for the single-line metrics (wind, precipitation, pressure): collapses
     *  the section when there's not enough data, or - when [allZeroMessageRes] is given - when
     *  every value is exactly zero. Pressure has no such all-zero case (0 inHg never happens),
     *  so its call site passes null. */
    private fun renderMetric(
        section: LinearLayout,
        chartFrame: FrameLayout,
        chart: LineChart,
        emptyText: TextView,
        maxValueText: TextView,
        watermarkText: TextView,
        titleText: TextView,
        points: List<Pair<Long, Double>>,
        noDataMessageRes: Int,
        allZeroMessageRes: Int?,
        colorRes: Int = R.color.accent_warm,
        filled: Boolean = false,
        spline: Boolean = false,
        valueFormatter: (Double) -> String = { it.roundToInt().toString() },
        fixedAxisRange: Pair<Float, Float>? = null,
        leftOverlayPoints: List<Pair<Long, Double>> = emptyList(),
        dashedFromMillis: Long? = null,
        currentValue: Double? = null
    ) {
        val noData = points.size < 2
        val allZero = !noData && allZeroMessageRes != null && points.all { it.second == 0.0 }
        val collapse = noData || allZero
        setSectionCollapsed(section, chartFrame, emptyText, watermarkText, titleText, collapse)
        if (collapse) {
            chart.visibility = View.GONE
            emptyText.visibility = View.VISIBLE
            emptyText.setText(if (noData) noDataMessageRes else allZeroMessageRes!!)
            maxValueText.text = ""
        } else {
            chart.visibility = View.VISIBLE
            emptyText.visibility = View.GONE
            if (leftOverlayPoints.isNotEmpty() && fixedAxisRange != null) {
                LineChartSetup.renderWithLeftOverlay(
                    chart, context, points, colorRes, filled, fixedAxisRange,
                    leftOverlayPoints, R.color.accent_warm, PRESSURE_DEFAULT_AXIS_RANGE_INHG, pressureAxisFormatter,
                    dashedFromMillis
                )
            } else {
                LineChartSetup.render(chart, context, points, colorRes, filled, spline, fixedAxisRange, dashedFromMillis)
            }
            setCurrentMaxText(maxValueText, currentValue, points.maxOf { it.second }, valueFormatter, colorRes)
        }
    }

    /** "current / max" in a metric chart's title row: current in green (the chart's "now" marker
     *  color), max in the graph's own line color [maxColorRes]. "--" when there's no current value. */
    private fun setCurrentMaxText(
        view: TextView, current: Double?, max: Double, valueFormatter: (Double) -> String, maxColorRes: Int
    ) {
        view.text = SpannableStringBuilder().apply {
            append(current?.let(valueFormatter) ?: "--", ForegroundColorSpan(ContextCompat.getColor(context, R.color.accent_day_marker)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" / ")
            append(valueFormatter(max), ForegroundColorSpan(ContextCompat.getColor(context, maxColorRes)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Value of the plotted point closest to now, or null when none lies within [toleranceMillis] -
     *  the "current" for series with no live reading (precipitation chance). */
    private fun valueNearNow(points: List<Pair<Long, Double>>, toleranceMillis: Long): Double? {
        val now = System.currentTimeMillis()
        return points.minByOrNull { kotlin.math.abs(it.first - now) }
            ?.takeIf { kotlin.math.abs(it.first - now) <= toleranceMillis }?.second
    }

    private val currentConditions get() = AppState.uiState.value.currentWeather

    /** Shrinks [section]/[chartFrame] to just their empty-state text's height (giving up their
     *  share of the panel's vertical space to the other sections) when [collapsed], or restores
     *  their normal equal-weight sizing otherwise. Collapsing also hides [watermarkText] and
     *  [titleText] - with no chart drawn there's nothing for the watermark to sit behind and no
     *  graph left to name, so only the empty-state message itself ("No wind data", etc.) shows. */
    private fun setSectionCollapsed(
        section: LinearLayout,
        chartFrame: FrameLayout,
        emptyText: TextView,
        watermarkText: TextView,
        titleText: TextView,
        collapsed: Boolean
    ) {
        val sectionParams = section.layoutParams as LinearLayout.LayoutParams
        sectionParams.height = if (collapsed) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        sectionParams.weight = if (collapsed) 0f else 1f
        section.layoutParams = sectionParams
        // A collapsed section is just its one-line empty message - it mustn't hold the graph
        // minimum height (phones only; 0 on tablets) that a live chart gets.
        section.minimumHeight = if (collapsed) 0 else graphMinHeightPx

        val frameParams = chartFrame.layoutParams as LinearLayout.LayoutParams
        frameParams.height = if (collapsed) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        frameParams.weight = if (collapsed) 0f else 1f
        chartFrame.layoutParams = frameParams

        val emptyTextParams = emptyText.layoutParams as FrameLayout.LayoutParams
        emptyTextParams.height = if (collapsed) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
        emptyText.layoutParams = emptyTextParams
        emptyText.setPadding(emptyText.paddingLeft, collapsedEmptyTextPaddingPx.takeIf { collapsed } ?: 0, emptyText.paddingRight, collapsedEmptyTextPaddingPx.takeIf { collapsed } ?: 0)

        watermarkText.visibility = if (collapsed) View.GONE else View.VISIBLE
        titleText.visibility = if (collapsed) View.GONE else View.VISIBLE
    }

    companion object {
        /** A noon label within this fraction of either edge of the visible x-range is dropped -
         *  not enough room to draw it without crowding the chart's border. */
        private const val EDGE_MARGIN_FRACTION = 0.05

        /** Candidate hour-of-day label steps for [hourLabelStep], smallest (densest) first -
         *  all evenly divide a 12-hour half-day so the surviving labels land on round clock
         *  times (12/3/6/9 for step 3, 12/6 for step 6, etc.), not arbitrary hours. */
        private val HOUR_LABEL_STEPS = intArrayOf(1, 2, 3, 4, 6, 12)

        /** [hourLabelStep] picks the smallest step keeping the label count at or under this -
         *  dense enough to be useful, sparse enough not to overlap on a phone-width chart. */
        private const val MAX_HOURLY_LABELS = 8

        /** Threshold for Past's axis-label format switch (see [spansMoreThanAMonth]) - 31 days
         *  so the 30-day period option never trips it, only "All" once it's actually accumulated
         *  more than a month of history. */
        private const val PAST_MONTH_SPAN_MILLIS = 31 * DAY_MILLIS

        /** Below this many points, Past's graphs are eligible for the same optional spline
         *  smoothing Daily's graphs use - a short-enough range that a spline reads as smoothing
         *  rather than inventing values between real samples. */
        private const val PAST_SPLINE_MAX_POINTS = 20

        /** Matches [SensorHistoryChartView]'s watermark opacity - fully opaque read as too bold
         *  behind the plotted line. */
        private const val WATERMARK_ALPHA = 204

        private val TEMPERATURE_THRESHOLDS = listOf(
            LineChartSetup.ThresholdLine(100f, R.color.white),
            LineChartSetup.ThresholdLine(32f, R.color.accent_purple)
        )
        private val WIND_THRESHOLDS = listOf(
            LineChartSetup.ThresholdLine(10f, R.color.white),
            LineChartSetup.ThresholdLine(20f, R.color.red)
        )
        private val PRECIPITATION_CHANCE_THRESHOLDS = listOf(
            LineChartSetup.ThresholdLine(50f, R.color.white, LineChartSetup.ThresholdDash.DOTTED),
            LineChartSetup.ThresholdLine(75f, R.color.white, LineChartSetup.ThresholdDash.DASHED)
        )

        private val tempValueFormatter: (Double) -> String = { v -> "${v.roundToInt()}°" }
        private val windValueFormatter: (Double) -> String = { v -> "${v.roundToInt()} mph" }
        private val pctValueFormatter: (Double) -> String = { v -> "${v.roundToInt()}%" }
        private val precipInValueFormatter: (Double) -> String = { v -> "%.2f in".format(v) }
        private val pressureValueFormatter: (Double) -> String = { v -> "%.2f inHg".format(v) }

        /** Left-axis tick labels for the hourly precip chart's pressure overlay - just the number;
         *  the unit lives in the tap-marker/pressure chart. */
        private val pressureAxisFormatter = object : ValueFormatter() {
            override fun getFormattedValue(value: Float): String = "%.2f".format(value)
        }

        /** Default left-axis range (inHg) for the pressure overlay; widened only if data exceeds it. */
        private val PRESSURE_DEFAULT_AXIS_RANGE_INHG = 29.5f to 30.5f
    }
}
