// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * The `nest_hourly` CSV for Share and Drive upload: one row per thermostat per hour, computed
 * from the stored 3-minute [NestSample]s with [NestRunTimeline] - the same code the Nest tab's
 * hourly table uses, so `run_minutes` equals that table's "Ran" column. Derived data: it is not
 * in the backup zip (import rebuilds nothing from it), since the samples it comes from are.
 *
 * Run columns are blank for an hour with no known state (app not running, thermostat offline) -
 * "no data" is not "furnace off". `known_minutes` says how much of the hour was covered.
 *
 * [SCHEMA_VERSION] follows the BackupManager column rules: add at the end, never rename/reorder.
 */
object NestHourlyCsv {

    const val TABLE = "nest_hourly"
    const val SCHEMA_VERSION = 1

    val COLUMNS = listOf(
        "device_name", "hour_start_millis", "hour_local",
        "run_minutes", "heat_minutes", "cool_minutes", "known_minutes", "samples",
        "avg_indoor_f", "heat_setpoint_f", "cool_setpoint_f", "mode", "eco",
        "avg_outdoor_feels_f", "avg_outdoor_temp_f", "avg_wind_mph"
    )

    /**
     * Rows for hours starting in [fromMillis, toMillis) (null = unbounded), oldest first, grouped by
     * device. [samplesByDevice] must be ascending per device and should include the last sample
     * before [fromMillis], whose state carries into the first hour. Returns (row count, CSV text).
     */
    fun build(
        samplesByDevice: Map<String, List<NestSample>>,
        fromMillis: Long?,
        toMillis: Long?,
        nowMillis: Long,
        timeline: NestRunTimeline = NestRunTimeline(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Pair<Int, String> {
        val hourFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { this.timeZone = timeZone }
        val out = StringBuilder(COLUMNS.joinToString(",")).append('\n')
        var count = 0
        val end = if (toMillis != null) minOf(toMillis, nowMillis) else nowMillis
        for ((device, samples) in samplesByDevice.toSortedMap()) {
            if (samples.isEmpty()) continue
            val hours = timeline.hourly(samples, end, fromMillis ?: 0L).asReversed()
            for (hour in hours) {
                if (hour.hourStartMillis >= end) continue
                if (fromMillis != null && hour.hourStartMillis < fromMillis) continue
                val known = hour.knownMillis > 0
                val fields = listOf(
                    device,
                    hour.hourStartMillis.toString(),
                    hourFormat.format(Date(hour.hourStartMillis)),
                    if (known) ((hour.heatingMillis + hour.coolingMillis) / 60_000.0).roundToInt().toString() else "",
                    if (known) minutes(hour.heatingMillis) else "",
                    if (known) minutes(hour.coolingMillis) else "",
                    minutes(hour.knownMillis),
                    hour.sampleCount.toString(),
                    decimal(hour.avgTemperatureF),
                    decimal(hour.heatSetpointF),
                    decimal(hour.coolSetpointF),
                    hour.mode?.name.orEmpty(),
                    if (hour.ecoActive) "1" else "0",
                    decimal(hour.avgOutdoorFeelsF),
                    decimal(hour.avgOutdoorTempF),
                    decimal(hour.avgWindSpeedMph)
                )
                out.append(fields.joinToString(",") { Csv.field(it) }).append('\n')
                count++
            }
        }
        return count to out.toString()
    }

    private fun minutes(millis: Long): String = String.format(Locale.US, "%.1f", millis / 60_000.0)

    private fun decimal(value: Double?): String =
        value?.takeUnless { it.isNaN() }?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
}
