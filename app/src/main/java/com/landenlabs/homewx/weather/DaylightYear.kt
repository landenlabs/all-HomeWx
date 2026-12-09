// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import java.util.Calendar

/** One day's sun summary used by [DaylightYear]. */
data class DaylightDay(val dayMillis: Long, val sun: SunTimes, val daylightMillis: Long)

/** Year-round extremes for a location, from scanning the next 366 days starting at the viewed
 *  day, so each is the *upcoming* occurrence (today counts). Earliest/latest rise and set compare
 *  the wall-clock time shown, DST included, since that's what people notice. */
data class DaylightYear(
    val shortest: DaylightDay,
    val longest: DaylightDay,
    val earliestSunrise: DaylightDay?,
    val latestSunrise: DaylightDay?,
    val earliestSunset: DaylightDay?,
    val latestSunset: DaylightDay?
) {
    companion object {
        fun scan(latitude: Double, longitude: Double, fromDayMillis: Long): DaylightYear {
            val cal = Calendar.getInstance().apply {
                timeInMillis = startOfDay(fromDayMillis)
                set(Calendar.HOUR_OF_DAY, 12)
            }
            val days = (0 until 366).map {
                val noon = cal.timeInMillis
                val sun = SunCalculator.sunTimes(latitude, longitude, noon)
                cal.add(Calendar.DAY_OF_YEAR, 1)
                DaylightDay(noon, sun, sun.daylightMillis ?: 0L)
            }
            val withRise = days.filter { it.sun.sunriseMillis != null }
            val withSet = days.filter { it.sun.sunsetMillis != null }
            return DaylightYear(
                shortest = days.minBy { it.daylightMillis },
                longest = days.maxBy { it.daylightMillis },
                earliestSunrise = withRise.minByOrNull { wallSeconds(it.sun.sunriseMillis!!) },
                latestSunrise = withRise.maxByOrNull { wallSeconds(it.sun.sunriseMillis!!) },
                earliestSunset = withSet.minByOrNull { wallSeconds(it.sun.sunsetMillis!!) },
                latestSunset = withSet.maxByOrNull { wallSeconds(it.sun.sunsetMillis!!) }
            )
        }

        /** Wall-clock seconds since local midnight. */
        private fun wallSeconds(millis: Long): Int {
            val c = Calendar.getInstance().apply { timeInMillis = millis }
            return c.get(Calendar.HOUR_OF_DAY) * 3600 + c.get(Calendar.MINUTE) * 60 + c.get(Calendar.SECOND)
        }
    }
}
