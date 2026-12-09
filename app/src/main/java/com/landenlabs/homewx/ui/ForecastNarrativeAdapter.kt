// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.landenlabs.homewx.R
import com.landenlabs.homewx.databinding.ItemForecastNarrativeBinding
import com.landenlabs.homewx.weather.DailyNarrative
import com.landenlabs.homewx.weather.startOfDay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The daily forecast narratives shown in [ReportPanel] when the weather icon is tapped. The
 *  day the weather panel was showing gets a highlighted stripe. */
class ForecastNarrativeAdapter : RecyclerView.Adapter<ForecastNarrativeAdapter.Holder>() {
    private var items: List<DailyNarrative> = emptyList()
    private var selectedIndex = -1
    private val dateFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    private val weekdayFormat = SimpleDateFormat("EEEE", Locale.getDefault())

    fun submit(newItems: List<DailyNarrative>, selectedIndex: Int) {
        items = newItems
        this.selectedIndex = selectedIndex
        @Suppress("NotifyDataSetChanged") // ~11 items, replaced wholesale on each open
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(ItemForecastNarrativeBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val b = holder.binding
        val context = b.root.context
        val date = Date(item.dateMillis)
        val daysAhead = ((startOfDay(item.dateMillis) - startOfDay(System.currentTimeMillis())) / DAY_MILLIS_F).let { Math.round(it) }
        val dayName = when (daysAhead) {
            0L -> context.getString(R.string.narrative_today)
            1L -> context.getString(R.string.narrative_tomorrow)
            else -> weekdayFormat.format(date)
        }
        b.narrativeDayText.text = "$dayName · ${dateFormat.format(date)}"
        b.narrativeText.text = item.text
        b.narrativeStripe.setBackgroundColor(
            context.getColor(if (position == selectedIndex) R.color.accent_cool else R.color.divider)
        )
    }

    class Holder(val binding: ItemForecastNarrativeBinding) : RecyclerView.ViewHolder(binding.root)

    private companion object {
        /** Double so a DST day (23 or 25 hours) still rounds to a whole day. */
        const val DAY_MILLIS_F = 24 * 60 * 60 * 1000.0
    }
}
