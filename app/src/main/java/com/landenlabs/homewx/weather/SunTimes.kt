// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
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

/** Daylight span of a [SunTimes]: 24 h in polar day, 0 in polar night, null if only one
 *  edge exists (can't happen for the sun's own day, but keeps callers honest). */
val SunTimes.daylightMillis: Long?
    get() = when {
        sunriseMillis != null && sunsetMillis != null -> sunsetMillis - sunriseMillis
        sunriseMillis == null && sunsetMillis == null -> if (alwaysDay) 86_400_000L else 0L
        else -> null
    }

/** One local day of sun events - see [SunCalculator.solarDay]. */
data class SolarDay(
    val solarNoonMillis: Long,
    val sun: SunTimes,
    val goldenHour: SunTimes,
    val civil: SunTimes,
    val nautical: SunTimes,
    val astronomical: SunTimes,
    val noonAltitudeDeg: Double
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

    /** Sun's center 6 degrees up - the conventional golden-hour boundary. */
    private const val GOLDEN_HOUR_ALTITUDE = 6.0 * RAD
    private const val CIVIL_ALTITUDE = -6.0 * RAD
    private const val NAUTICAL_ALTITUDE = -12.0 * RAD
    private const val ASTRONOMICAL_ALTITUDE = -18.0 * RAD

    /** Sun times for the local calendar day containing [dayMillis]. */
    fun sunTimes(latitude: Double, longitude: Double, dayMillis: Long): SunTimes =
        cycle(latitude, longitude, dayMillis).timesAt(SUNRISE_ALTITUDE)

    /** Everything about the sun's day containing [dayMillis]: rise/set, solar noon, the three
     *  twilights and golden hour. Each [SunTimes] is the crossing of that altitude, so e.g.
     *  [SolarDay.civil] sunrise is civil dawn and sunset is civil dusk. */
    fun solarDay(latitude: Double, longitude: Double, dayMillis: Long): SolarDay {
        val c = cycle(latitude, longitude, dayMillis)
        return SolarDay(
            solarNoonMillis = fromJulian(c.jNoon),
            sun = c.timesAt(SUNRISE_ALTITUDE),
            goldenHour = c.timesAt(GOLDEN_HOUR_ALTITUDE),
            civil = c.timesAt(CIVIL_ALTITUDE),
            nautical = c.timesAt(NAUTICAL_ALTITUDE),
            astronomical = c.timesAt(ASTRONOMICAL_ALTITUDE),
            noonAltitudeDeg = 90.0 - abs(latitude - c.dec / RAD)
        )
    }

    /** Sun's apparent position at [atMillis]: altitude above the horizon and compass azimuth
     *  (0 = north, 90 = east), both in degrees. */
    fun sunPosition(latitude: Double, longitude: Double, atMillis: Long): SkyPosition {
        val d = atMillis / DAY_MS - 0.5 + J1970 - J2000
        val m = RAD * (357.5291 + 0.98560028 * d)
        val c = RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m))
        val l = m + c + RAD * 102.9372 + PI
        val dec = asin(sin(OBLIQUITY) * sin(l))
        val ra = atan2(sin(l) * cos(OBLIQUITY), cos(l))
        return skyPosition(latitude, longitude, d, ra, dec)
    }

    /** Next instant after [fromMillis] the sun reaches ecliptic longitude [targetDeg]:
     *  0 = March equinox, 90 = June solstice, 180 = September equinox, 270 = December solstice.
     *  Steps a day at a time, then bisects to about a minute. */
    fun nextSeason(fromMillis: Long, targetDeg: Double): Long {
        fun offset(millis: Long) = ((sunLongitudeOfDate(daysSinceJ2000(millis)) / RAD - targetDeg) / 360.0).mod(1.0)
        val step = DAY_MS.toLong()
        var lo = fromMillis
        var prev = offset(lo)
        while (true) {
            val hi = lo + step
            val cur = offset(hi)
            if (cur < prev) {
                var a = lo
                var b = hi
                while (b - a > 60_000L) {
                    val mid = (a + b) / 2
                    if (offset(mid) < offset(a)) b = mid else a = mid
                }
                return b
            }
            lo = hi
            prev = cur
        }
    }

    private class Cycle(val n: Double, val m: Double, val l: Double, val dec: Double, val jNoon: Double,
                        val lw: Double, val phi: Double)

    private fun cycle(latitude: Double, longitude: Double, dayMillis: Long): Cycle {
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
        return Cycle(n, m, l, dec, jNoon, lw, phi)
    }

    private fun Cycle.timesAt(altitude: Double): SunTimes {
        val cosH = (sin(altitude) - sin(phi) * sin(dec)) / (cos(phi) * cos(dec))
        if (cosH > 1) return SunTimes(null, null, alwaysDay = false)  // never gets this high
        if (cosH < -1) return SunTimes(null, null, alwaysDay = true)  // never gets this low
        val w = acos(cosH)
        val jSet = J2000 + (J0 + (w + lw) / (2 * PI) + n) + 0.0053 * sin(m) - 0.0069 * sin(2 * l)
        val jRise = jNoon - (jSet - jNoon)
        return SunTimes(sunriseMillis = fromJulian(jRise), sunsetMillis = fromJulian(jSet))
    }

    private fun fromJulian(j: Double): Long = ((j + 0.5 - J1970) * DAY_MS).roundToLong()
}
