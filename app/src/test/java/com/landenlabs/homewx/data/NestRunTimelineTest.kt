// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NestRunTimelineTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val timeline = NestRunTimeline(timeZone = utc)
    private val min = 60_000L
    /** 2026-11-27 07:00:00 UTC. */
    private val t0 = 1_795_762_800_000L

    private fun sample(minute: Int, hvac: NestHvacStatus, online: Boolean = true, temp: Double? = 70.0, heat: Double? = 70.0) =
        NestSample(t0 + minute * min, online, temp, heat, null, NestThermostatMode.HEAT, hvac, ecoActive = false)

    /** A sample every 3 minutes for [count] polls starting at [fromMinute]. */
    private fun polls(fromMinute: Int, count: Int, hvac: NestHvacStatus) =
        (0 until count).map { sample(fromMinute + it * 3, hvac) }

    @Test fun stateHoldsUntilNextSample() {
        val samples = polls(0, 4, NestHvacStatus.OFF) + polls(12, 3, NestHvacStatus.HEATING) + polls(21, 2, NestHvacStatus.OFF)
        val segments = timeline.segments(samples, nowMillis = t0 + 24 * min)
        assertEquals(
            listOf(
                RunSegment(t0, t0 + 12 * min, RunState.IDLE),
                RunSegment(t0 + 12 * min, t0 + 21 * min, RunState.HEATING),
                RunSegment(t0 + 21 * min, t0 + 24 * min, RunState.IDLE)
            ),
            segments
        )
    }

    @Test fun longGapBecomesUnknownAfterOnePollInterval() {
        // HEATING at :00, then nothing until :30 - only :00-:03 counts as heating.
        val samples = listOf(sample(0, NestHvacStatus.HEATING), sample(30, NestHvacStatus.OFF))
        val segments = timeline.segments(samples, nowMillis = t0 + 33 * min)
        assertEquals(RunSegment(t0, t0 + 3 * min, RunState.HEATING), segments[0])
        assertEquals(RunSegment(t0 + 3 * min, t0 + 30 * min, RunState.UNKNOWN), segments[1])
        assertEquals(RunState.IDLE, segments[2].state)
    }

    @Test fun offlineSampleIsUnknownNotIdle() {
        val samples = listOf(sample(0, NestHvacStatus.OFF, online = false), sample(3, NestHvacStatus.OFF))
        assertEquals(RunState.UNKNOWN, timeline.segments(samples, t0 + 6 * min).first().state)
    }

    @Test fun runAcrossHourBoundaryIsSplitBetweenHours() {
        // Heating 07:52 - 08:07 (15 min): 8 min in the 7:00 hour, 7 min in the 8:00 hour.
        val samples = polls(40, 4, NestHvacStatus.OFF) + polls(52, 5, NestHvacStatus.HEATING) + polls(67, 4, NestHvacStatus.OFF)
        val hours = timeline.hourly(samples, nowMillis = t0 + 79 * min)
        val eight = hours[0]
        val seven = hours[1]
        assertEquals(t0 + 60 * min, eight.hourStartMillis)
        assertEquals(8 * min, seven.heatingMillis)
        assertEquals(7 * min, eight.heatingMillis)
        // 7:00 hour bar: unknown before the first sample at :40, idle :40-:52, heating :52-:60.
        assertEquals(RunState.UNKNOWN, seven.slices.first().state)
        val heatSlice = seven.slices.last()
        assertEquals(RunState.HEATING, heatSlice.state)
        assertEquals(52f / 60f, heatSlice.startFraction, 1e-4f)
        assertEquals(1f, heatSlice.endFraction, 1e-4f)
    }

    @Test fun barSlicesCoverTheHourWithoutOverlap() {
        val samples = polls(0, 5, NestHvacStatus.OFF) + polls(15, 4, NestHvacStatus.HEATING) + polls(27, 11, NestHvacStatus.OFF)
        val hour = timeline.hourly(samples, nowMillis = t0 + 61 * min).last()
        var expectedStart = 0f
        hour.slices.forEach {
            assertEquals(expectedStart, it.startFraction, 1e-4f)
            assertTrue(it.endFraction > it.startFraction)
            expectedStart = it.endFraction
        }
        assertEquals(1f, expectedStart, 1e-4f)
        assertEquals(12 * min, hour.heatingMillis)
    }

    @Test fun currentHourIsFilledOnlyUpToNow() {
        val samples = polls(0, 7, NestHvacStatus.HEATING)
        val hour = timeline.hourly(samples, nowMillis = t0 + 20 * min).single()
        assertEquals(20f / 60f, hour.elapsedFraction, 1e-4f)
        assertEquals(20f / 60f, hour.slices.last().endFraction, 1e-4f)
        assertEquals(20 * min, hour.heatingMillis)
    }

    @Test fun lastSampleStaleBeyondGapIsUnknownUntilNow() {
        val samples = listOf(sample(0, NestHvacStatus.HEATING))
        val segments = timeline.segments(samples, nowMillis = t0 + 30 * min)
        assertEquals(3 * min, segments.first().durationMillis)
        assertEquals(RunSegment(t0 + 3 * min, t0 + 30 * min, RunState.UNKNOWN), segments.last())
    }

    @Test fun hourSummaryAveragesTempAndKeepsLastSetpoint() {
        val samples = listOf(
            sample(0, NestHvacStatus.OFF, temp = 68.0, heat = 68.0),
            sample(3, NestHvacStatus.OFF, temp = 70.0, heat = 72.0)
        )
        val hour = timeline.hourly(samples, nowMillis = t0 + 6 * min).single()
        assertEquals(69.0, hour.avgTemperatureF!!, 1e-9)
        assertEquals(72.0, hour.heatSetpointF!!, 1e-9)
    }

    @Test fun hourSummaryAveragesOutsideFeelsLikeIgnoringMissing() {
        val samples = listOf(
            sample(0, NestHvacStatus.OFF).copy(outdoorFeelsF = 20.0),
            sample(3, NestHvacStatus.OFF).copy(outdoorFeelsF = null),
            sample(6, NestHvacStatus.OFF).copy(outdoorFeelsF = 24.0)
        )
        val hour = timeline.hourly(samples, nowMillis = t0 + 9 * min).single()
        assertEquals(22.0, hour.avgOutdoorFeelsF!!, 1e-9)
    }

    @Test fun dailyTotalsSumHeating() {
        val samples = polls(0, 4, NestHvacStatus.HEATING) + polls(12, 2, NestHvacStatus.OFF)
        val day = timeline.daily(samples, nowMillis = t0 + 18 * min).single()
        assertEquals(12 * min, day.heatingMillis)
        assertEquals(0L, day.coolingMillis)
    }

    @Test fun emptySamplesGiveNoRows() {
        assertTrue(timeline.hourly(emptyList(), t0).isEmpty())
        assertNull(timeline.daily(emptyList(), t0).firstOrNull())
    }
}
