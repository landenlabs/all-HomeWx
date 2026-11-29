// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import java.util.Calendar
import java.util.TimeZone

/** What the furnace/AC was doing over a stretch of time. [UNKNOWN] = no usable sample (poll gap,
 *  thermostat offline, or before recording started) - drawn distinctly so an outage never reads
 *  as "furnace off". */
enum class RunState { HEATING, COOLING, IDLE, UNKNOWN }

/** [startMillis] inclusive, [endMillis] exclusive. */
data class RunSegment(val startMillis: Long, val endMillis: Long, val state: RunState) {
    val durationMillis: Long get() = endMillis - startMillis
}

/** A slice of one hour's bar, as fractions 0..1 of the hour. */
data class BarSlice(val startFraction: Float, val endFraction: Float, val state: RunState)

data class NestHourSummary(
    val hourStartMillis: Long,
    val avgTemperatureF: Double?,
    /** Mean outside feels-like (wind chill / heat index) over the hour's samples. */
    val avgOutdoorFeelsF: Double?,
    /** Mean outside temperature / wind over the hour's samples. Samples are evenly spaced (one per
     *  poll), so this is a time-weighted average of whatever reading was current at each poll. */
    val avgOutdoorTempF: Double? = null,
    val avgWindSpeedMph: Double? = null,
    /** Last value seen in the hour - setpoints/mode are step values, so "last" is what was in force at the end. */
    val heatSetpointF: Double?,
    val coolSetpointF: Double?,
    val mode: NestThermostatMode?,
    val ecoActive: Boolean,
    val heatingMillis: Long,
    val coolingMillis: Long,
    /** Covers every minute of the hour up to [elapsedFraction]; gaps are [RunState.UNKNOWN] slices. */
    val slices: List<BarSlice>,
    /** 1 for a finished hour; less for the current one (the bar is blank past "now"). */
    val elapsedFraction: Float,
    val sampleCount: Int = 0,
    /** Time in the hour with a known run state (heating, cooling or idle) - 0 means no data. */
    val knownMillis: Long = 0L
)

data class NestDaySummary(val dayStartMillis: Long, val heatingMillis: Long, val coolingMillis: Long)

/**
 * Turns recorded [NestSample]s into run intervals. Each sample's state holds until the next
 * sample (step semantics - the same rule the chart's shaded bands use, so table and chart always
 * agree). A gap longer than [maxGapMillis] between samples is not bridged: the earlier sample's
 * state is kept for one [pollIntervalMillis], and the rest of the gap becomes [RunState.UNKNOWN].
 */
class NestRunTimeline(
    private val pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
    private val maxGapMillis: Long = 2 * pollIntervalMillis,
    private val timeZone: TimeZone = TimeZone.getDefault()
) {

    fun segments(samples: List<NestSample>, nowMillis: Long): List<RunSegment> {
        val raw = mutableListOf<RunSegment>()
        samples.forEachIndexed { index, sample ->
            val start = sample.timestampMillis
            val next = samples.getOrNull(index + 1)?.timestampMillis ?: nowMillis
            if (next <= start) return@forEachIndexed
            val state = stateOf(sample)
            if (next - start <= maxGapMillis) {
                raw += RunSegment(start, next, state)
            } else {
                val heldUntil = start + pollIntervalMillis
                raw += RunSegment(start, heldUntil, state)
                raw += RunSegment(heldUntil, next, RunState.UNKNOWN)
            }
        }
        return merge(raw)
    }

    /** Newest hour first, from the hour containing [sinceMillis] (clamped to the first sample) through the current hour. */
    fun hourly(samples: List<NestSample>, nowMillis: Long, sinceMillis: Long = 0L): List<NestHourSummary> {
        if (samples.isEmpty()) return emptyList()
        val segments = segments(samples, nowMillis)
        val firstHour = floorToHour(maxOf(sinceMillis, samples.first().timestampMillis))
        val result = mutableListOf<NestHourSummary>()
        var hourStart = firstHour
        while (hourStart <= nowMillis) {
            val hourEnd = addHours(hourStart, 1)
            result += summarizeHour(hourStart, hourEnd, samples, segments, nowMillis)
            hourStart = hourEnd
        }
        return result.asReversed()
    }

    /** Run time per calendar day, newest first, for every day that has samples. */
    fun daily(samples: List<NestSample>, nowMillis: Long, sinceMillis: Long = 0L): List<NestDaySummary> {
        if (samples.isEmpty()) return emptyList()
        val segments = segments(samples, nowMillis)
        val result = mutableListOf<NestDaySummary>()
        var dayStart = floorToDay(maxOf(sinceMillis, samples.first().timestampMillis))
        while (dayStart <= nowMillis) {
            val dayEnd = addDays(dayStart, 1)
            result += NestDaySummary(
                dayStart,
                overlapMillis(segments, dayStart, dayEnd, RunState.HEATING),
                overlapMillis(segments, dayStart, dayEnd, RunState.COOLING)
            )
            dayStart = dayEnd
        }
        return result.asReversed()
    }

    fun runMillisBetween(segments: List<RunSegment>, fromMillis: Long, toMillis: Long, state: RunState): Long =
        overlapMillis(segments, fromMillis, toMillis, state)

    private fun summarizeHour(
        hourStart: Long,
        hourEnd: Long,
        samples: List<NestSample>,
        segments: List<RunSegment>,
        nowMillis: Long
    ): NestHourSummary {
        val hourLength = (hourEnd - hourStart).toFloat()
        val visibleEnd = minOf(hourEnd, nowMillis)
        val slices = mutableListOf<BarSlice>()
        var cursor = hourStart
        // Segments are sorted and non-overlapping: start at the first one ending after hourStart.
        var index = lowerBound(segments.size) { segments[it].endMillis > hourStart }
        while (index < segments.size && segments[index].startMillis < visibleEnd) {
            val segment = segments[index++]
            val start = maxOf(segment.startMillis, hourStart)
            val end = minOf(segment.endMillis, visibleEnd)
            if (start > cursor) slices += slice(cursor, start, hourStart, hourLength, RunState.UNKNOWN)
            slices += slice(start, end, hourStart, hourLength, segment.state)
            cursor = end
        }
        if (cursor < visibleEnd) slices += slice(cursor, visibleEnd, hourStart, hourLength, RunState.UNKNOWN)

        val firstInHour = lowerBound(samples.size) { samples[it].timestampMillis >= hourStart }
        val afterHour = lowerBound(samples.size) { samples[it].timestampMillis >= hourEnd }
        val inHour = samples.subList(firstInHour, afterHour)
        // Setpoint/mode in force at the end of the hour: the last sample before it.
        val lastAtOrBefore = samples.getOrNull(lowerBound(samples.size) { samples[it].timestampMillis >= visibleEnd } - 1)
        val temps = inHour.mapNotNull { it.temperatureF }
        return NestHourSummary(
            hourStartMillis = hourStart,
            avgTemperatureF = temps.takeIf { it.isNotEmpty() }?.average(),
            avgOutdoorFeelsF = inHour.mapNotNull { it.outdoorFeelsF }.takeIf { it.isNotEmpty() }?.average(),
            avgOutdoorTempF = inHour.mapNotNull { it.outdoorTempF }.takeIf { it.isNotEmpty() }?.average(),
            avgWindSpeedMph = inHour.mapNotNull { it.windSpeedMph }.takeIf { it.isNotEmpty() }?.average(),
            sampleCount = inHour.size,
            knownMillis = overlapMillis(segments, hourStart, visibleEnd, RunState.HEATING) +
                overlapMillis(segments, hourStart, visibleEnd, RunState.COOLING) +
                overlapMillis(segments, hourStart, visibleEnd, RunState.IDLE),
            heatSetpointF = lastAtOrBefore?.heatSetpointF,
            coolSetpointF = lastAtOrBefore?.coolSetpointF,
            mode = lastAtOrBefore?.mode,
            ecoActive = lastAtOrBefore?.ecoActive == true,
            heatingMillis = overlapMillis(segments, hourStart, visibleEnd, RunState.HEATING),
            coolingMillis = overlapMillis(segments, hourStart, visibleEnd, RunState.COOLING),
            slices = slices,
            elapsedFraction = ((visibleEnd - hourStart) / hourLength).coerceIn(0f, 1f)
        )
    }

    private fun slice(from: Long, to: Long, hourStart: Long, hourLength: Float, state: RunState) =
        BarSlice((from - hourStart) / hourLength, (to - hourStart) / hourLength, state)

    private fun overlapMillis(segments: List<RunSegment>, from: Long, to: Long, state: RunState): Long {
        var total = 0L
        var index = lowerBound(segments.size) { segments[it].endMillis > from }
        while (index < segments.size && segments[index].startMillis < to) {
            val segment = segments[index++]
            if (segment.state == state) total += minOf(segment.endMillis, to) - maxOf(segment.startMillis, from)
        }
        return total
    }

    /** First index in 0 until [size] where [isAtOrPast] is true (it must be monotonic), else [size]. */
    private inline fun lowerBound(size: Int, isAtOrPast: (Int) -> Boolean): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (isAtOrPast(mid)) high = mid else low = mid + 1
        }
        return low
    }

    private fun stateOf(sample: NestSample): RunState = when {
        !sample.online -> RunState.UNKNOWN
        sample.hvacStatus == NestHvacStatus.HEATING -> RunState.HEATING
        sample.hvacStatus == NestHvacStatus.COOLING -> RunState.COOLING
        sample.hvacStatus == NestHvacStatus.OFF -> RunState.IDLE
        else -> RunState.UNKNOWN
    }

    private fun merge(segments: List<RunSegment>): List<RunSegment> {
        val merged = mutableListOf<RunSegment>()
        for (segment in segments) {
            val last = merged.lastOrNull()
            if (last != null && last.state == segment.state && last.endMillis == segment.startMillis) {
                merged[merged.lastIndex] = last.copy(endMillis = segment.endMillis)
            } else {
                merged += segment
            }
        }
        return merged
    }

    private fun calendarAt(millis: Long) = Calendar.getInstance(timeZone).apply { timeInMillis = millis }

    fun floorToHour(millis: Long): Long = calendarAt(millis).apply {
        set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun floorToDay(millis: Long): Long = calendarAt(millis).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // Calendar arithmetic (not +3_600_000) so DST-change days get their real 23/25 hours.
    private fun addHours(millis: Long, hours: Int): Long = calendarAt(millis).apply { add(Calendar.HOUR_OF_DAY, hours) }.timeInMillis
    private fun addDays(millis: Long, days: Int): Long = calendarAt(millis).apply { add(Calendar.DAY_OF_YEAR, days) }.timeInMillis

    companion object {
        const val DEFAULT_POLL_INTERVAL_MILLIS = 3 * 60 * 1000L
    }
}
