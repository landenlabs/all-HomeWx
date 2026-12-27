// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import com.landenlabs.homewx.R
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class WeatherIconLayersTest {
    // Published: new moon 2026-12-09 00:52 UTC, full moon 2026-12-24 01:28 UTC.
    private val full = Instant.parse("2026-12-24T01:28:00Z").toEpochMilli()
    private val new = Instant.parse("2026-12-09T00:52:00Z").toEpochMilli()
    private val day = 86_400_000L

    private fun check(key: String?, atMillis: Long, weather: Int?, moon: Int?, phases: Boolean = true) =
        assertEquals("$key", WeatherIconLayers(weather, moon), weatherIconLayers(key, atMillis, phases))

    @Test fun dayHasNoMoon() {
        check("wx_icon_32d", full, R.drawable.wxa_sunny, null)
        check("wx_icon_12d", full, R.drawable.wxa_rain3, null)
    }

    @Test fun nightWeatherGoesOverMoon() {
        check("wx_icon_12n", full, R.drawable.wxa_rain3, R.drawable.wx_moon_full)
        check("wx_icon_29n", full, R.drawable.wxa_cloudy, R.drawable.wx_moon_full)
        check("wx_icon_20n", full, R.drawable.wx_icon_20d, R.drawable.wx_moon_full)
        check("wx_sun_12n", full, R.drawable.wxa_rain3, R.drawable.wx_moon_full)
    }

    @Test fun clearNightIsMoonOnly() {
        for (code in listOf(31, 32, 33, 34, 36)) check("wx_icon_${code}n", full, null, R.drawable.wx_moon_full)
    }

    @Test fun unknownConditionHasNoMoon() {
        for (key in listOf(null, "", "junk", "wx_icon_44n", "wx_icon_99n")) check(key, full, R.drawable.wx_icon_44d, null)
    }

    @Test fun phasesOffUsesSameCrescentEveryNight() {
        for (at in listOf(new, full)) {
            check("wx_icon_31n", at, null, R.drawable.wx_icon_31n, phases = false)
            check("wx_icon_12n", at, R.drawable.wxa_rain3, R.drawable.wx_icon_31n, phases = false)
            check("wx_icon_12d", at, R.drawable.wxa_rain3, null, phases = false)
        }
    }

    @Test fun moonFollowsPhase() {
        check("wx_icon_31n", new, null, R.drawable.wx_moon_new)
        check("wx_icon_31n", new + 4 * day, null, R.drawable.wx_moon_waxing_crescent)
        check("wx_icon_31n", full - 3 * day, null, R.drawable.wx_moon_waxing_gibbous)
        check("wx_icon_31n", full + 3 * day, null, R.drawable.wx_moon_waning_gibbous)
        check("wx_icon_31n", new - 4 * day, null, R.drawable.wx_moon_waning_crescent)
    }
}
