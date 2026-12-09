// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.landenlabs.homewx.databinding.PanelReportBinding

/**
 * Drives panel_report.xml, the scrolling report <include>d over the weather panel in every
 * activity_main.xml variant: a back arrow, a title, a "Source · updated" line and a list.
 * Several features share the one view, so each [show] names its [Content]; a feature only
 * touches the panel while it's showing that feature's content (see [isShowing]), which stops
 * e.g. an alert refresh from replacing the forecast narratives someone is reading.
 */
class ReportPanel(
    private val panel: PanelReportBinding,
    onBack: () -> Unit
) {
    enum class Content { ALERTS, FORECAST_NARRATIVE }

    /** What's on screen now, or null while the panel is closed. */
    var content: Content? = null
        private set

    init {
        panel.reportBackButton.setOnClickListener { onBack() }
        panel.reportRecyclerView.layoutManager = LinearLayoutManager(panel.root.context)
    }

    fun isShowing(content: Content): Boolean = this.content == content

    fun show(
        content: Content,
        title: CharSequence,
        source: CharSequence,
        adapter: RecyclerView.Adapter<*>,
        scrollToPosition: Int = 0
    ) {
        this.content = content
        setHeader(title, source)
        // Re-setting the same adapter would make RecyclerView drop and rebuild every row.
        if (panel.reportRecyclerView.adapter !== adapter) panel.reportRecyclerView.adapter = adapter
        panel.root.visibility = View.VISIBLE
        (panel.reportRecyclerView.layoutManager as LinearLayoutManager)
            .scrollToPositionWithOffset(scrollToPosition.coerceAtLeast(0), 0)
    }

    fun setHeader(title: CharSequence, source: CharSequence) {
        panel.reportPanelTitle.text = title
        panel.reportPanelSource.text = source
    }

    fun close() {
        content = null
        panel.root.visibility = View.GONE
    }
}
