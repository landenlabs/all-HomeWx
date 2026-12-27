// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.landenlabs.homewx.R
import com.landenlabs.homewx.databinding.ItemForecastCardBinding
import com.landenlabs.homewx.weather.DailyForecastEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Cards tied for the highest precipitation chance of the whole set (when that chance is >= 50%)
 *  get a blue border. Failing that, cards tied for the highest high temp get yellow high-temp
 *  text plus a yellow border. Failing that, cards tied for the lowest low temp get purple
 *  low-temp text plus a purple border. Only the first matching condition's border is drawn.
 *  Independent of borders, temps at/below 32°F are purple and winds at/above 20 mph are red. */
class DailyForecastAdapter(private val onItemClick: (DailyForecastEntry) -> Unit) : RecyclerView.Adapter<DailyForecastAdapter.ViewHolder>() {

    private var days: List<DailyForecastEntry> = emptyList()
    private var maxHighRounded: Int? = null
    private var minLowRounded: Int? = null
    private var maxPrecipPct: Int? = null
    private val dayFormat = SimpleDateFormat("EEE MMM d", Locale.getDefault())

    fun submit(newDays: List<DailyForecastEntry>) {
        if (newDays == days) return
        days = newDays
        maxHighRounded = newDays.mapNotNull { it.highF?.roundToInt() }.maxOrNull()
        minLowRounded = newDays.mapNotNull { it.lowF?.roundToInt() }.minOrNull()
        maxPrecipPct = newDays.mapNotNull { it.precipitationChancePct }.maxOrNull()
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, position: Int): ViewHolder {
        val binding = ItemForecastCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding, dayFormat)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) =
        holder.bind(days[position], maxHighRounded, minLowRounded, maxPrecipPct, onItemClick)

    override fun getItemCount(): Int = days.size

    class ViewHolder(
        private val binding: ItemForecastCardBinding,
        private val dayFormat: SimpleDateFormat
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            entry: DailyForecastEntry,
            maxHighRounded: Int?,
            minLowRounded: Int?,
            maxPrecipPct: Int?,
            onItemClick: (DailyForecastEntry) -> Unit
        ) {
            val context = binding.root.context
            binding.root.setOnClickListener { onItemClick(entry) }
            binding.forecastCardDateText.text = dayFormat.format(Date(entry.dateMillis))
            binding.forecastCardDateText.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isCurrentDay(entry.dateMillis)) R.color.accent_day_marker else R.color.accent_cool
                )
            )
            binding.forecastCardIcon.setWeatherIcon(entry.iconKey, entry.dateMillis)

            val highRounded = entry.highF?.roundToInt()
            binding.forecastCardHighText.text = highRounded?.let { "$it°F" } ?: "--"
            val isMaxHigh = highRounded != null && highRounded == maxHighRounded
            binding.forecastCardHighText.setTextColor(
                ContextCompat.getColor(context, cardTempColorRes(highRounded, isHottest = isMaxHigh))
            )

            val windRounded = entry.windMaxMph?.roundToInt()
            binding.forecastCardWindText.text = windRounded?.let { "$it mph" } ?: "--"
            binding.forecastCardWindText.setTextColor(ContextCompat.getColor(context, cardWindColorRes(windRounded)))

            val lowRounded = entry.lowF?.roundToInt()
            binding.forecastCardLowText.text = lowRounded?.let { "$it°F" } ?: "--"
            val isMinLow = lowRounded != null && lowRounded == minLowRounded
            binding.forecastCardLowText.setTextColor(
                ContextCompat.getColor(context, cardTempColorRes(lowRounded, isColdest = isMinLow))
            )

            val precipChance = entry.precipitationChancePct
            binding.forecastCardPrecipText.text = precipChance?.let { "$it%" } ?: "--"
            binding.forecastCardPrecipText.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (precipChance != null && precipChance >= 50) R.color.accent_cool else R.color.text_primary
                )
            )
            binding.forecastCardPrecipIcon.visibility = if (precipChance != null && precipChance > 0) View.VISIBLE else View.GONE
            val isMaxPrecip = precipChance != null && maxPrecipPct != null &&
                precipChance == maxPrecipPct && maxPrecipPct >= 50
            binding.root.setBackgroundResource(
                when {
                    isMaxPrecip -> R.drawable.bg_forecast_card_precip_alert
                    isMaxHigh -> R.drawable.bg_forecast_card_max_temp_alert
                    isMinLow -> R.drawable.bg_forecast_card_min_temp_alert
                    else -> R.drawable.bg_forecast_card
                }
            )
        }
    }
}

/** Whether [dateMillis] falls on the same calendar day as now - the daily card whose date text
 *  gets the "current day" green instead of the usual blue, matching [isCurrentHour]'s hourly
 *  equivalent. */
private fun isCurrentDay(dateMillis: Long): Boolean {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = System.currentTimeMillis()
    val nowYear = calendar.get(Calendar.YEAR)
    val nowDayOfYear = calendar.get(Calendar.DAY_OF_YEAR)

    calendar.timeInMillis = dateMillis
    return calendar.get(Calendar.YEAR) == nowYear &&
        calendar.get(Calendar.DAY_OF_YEAR) == nowDayOfYear
}
