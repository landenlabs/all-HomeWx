// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.landenlabs.homewx.R
import com.landenlabs.homewx.data.NestDaySummary
import com.landenlabs.homewx.data.NestHourSummary
import com.landenlabs.homewx.data.NestThermostatMode
import com.landenlabs.homewx.databinding.ItemNestDayRowBinding
import com.landenlabs.homewx.databinding.ItemNestHourRowBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Rows of the Nest table, newest first: a [Day] header before each day's [Hour] rows. */
sealed class NestTableRow {
    data class Day(val summary: NestDaySummary, val dayLengthMillis: Long) : NestTableRow()
    data class Hour(val summary: NestHourSummary) : NestTableRow()
}

class NestHourAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<NestTableRow> = emptyList()

    fun submit(newRows: List<NestTableRow>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = if (rows[position] is NestTableRow.Day) TYPE_DAY else TYPE_HOUR

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_DAY) {
            DayHolder(ItemNestDayRowBinding.inflate(inflater, parent, false))
        } else {
            HourHolder(ItemNestHourRowBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is NestTableRow.Day -> (holder as DayHolder).bind(row)
            is NestTableRow.Hour -> (holder as HourHolder).bind(row.summary)
        }
    }

    override fun getItemCount(): Int = rows.size

    class DayHolder(private val binding: ItemNestDayRowBinding) : RecyclerView.ViewHolder(binding.root) {
        private val dateFormat = SimpleDateFormat("EEEE, MMM d", Locale.getDefault())

        fun bind(row: NestTableRow.Day) {
            val context = binding.root.context
            binding.nestDayDateText.text = dateFormat.format(Date(row.summary.dayStartMillis))
            val parts = mutableListOf<String>()
            if (row.summary.heatingMillis > 0 || row.summary.coolingMillis == 0L) {
                parts += context.getString(R.string.nest_day_heated, formatDuration(row.summary.heatingMillis), percent(row.summary.heatingMillis, row.dayLengthMillis))
            }
            if (row.summary.coolingMillis > 0) {
                parts += context.getString(R.string.nest_day_cooled, formatDuration(row.summary.coolingMillis), percent(row.summary.coolingMillis, row.dayLengthMillis))
            }
            binding.nestDayTotalText.text = parts.joinToString("  ")
            binding.nestDayTotalText.setTextColor(
                ContextCompat.getColor(context, if (row.summary.heatingMillis == 0L && row.summary.coolingMillis > 0) R.color.nest_cooling else R.color.nest_heating)
            )
        }

        private fun percent(part: Long, whole: Long): Int = if (whole <= 0) 0 else (part * 100.0 / whole).roundToInt()
    }

    class HourHolder(private val binding: ItemNestHourRowBinding) : RecyclerView.ViewHolder(binding.root) {
        private val hourFormat = SimpleDateFormat("h a", Locale.getDefault())

        fun bind(hour: NestHourSummary) {
            val context = binding.root.context
            binding.nestHourTimeText.text = hourFormat.format(Date(hour.hourStartMillis))
            binding.nestHourTempText.text = hour.avgTemperatureF?.let { NestChartView.formatF(it) } ?: DASH
            binding.nestHourOutsideText.text = hour.avgOutdoorFeelsF?.let { "${it.roundToInt()}°" } ?: DASH
            binding.nestHourOutsideText.setTextColor(
                ContextCompat.getColor(context, hour.avgOutdoorFeelsF?.let { feelsColorRes(it) } ?: R.color.text_secondary)
            )
            binding.nestHourSetText.text = setpointText(context, hour)
            binding.nestHourModeText.text = when {
                hour.mode == null -> DASH
                hour.ecoActive -> context.getString(R.string.nest_mode_eco)
                hour.mode == NestThermostatMode.UNKNOWN -> DASH
                else -> hour.mode.name
            }
            val runMillis = hour.heatingMillis + hour.coolingMillis
            binding.nestHourMinutesText.text = if (hour.slices.isEmpty()) DASH else context.getString(R.string.nest_minutes, (runMillis / 60_000.0).roundToInt())
            binding.nestHourMinutesText.setTextColor(
                ContextCompat.getColor(
                    context,
                    when {
                        hour.coolingMillis > hour.heatingMillis -> R.color.nest_cooling
                        runMillis > 0 -> R.color.nest_heating
                        else -> R.color.text_secondary
                    }
                )
            )
            binding.nestHourBar.setSlices(hour.slices, hour.elapsedFraction)
        }

        private fun setpointText(context: Context, hour: NestHourSummary): String {
            val heat = hour.heatSetpointF?.let { "${it.roundToInt()}°" }
            val cool = hour.coolSetpointF?.let { "${it.roundToInt()}°" }
            return when {
                heat != null && cool != null -> context.getString(R.string.nest_setpoint_range, heat, cool)
                else -> heat ?: cool ?: DASH
            }
        }
    }

    companion object {
        private const val TYPE_DAY = 0
        private const val TYPE_HOUR = 1
        private const val DASH = "—"

        /** Color band for an outside feels-like value; first match wins (pink below freezing,
         *  purple cold, white mild, yellow warm, red hot). Uses the rounded value shown in the
         *  cell, so e.g. "32°" is never pink. */
        fun feelsColorRes(feelsF: Double): Int {
            val shown = feelsF.roundToInt()
            return when {
                shown < 32 -> R.color.nest_feels_freezing
                shown < 50 -> R.color.nest_feels_cold
                shown < 80 -> R.color.nest_feels_mild
                shown < 90 -> R.color.nest_feels_warm
                else -> R.color.nest_feels_hot
            }
        }

        fun formatDuration(millis: Long): String {
            val totalMinutes = (millis / 60_000.0).roundToInt()
            val h = totalMinutes / 60
            val m = totalMinutes % 60
            return if (h > 0) "${h}h ${m}m" else "${m}m"
        }
    }
}
