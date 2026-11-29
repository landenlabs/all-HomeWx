// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class NestHourlyCsvTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val timeline = NestRunTimeline(timeZone = utc)
    private val min = 60_000L
    /** 2026-11-27 07:00:00 UTC. */
    private val t0 = 1_795_762_800_000L

    private fun sample(minute: Int, hvac: NestHvacStatus, outdoorTemp: Double? = 40.0, wind: Double? = 10.0) =
        NestSample(
            t0 + minute * min, true, 68.0, 69.0, null, NestThermostatMode.HEAT, hvac, ecoActive = false,
            outdoorFeelsF = 35.0, outdoorTempF = outdoorTemp, windSpeedMph = wind
        )

    private fun rows(csv: String): List<Map<String, String>> {
        val lines = Csv.parse(csv)
        return lines.drop(1).map { lines.first().zip(it).toMap() }
    }

    @Test
    fun runMinutesAndAveragesPerHour() {
        // 07:00-07:30 heating, 07:30-08:00 idle; outside temp 40 for the first half, 44 after.
        val samples = (0 until 10).map { sample(it * 3, NestHvacStatus.HEATING, 40.0, 10.0) } +
            (10 until 20).map { sample(it * 3, NestHvacStatus.OFF, 44.0, 12.0) }
        val (count, csv) = NestHourlyCsv.build(
            mapOf("dev" to samples), t0, t0 + 60 * min, nowMillis = t0 + 120 * min, timeline = timeline, timeZone = utc
        )
        assertEquals(1, count)
        val row = rows(csv).single()
        assertEquals("2026-11-27 07:00", row["hour_local"])
        assertEquals("30", row["run_minutes"])
        assertEquals("30.0", row["heat_minutes"])
        assertEquals("0.0", row["cool_minutes"])
        assertEquals("60.0", row["known_minutes"])
        assertEquals("20", row["samples"])
        assertEquals("42.00", row["avg_outdoor_temp_f"])
        assertEquals("11.00", row["avg_wind_mph"])
        assertEquals("35.00", row["avg_outdoor_feels_f"])
        assertEquals("HEAT", row["mode"])
    }

    @Test
    fun runMinutesMatchTheTimelineTable() {
        val samples = (0 until 40).map { sample(it * 3, if (it % 3 == 0) NestHvacStatus.HEATING else NestHvacStatus.OFF) }
        val now = t0 + 120 * min
        val (_, csv) = NestHourlyCsv.build(mapOf("dev" to samples), null, null, now, timeline, utc)
        // The table also lists the hour starting exactly at "now" (shown as a dash); the CSV
        // leaves out hours that haven't started.
        val expected = timeline.hourly(samples, now).asReversed()
            .filter { it.hourStartMillis < now }
            .map { Math.round((it.heatingMillis + it.coolingMillis) / 60_000.0).toString() }
        assertEquals(expected, rows(csv).map { it["run_minutes"] })
    }

    @Test
    fun hourWithNoDataHasBlankRunColumns() {
        // Samples 07:00-07:57, then nothing until 09:00: 08:00-09:00 is unknown, not "off".
        val samples = (0 until 20).map { sample(it * 3, NestHvacStatus.OFF) } + sample(120, NestHvacStatus.HEATING)
        val (_, csv) = NestHourlyCsv.build(mapOf("dev" to samples), t0, t0 + 180 * min, t0 + 180 * min, timeline, utc)
        val byHour = rows(csv).associateBy { it["hour_local"] }
        val gap = byHour.getValue("2026-11-27 08:00")
        assertEquals("", gap["run_minutes"])
        assertEquals("0.0", gap["known_minutes"])
        assertEquals("0", gap["samples"])
        assertEquals("0", byHour.getValue("2026-11-27 07:00")["run_minutes"])
    }

    @Test
    fun sampleBeforeRangeCarriesIntoFirstHour() {
        // Heating sample at 06:57 holds until the 07:03 sample: 3 heating minutes in the 07:00 hour.
        val samples = listOf(sample(-3, NestHvacStatus.HEATING)) + (1 until 20).map { sample(it * 3, NestHvacStatus.OFF) }
        val (count, csv) = NestHourlyCsv.build(mapOf("dev" to samples), t0, t0 + 60 * min, t0 + 60 * min, timeline, utc)
        assertEquals(1, count)
        assertEquals("3", rows(csv).single()["run_minutes"])
    }
}
