// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

class MoonAndDaylightTest {
    private lateinit var savedZone: TimeZone
    private val zone = "America/New_York"
    private val lat = 42.7883
    private val lon = -71.2003

    @Before fun setZone() {
        savedZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
    }
    @After fun restoreZone() { TimeZone.setDefault(savedZone) }

    private fun millis(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
            clear()
            set(year, month - 1, day, hour, minute)
        }.timeInMillis

    private fun minutesOff(expected: Long, actual: Long) = abs(actual - expected) / 60_000.0

    @Test fun nextFullMoonAfterDec1_2026() {
        // Published: full moon Dec 23 2026 at 8:28 PM EST (01:28 UTC Dec 24).
        val full = MoonCalculator.nextPhase(millis(2026, 12, 1), 0.5)
        assertTrue("off ${minutesOff(millis(2026, 12, 23, 20, 28), full)} min",
            minutesOff(millis(2026, 12, 23, 20, 28), full) <= 10)
    }

    @Test fun nextNewMoonAfterDec1_2026() {
        // Published: new moon Dec 8 2026 at 7:52 PM EST (00:52 UTC Dec 9).
        val new = MoonCalculator.nextPhase(millis(2026, 12, 1), 0.0)
        assertTrue("off ${minutesOff(millis(2026, 12, 8, 19, 52), new)} min",
            minutesOff(millis(2026, 12, 8, 19, 52), new) <= 10)
    }

    @Test fun illuminationNearFullIsMostlyLit() {
        val illum = MoonCalculator.illumination(millis(2026, 12, 23, 20, 28))
        assertTrue(illum.fraction > 0.97)
        assertEquals("Full Moon", illum.phaseName)
    }

    @Test fun moonTimesStayOnTheirDay() {
        // Any 30 days: every rise/set reported falls on the day asked for, and most days have both.
        var both = 0
        for (i in 0 until 30) {
            val day = millis(2026, 12, 1) + i * 86_400_000L
            val t = MoonCalculator.moonTimes(lat, lon, day)
            t.riseMillis?.let { assertTrue(isSameDay(it, day)) }
            t.setMillis?.let { assertTrue(isSameDay(it, day)) }
            if (t.riseMillis != null && t.setMillis != null) both++
        }
        assertTrue("only $both days with both", both >= 25)
    }

    @Test fun shortestAndLongestDayAtSolstices() {
        val year = DaylightYear.scan(lat, lon, millis(2026, 12, 9))
        val cal = Calendar.getInstance()
        cal.timeInMillis = year.shortest.dayMillis
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH))
        assertTrue(cal.get(Calendar.DAY_OF_MONTH) in 20..22)
        cal.timeInMillis = year.longest.dayMillis
        assertEquals(Calendar.JUNE, cal.get(Calendar.MONTH))
        assertTrue(cal.get(Calendar.DAY_OF_MONTH) in 19..22)
        // Earliest sunset comes before the solstice; latest sunrise after (mid-latitude quirk).
        assertNotNull(year.earliestSunset)
        assertTrue(year.earliestSunset!!.dayMillis < year.shortest.dayMillis)
    }

    @Test fun decemberSolstice2026() {
        // Published: Dec 21 2026 20:50 UTC = 3:50 PM EST.
        val at = SunCalculator.nextSeason(millis(2026, 12, 1), 270.0)
        assertTrue("off ${minutesOff(millis(2026, 12, 21, 15, 50), at)} min",
            minutesOff(millis(2026, 12, 21, 15, 50), at) <= 15)
    }

    @Test fun solarDayOrdering() {
        val s = SunCalculator.solarDay(lat, lon, millis(2026, 12, 9))
        assertTrue(s.astronomical.sunriseMillis!! < s.nautical.sunriseMillis!!)
        assertTrue(s.nautical.sunriseMillis!! < s.civil.sunriseMillis!!)
        assertTrue(s.civil.sunriseMillis!! < s.sun.sunriseMillis!!)
        assertTrue(s.sun.sunriseMillis!! < s.solarNoonMillis)
        assertTrue(s.solarNoonMillis < s.sun.sunsetMillis!!)
        assertTrue(s.noonAltitudeDeg in 23.0..25.0)  // ~90 - 42.8 - 22.9
    }

    @Test fun sunPositionAtNoonIsSouth() {
        val s = SunCalculator.solarDay(lat, lon, millis(2026, 12, 9))
        val pos = SunCalculator.sunPosition(lat, lon, s.solarNoonMillis)
        assertTrue("az ${pos.azimuthDeg}", abs(pos.azimuthDeg - 180) < 2)
        assertTrue(abs(pos.altitudeDeg - s.noonAltitudeDeg) < 1)
    }
}
