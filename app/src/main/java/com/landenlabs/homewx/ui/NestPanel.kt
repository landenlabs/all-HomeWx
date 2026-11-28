// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.NestRunTimeline
import com.landenlabs.homewx.data.NestSample
import com.landenlabs.homewx.data.NestThermostat
import com.landenlabs.homewx.data.RunState
import com.landenlabs.homewx.databinding.PanelNestBinding
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * The Nest tab (wxdata flavor only): one thermostat's strip chart, or its hourly run-time table.
 * Both views come from the same [NestRunTimeline] segments, so the chart's shaded bands and the
 * table's bars always agree. Inflates itself into [container].
 */
class NestPanel(container: ViewGroup) {

    private val context = container.context
    private val binding = PanelNestBinding.inflate(LayoutInflater.from(context), container, false)
    val root: View get() = binding.root

    private val chartView = NestChartView(context)
    private val tableAdapter = NestHourAdapter()
    private val timeline = NestRunTimeline()

    private var showTable = false
    private var periodHours: Int? = 24
    private var lastSamples: List<NestSample> = emptyList()
    private var lastThermostat: NestThermostat? = null
    private var lastOutdoorFeelsF: Double? = null
    /** Non-null while the chart is borrowed into a full-screen dialog (long-press toggles). */
    private var fullScreenDialog: FullScreenViewDialog? = null

    init {
        container.addView(root)
        chartView.view.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        binding.nestChartContainer.addView(chartView.view)
        chartView.setOnLongPress(::toggleFullScreen)
        binding.nestTableRecyclerView.layoutManager = LinearLayoutManager(context)
        binding.nestTableRecyclerView.adapter = tableAdapter

        binding.nestViewToggleButton.setOnClickListener {
            showTable = !showTable
            applyPresentation()
            redraw()
        }
        binding.nestPeriodGroup.setOnCheckedChangeListener { _, checkedId ->
            periodHours = when (checkedId) {
                binding.nestPeriod48.id -> 48
                binding.nestPeriod72.id -> 72
                binding.nestPeriodAll.id -> null
                else -> 24
            }
            redraw()
        }
        applyPresentation()
    }

    /** Called when the tab is shown - drops any pan/zoom and scrolls the table back to "now". */
    fun resetView() {
        fullScreenDialog?.dismiss()
        chartView.resetView()
        binding.nestTableRecyclerView.scrollToPosition(0)
    }

    /** [thermostat] = latest live reading (null before the first poll); [samples] = full retained
     *  history for it, ascending; [outdoorFeelsF] = current outside feels-like (null if no fresh
     *  weather); [error] = last poll error, shown above the chart. */
    fun render(thermostat: NestThermostat?, samples: List<NestSample>, outdoorFeelsF: Double?, error: String?) {
        lastThermostat = thermostat
        lastOutdoorFeelsF = outdoorFeelsF
        lastSamples = samples
        binding.nestStatusText.text = when {
            error != null -> context.getString(R.string.nest_status_error, error)
            samples.size < 2 -> context.getString(R.string.nest_status_collecting)
            else -> ""
        }
        binding.nestStatusText.visibility = if (binding.nestStatusText.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        redraw()
    }

    /** Long-press: split screen -> full screen with the color legend, and back again. */
    private fun toggleFullScreen() {
        fullScreenDialog?.let {
            it.dismiss()
            return
        }
        chartView.setLegendVisible(true)
        fullScreenDialog = FullScreenViewDialog(context, chartView.view) {
            fullScreenDialog = null
            chartView.setLegendVisible(false)
        }.also { it.show() }
    }

    private fun applyPresentation() {
        binding.nestChartContainer.visibility = if (showTable) View.GONE else View.VISIBLE
        binding.nestTableContainer.visibility = if (showTable) View.VISIBLE else View.GONE
        binding.nestViewToggleButton.setImageResource(if (showTable) R.drawable.ic_graph else R.drawable.ic_table)
        binding.nestViewToggleButton.contentDescription =
            context.getString(if (showTable) R.string.nest_switch_to_chart else R.string.nest_switch_to_table)
    }

    private fun redraw() {
        val now = System.currentTimeMillis()
        val since = periodHours?.let { now - TimeUnit.HOURS.toMillis(it.toLong()) } ?: 0L
        val samples = lastSamples.filter { it.timestampMillis >= since }
        val segments = timeline.segments(lastSamples, now).filter { it.endMillis > since }

        val dayStart = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val allSegments = timeline.segments(lastSamples, now)
        val heatToday = timeline.runMillisBetween(allSegments, dayStart, now, RunState.HEATING)
        val coolToday = timeline.runMillisBetween(allSegments, dayStart, now, RunState.COOLING)
        val ranToday = when {
            coolToday > heatToday -> context.getString(R.string.nest_cooled_today, NestHourAdapter.formatDuration(coolToday))
            lastSamples.isNotEmpty() -> context.getString(R.string.nest_ran_today, NestHourAdapter.formatDuration(heatToday))
            else -> ""
        }
        chartView.setCurrent(lastThermostat, lastOutdoorFeelsF, ranToday)

        if (showTable) {
            tableAdapter.submit(tableRows(since, now))
        } else {
            // Clip the first band to the period start so it doesn't extend left of the data.
            val clipped = segments.map { if (it.startMillis < since) it.copy(startMillis = since) else it }
            chartView.render(samples, clipped, MAX_GAP_MILLIS)
        }
    }

    /** Newest first: each day's header (with its total run time) followed by its hours. */
    private fun tableRows(since: Long, now: Long): List<NestTableRow> {
        val hours = timeline.hourly(lastSamples, now, since)
        val days = timeline.daily(lastSamples, now, since).associateBy { it.dayStartMillis }
        val rows = mutableListOf<NestTableRow>()
        var currentDay: Long? = null
        val calendar = Calendar.getInstance()
        for (hour in hours) {
            calendar.timeInMillis = hour.hourStartMillis
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            val dayStart = calendar.timeInMillis
            if (dayStart != currentDay) {
                currentDay = dayStart
                days[dayStart]?.let { day ->
                    calendar.add(Calendar.DAY_OF_YEAR, 1)
                    val dayLength = minOf(calendar.timeInMillis, now) - dayStart
                    rows += NestTableRow.Day(day, dayLength)
                }
            }
            rows += NestTableRow.Hour(hour)
        }
        return rows
    }

    companion object {
        private const val MAX_GAP_MILLIS = 2 * NestRunTimeline.DEFAULT_POLL_INTERVAL_MILLIS
    }
}
