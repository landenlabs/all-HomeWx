// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.landenlabs.homewx.R
import com.landenlabs.homewx.databinding.PanelRiverGraphsBinding
import com.landenlabs.homewx.rivers.GaugeReading
import com.landenlabs.homewx.rivers.GaugeSite

/** One [RiverGaugeChartView] per currently-selected gauge, same shape as [SensorGraphsPanel]. */
class RiverGraphsPanel(container: ViewGroup) {

    private val context = container.context
    private val binding = PanelRiverGraphsBinding.inflate(LayoutInflater.from(context), container, false)
    val root: View get() = binding.root
    private val chartContainer = binding.riverGraphsChartContainer
    private val density = context.resources.displayMetrics.density
    /** Per-chart floor (0 on tablets) - below it the stack scrolls instead of squashing charts. */
    private val graphMinHeightPx = context.resources.getDimensionPixelSize(R.dimen.graph_min_height)

    private val chartsBySiteId = mutableMapOf<String, RiverGaugeChartView>()

    init {
        container.addView(root)
    }

    /** Rebuilds one chart per gauge, replacing whatever was there before, when the set of
     *  selected gauges (by site id, in order) has changed since the last call. Either way,
     *  refreshes each chart's current-value/gauge-name text, since [latestReadings] changes
     *  every refresh even when the selected gauge set doesn't. */
    fun setGauges(gauges: List<GaugeSite>, latestReadings: Map<String, GaugeReading>) {
        // Feature off or no gauges picked: describe the feature and where to configure it.
        binding.riverGraphsEmptyText.visibility = if (gauges.isEmpty()) View.VISIBLE else View.GONE
        binding.riverGraphsScroll.visibility = if (gauges.isEmpty()) View.GONE else View.VISIBLE
        if (gauges.map { it.siteId } != chartsBySiteId.keys.toList()) {
            rebuild(gauges)
        }
        gauges.forEach { gauge ->
            chartsBySiteId[gauge.siteId]?.setGaugeNameAndCurrentValues(gauge.name, latestReadings[gauge.siteId])
        }
    }

    /** Called when this panel is made visible - drops any pan/zoom left from last time. */
    fun resetView() {
        chartsBySiteId.values.forEach { it.resetView() }
        fullscreenSiteId = null
        applyFullscreen()
        binding.riverGraphsScroll.scrollTo(0, 0)
    }

    /** Gauge whose chart is expanded (via long-press) to fill the panel, or null for the row layout. */
    private var fullscreenSiteId: String? = null

    private fun toggleFullscreen(siteId: String) {
        fullscreenSiteId = if (fullscreenSiteId == siteId) null else siteId
        applyFullscreen()
    }

    private fun applyFullscreen() {
        val full = fullscreenSiteId
        chartsBySiteId.forEach { (id, chart) ->
            chart.view.visibility = if (full == null || full == id) View.VISIBLE else View.GONE
        }
    }

    private fun rebuild(gauges: List<GaugeSite>) {
        chartContainer.removeAllViews()
        chartsBySiteId.clear()
        fullscreenSiteId = null
        val marginPx = (8 * density).toInt()

        gauges.forEach { gauge ->
            val chartView = RiverGaugeChartView(context)
            chartView.view.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            chartView.view.minimumHeight = graphMinHeightPx
            chartContainer.addView(chartView.view)
            chartView.setOnLongPress { toggleFullscreen(gauge.siteId) }
            chartsBySiteId[gauge.siteId] = chartView
        }
    }

    fun render(siteId: String, levelPoints: List<Pair<Long, Double>>, flowPoints: List<Pair<Long, Double>>) {
        chartsBySiteId[siteId]?.renderHistory(levelPoints, flowPoints)
    }
}
