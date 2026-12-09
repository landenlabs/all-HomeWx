// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/** Sunrise/sunset for one local calendar day. Both are null in polar day/night, when
 *  [alwaysDay] says which one it is. */
data class SunTimes(
    val sunriseMillis: Long?,
    val sunsetMillis: Long?,
    val alwaysDay: Boolean = false
)

/**
 * Sunrise and sunset worked out on the device from latitude/longitude - no network, so it works
 * with every weather source and offline. Uses the standard low-precision solar position formulas
 * (the ones in the SunCalc library, after NOAA / Astronomy Answers), good to about a minute.
 * That's far finer than a 24-hour bar a few hundred pixels wide can show.
 */
object SunCalculator {
    private const val RAD = PI / 180.0
    private const val DAY_MS = 86_400_000.0
    private const val J1970 = 2440588.0
    private const val J2000 = 2451545.0
    private const val J0 = 0.0009
    private const val OBLIQUITY = RAD * 23.4397
    /** Sun's upper edge on the horizon, allowing for atmospheric refraction. */
    private const val SUNRISE_ALTITUDE = -0.833 * RAD

    /** Sun times for the local calendar day containing [dayMillis]. */
    fun sunTimes(latitude: Double, longitude: Double, dayMillis: Long): SunTimes {
        // Local noon keeps the solar-day cycle on the right calendar day in every timezone.
        val noon = startOfDay(dayMillis) + 12 * 60 * 60 * 1000L
        val lw = RAD * -longitude
        val phi = RAD * latitude
        val d = noon / DAY_MS - 0.5 + J1970 - J2000

        val n = Math.round(d - J0 - lw / (2 * PI)).toDouble()
        val ds = J0 + lw / (2 * PI) + n
        val m = RAD * (357.5291 + 0.98560028 * ds)
        val c = RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m))
        val l = m + c + RAD * 102.9372 + PI
        val dec = asin(sin(OBLIQUITY) * sin(l))
        val jNoon = J2000 + ds + 0.0053 * sin(m) - 0.0069 * sin(2 * l)

        val cosH = (sin(SUNRISE_ALTITUDE) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec))
        if (cosH > 1) return SunTimes(null, null, alwaysDay = false)  // sun never rises
        if (cosH < -1) return SunTimes(null, null, alwaysDay = true)  // sun never sets
        val w = acos(cosH)
        val jSet = J2000 + (J0 + (w + lw) / (2 * PI) + n) + 0.0053 * sin(m) - 0.0069 * sin(2 * l)
        val jRise = jNoon - (jSet - jNoon)
        return SunTimes(sunriseMillis = fromJulian(jRise), sunsetMillis = fromJulian(jSet))
    }

    private fun fromJulian(j: Double): Long = ((j + 0.5 - J1970) * DAY_MS).roundToLong()
}
