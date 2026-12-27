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
import com.landenlabs.homewx.data.WeatherMetricsPoint
import com.landenlabs.homewx.databinding.ItemForecastPastCardBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Recorded weather-metrics history cards: temperature, condition icon, wind, precipitation
 *  (with the same drop icon the forecast cards use, shown whenever any rain was recorded) and
 *  pressure. Older rows recorded before the history store tracked temperature/icon will have
 *  nulls for those - render as best-effort ("--" / the fallback icon) rather than hiding the
 *  whole card. */
class PastForecastAdapter(private val onItemClick: (WeatherMetricsPoint) -> Unit) : RecyclerView.Adapter<PastForecastAdapter.ViewHolder>() {

    private var points: List<WeatherMetricsPoint> = emptyList()
    private val timeFormat = SimpleDateFormat("EEE h:mm a", Locale.getDefault())

    fun submit(newPoints: List<WeatherMetricsPoint>) {
        if (newPoints == points) return
        points = newPoints
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, position: Int): ViewHolder {
        val binding = ItemForecastPastCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding, timeFormat)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(points[position], onItemClick)

    override fun getItemCount(): Int = points.size

    class ViewHolder(
        private val binding: ItemForecastPastCardBinding,
        private val timeFormat: SimpleDateFormat
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(point: WeatherMetricsPoint, onItemClick: (WeatherMetricsPoint) -> Unit) {
            binding.root.setOnClickListener { onItemClick(point) }
            binding.pastCardTimeText.text = timeFormat.format(Date(point.timestampMillis))
            binding.pastCardIcon.setWeatherIcon(point.iconKey, point.timestampMillis)
            val context = binding.root.context
            val tempRounded = point.temperatureF?.roundToInt()
            binding.pastCardTempText.text = tempRounded?.let { "$it°F" } ?: "--"
            binding.pastCardTempText.setTextColor(ContextCompat.getColor(context, cardTempColorRes(tempRounded)))
            val windRounded = point.windSpeedMph?.roundToInt()
            binding.pastCardWindText.text = windRounded?.let { "$it mph" } ?: "--"
            binding.pastCardWindText.setTextColor(ContextCompat.getColor(context, cardWindColorRes(windRounded)))

            val precipIn = point.precipitationIn
            binding.pastCardPrecipText.text = precipIn?.let { "%.2f in".format(it) } ?: "--"
            binding.pastCardPrecipIcon.visibility = if (precipIn != null && precipIn > 0) View.VISIBLE else View.GONE

            binding.pastCardPressureText.text = point.pressureInHg?.let { "%.2f inHg".format(it) } ?: "--"
        }
    }
}
