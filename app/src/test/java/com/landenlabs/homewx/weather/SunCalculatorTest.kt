// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

class SunCalculatorTest {
    private lateinit var savedZone: TimeZone

    @Before fun saveZone() { savedZone = TimeZone.getDefault() }
    @After fun restoreZone() { TimeZone.setDefault(savedZone) }

    private fun millis(zone: String, year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
            clear()
            set(year, month - 1, day, hour, minute)
        }.timeInMillis

    private fun assertNear(expected: Long, actual: Long?, label: String) {
        assertNotNull(label, actual)
        val minutesOff = abs(actual!! - expected) / 60_000.0
        assertTrue("$label off by $minutesOff min", minutesOff <= 3.0)
    }

    @Test fun salemWinter() {
        val zone = "America/New_York"
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val sun = SunCalculator.sunTimes(42.7883, -71.2003, millis(zone, 2026, 12, 8))
        // NOAA solar calculator: 7:03 AM / 4:11 PM EST
        assertNear(millis(zone, 2026, 12, 8, 7, 3), sun.sunriseMillis, "sunrise")
        assertNear(millis(zone, 2026, 12, 8, 16, 11), sun.sunsetMillis, "sunset")
    }

    @Test fun salemSummer() {
        val zone = "America/New_York"
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val sun = SunCalculator.sunTimes(42.7883, -71.2003, millis(zone, 2026, 6, 21))
        // NOAA solar calculator: 5:07 AM / 8:27 PM EDT
        assertNear(millis(zone, 2026, 6, 21, 5, 7), sun.sunriseMillis, "sunrise")
        assertNear(millis(zone, 2026, 6, 21, 20, 27), sun.sunsetMillis, "sunset")
    }

    @Test fun dayMillisLateInTheDayStillGivesThatDay() {
        val zone = "America/New_York"
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val sun = SunCalculator.sunTimes(42.7883, -71.2003, millis(zone, 2026, 12, 8, 23, 59))
        assertTrue(isSameDay(sun.sunriseMillis!!, millis(zone, 2026, 12, 8)))
        assertTrue(isSameDay(sun.sunsetMillis!!, millis(zone, 2026, 12, 8)))
    }

    @Test fun polarNightAndMidnightSun() {
        val zone = "Europe/Oslo"
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        val winter = SunCalculator.sunTimes(69.65, 18.96, millis(zone, 2026, 12, 21))
        assertNull(winter.sunriseMillis)
        assertEquals(false, winter.alwaysDay)
        val summer = SunCalculator.sunTimes(69.65, 18.96, millis(zone, 2026, 6, 21))
        assertNull(summer.sunsetMillis)
        assertEquals(true, summer.alwaysDay)
    }
}
