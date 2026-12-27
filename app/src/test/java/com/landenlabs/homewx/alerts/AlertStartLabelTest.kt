// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class AlertStartLabelTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = at("2026-11-16T15:00") // a Monday

    private fun at(local: String): Long = LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    private fun label(effective: String?, onset: String?): String? = WeatherAlert(
        id = "a", event = "Winter Storm Watch", headline = null, severity = AlertSeverity.SEVERE,
        urgency = null, certainty = null, description = null, instruction = null, areaDesc = null,
        senderName = null, issuedMillis = null, effectiveMillis = effective?.let(::at),
        onsetMillis = onset?.let(::at), expiresMillis = null, endsMillis = null, source = "NWS"
    ).upcomingStartLabel(now, zone, Locale.US)

    @Test
    fun laterTodayShowsTime() = assertEquals("7:00 PM", label("2026-11-16T14:00", "2026-11-16T19:00"))

    @Test
    fun anotherDayShowsWeekday() {
        assertEquals("Wed", label("2026-11-16T14:00", "2026-11-18T07:00"))
        // Past midnight is tomorrow even though it is only hours away.
        assertEquals("Tue", label("2026-11-16T14:00", "2026-11-17T00:00"))
    }

    @Test
    fun effectiveIsUsedWithoutOnset() = assertEquals("Tue", label("2026-11-17T06:00", null))

    @Test
    fun alreadyBegunOrUnknownShowsNothing() {
        assertNull(label("2026-11-16T14:00", "2026-11-16T14:30"))
        assertNull(label("2026-11-15T14:00", "2026-11-15T20:00"))
        assertNull(label(null, null))
    }
}
