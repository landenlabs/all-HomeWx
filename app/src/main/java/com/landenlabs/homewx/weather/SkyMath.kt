// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Where a body is in the sky: degrees above the horizon and compass bearing (0 = N, 90 = E). */
data class SkyPosition(val altitudeDeg: Double, val azimuthDeg: Double)

/** Altitude/azimuth of a body at right ascension [ra] / declination [dec] (radians), [d] days
 *  after J2000 - the SunCalc formulas shared by [SunCalculator] and [MoonCalculator]. */
internal fun skyPosition(latitude: Double, longitude: Double, d: Double, ra: Double, dec: Double): SkyPosition {
    val rad = PI / 180.0
    val lw = rad * -longitude
    val phi = rad * latitude
    val h = rad * (280.16 + 360.9856235 * d) - lw - ra
    val altitude = asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h))
    // SunCalc's azimuth is measured from south; shift to the usual from-north compass bearing.
    val azimuthFromSouth = atan2(sin(h), cos(h) * sin(phi) - tan(dec) * cos(phi))
    val azimuth = (azimuthFromSouth / rad + 180.0).mod(360.0)
    return SkyPosition(altitude / rad, azimuth)
}

/** Sun's apparent ecliptic longitude in radians, referred to the equinox *of date* (Meeus ch. 25),
 *  [d] days after J2000. Used for moon phases and the solstice/equinox instants; SunCalc's
 *  J2000-fixed longitude drifts ~0.37° by 2026 from precession (~45 min of moon motion). */
internal fun sunLongitudeOfDate(d: Double): Double {
    val rad = PI / 180.0
    val l0 = 280.46646 + 0.98564736 * d
    val m = rad * (357.52911 + 0.98560028 * d)
    val c = 1.9146 * sin(m) + 0.019993 * sin(2 * m) + 0.00029 * sin(3 * m)
    return rad * (l0 + c - 0.00569)
}

/** Julian days after J2000 for epoch [millis]. */
internal fun daysSinceJ2000(millis: Long): Double = millis / 86_400_000.0 - 0.5 + 2440588.0 - 2451545.0
