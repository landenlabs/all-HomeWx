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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Moonrise/moonset for one local calendar day. Either can be null - the moon rises ~50 minutes
 *  later each day, so roughly once a month a day has no rise (or no set). When both are null
 *  the moon stayed up ([alwaysUp]) or down the whole day. */
data class MoonTimes(val riseMillis: Long?, val setMillis: Long?, val alwaysUp: Boolean = false)

/** The eight named phases; [label] is the display name. */
enum class MoonPhase(val label: String) {
    NEW("New Moon"),
    WAXING_CRESCENT("Waxing Crescent"),
    FIRST_QUARTER("First Quarter"),
    WAXING_GIBBOUS("Waxing Gibbous"),
    FULL("Full Moon"),
    WANING_GIBBOUS("Waning Gibbous"),
    LAST_QUARTER("Last Quarter"),
    WANING_CRESCENT("Waning Crescent")
}

/** [fraction] lit, 0..1. [phase]: 0 = new, 0.25 = first quarter, 0.5 = full, 0.75 = last quarter. */
data class MoonIllumination(val fraction: Double, val phase: Double) {
    val ageDays: Double get() = phase * SYNODIC_MONTH_DAYS
    val moonPhase: MoonPhase get() = when {
        phase < 0.02 || phase >= 0.98 -> MoonPhase.NEW
        phase < 0.23 -> MoonPhase.WAXING_CRESCENT
        phase < 0.27 -> MoonPhase.FIRST_QUARTER
        phase < 0.48 -> MoonPhase.WAXING_GIBBOUS
        phase < 0.52 -> MoonPhase.FULL
        phase < 0.73 -> MoonPhase.WANING_GIBBOUS
        phase < 0.77 -> MoonPhase.LAST_QUARTER
        else -> MoonPhase.WANING_CRESCENT
    }
    val phaseName: String get() = moonPhase.label

    companion object {
        const val SYNODIC_MONTH_DAYS = 29.530588853
    }
}

/**
 * Moon rise/set, phase and position computed on the device - the low-precision SunCalc moon
 * formulas (after Astronomy Answers) with Meeus's main lunar terms added - a few minutes' accuracy.
 */
object MoonCalculator {
    private const val RAD = PI / 180.0
    private const val DAY_MS = 86_400_000.0
    private const val HOUR_MS = 3_600_000L
    private const val J1970 = 2440588.0
    private const val J2000 = 2451545.0
    private const val OBLIQUITY = RAD * 23.4397
    private const val SUN_DISTANCE_KM = 149_598_000.0
    /** Moon's upper edge on the horizon, allowing for refraction and parallax. */
    private const val HORIZON = 0.133 * RAD

    private class Coords(val ra: Double, val dec: Double, val distKm: Double)

    private fun toDays(millis: Long): Double = millis / DAY_MS - 0.5 + J1970 - J2000

    private fun rightAscension(l: Double, b: Double) = atan2(sin(l) * cos(OBLIQUITY) - tan(b) * sin(OBLIQUITY), cos(l))
    private fun declination(l: Double, b: Double) = asin(sin(b) * cos(OBLIQUITY) + cos(b) * sin(OBLIQUITY) * sin(l))

    /** Moon's place: SunCalc's mean elements plus the largest periodic terms from Meeus
     *  (Astronomical Algorithms ch. 47 - evection, variation, annual equation...), which cut phase
     *  and rise/set error from a couple of hours/minutes to a few minutes. */
    private fun moonCoords(d: Double): Coords {
        val m = RAD * (134.963 + 13.064993 * d)             // mean anomaly
        val f = RAD * (93.272 + 13.229350 * d)              // mean distance from ascending node
        val e = RAD * (297.8502 + 12.190749 * d)            // mean elongation from the sun
        val l = moonLongitude(d)
        val b = RAD * (5.128 * sin(f) + 0.2806 * sin(m + f) + 0.2777 * sin(m - f) + 0.1732 * sin(2 * e - f))
        val dist = 385_001.0 - 20_905.0 * cos(m) - 3_699.0 * cos(2 * e - m) - 2_956.0 * cos(2 * e) - 570.0 * cos(2 * m)
        return Coords(rightAscension(l, b), declination(l, b), dist)
    }

    /** Moon's ecliptic longitude, radians. */
    private fun moonLongitude(d: Double): Double {
        val l0 = RAD * (218.316 + 13.176396 * d)            // mean longitude
        val m = RAD * (134.963 + 13.064993 * d)             // mean anomaly
        val f = RAD * (93.272 + 13.229350 * d)              // mean distance from ascending node
        val e = RAD * (297.8502 + 12.190749 * d)            // mean elongation from the sun
        val ms = RAD * (357.5291 + 0.98560028 * d)          // sun's mean anomaly
        return l0 + RAD * (6.289 * sin(m) + 1.274 * sin(2 * e - m) + 0.658 * sin(2 * e) +
            0.214 * sin(2 * m) - 0.186 * sin(ms) - 0.114 * sin(2 * f) + 0.0588 * sin(2 * e - 2 * m) +
            0.0571 * sin(2 * e - ms - m) + 0.0533 * sin(2 * e + m) + 0.0458 * sin(2 * e - ms) -
            0.0409 * sin(ms - m) - 0.0347 * sin(e) - 0.0304 * sin(ms + m))
    }

    /** Moon-minus-sun ecliptic longitude as a 0..1 fraction of the cycle - the definition the
     *  published phase times use (new = 0, first quarter = 0.25, full = 0.5, last = 0.75). The
     *  illumination-based [MoonIllumination.phase] peaks up to an hour away from it. */
    private fun elongationPhase(millis: Long): Double =
        ((moonLongitude(toDays(millis)) - sunLongitudeOfDate(toDays(millis))) / (2 * PI)).mod(1.0)

    private fun sunCoords(d: Double): Coords {
        val m = RAD * (357.5291 + 0.98560028 * d)
        val c = RAD * (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m))
        val l = m + c + RAD * 102.9372 + PI
        return Coords(rightAscension(l, 0.0), declination(l, 0.0), SUN_DISTANCE_KM)
    }

    /** Moon's apparent position (with refraction) at [atMillis], plus its distance in km. */
    fun position(latitude: Double, longitude: Double, atMillis: Long): Pair<SkyPosition, Double> {
        val d = toDays(atMillis)
        val c = moonCoords(d)
        val raw = skyPosition(latitude, longitude, d, c.ra, c.dec)
        val h = maxOf(raw.altitudeDeg * RAD, 0.0)
        val refraction = 0.0002967 / tan(h + 0.00312536 / (h + 0.08901179))
        return raw.copy(altitudeDeg = raw.altitudeDeg + refraction / RAD) to c.distKm
    }

    private fun altitudeRad(latitude: Double, longitude: Double, atMillis: Long): Double =
        position(latitude, longitude, atMillis).first.altitudeDeg * RAD

    fun illumination(atMillis: Long): MoonIllumination {
        val d = toDays(atMillis)
        val s = sunCoords(d)
        val m = moonCoords(d)
        val phi = acos(sin(s.dec) * sin(m.dec) + cos(s.dec) * cos(m.dec) * cos(s.ra - m.ra))
        val inc = atan2(SUN_DISTANCE_KM * sin(phi), m.distKm - SUN_DISTANCE_KM * cos(phi))
        val angle = atan2(
            cos(s.dec) * sin(s.ra - m.ra),
            sin(s.dec) * cos(m.dec) - cos(s.dec) * sin(m.dec) * cos(s.ra - m.ra)
        )
        val fraction = (1 + cos(inc)) / 2
        val phase = 0.5 + 0.5 * inc * (if (angle < 0) -1 else 1) / PI
        return MoonIllumination(fraction, phase)
    }

    /** Moon rise/set within the local calendar day containing [dayMillis]: scans the day in
     *  2-hour windows, fitting a parabola to the altitude to find horizon crossings. */
    fun moonTimes(latitude: Double, longitude: Double, dayMillis: Long): MoonTimes {
        val t = startOfDay(dayMillis)
        // Hours measured on the wall clock via real elapsed time from local midnight; on a DST
        // day the scan covers 23/25 h, which is fine - crossings past the day's end are dropped.
        val dayEnd = startOfDay(t + 36 * HOUR_MS)
        var h0 = altitudeRad(latitude, longitude, t) - HORIZON
        var rise: Double? = null
        var set: Double? = null
        var ye = 0.0
        var i = 1
        while (i <= 25) {
            val h1 = altitudeRad(latitude, longitude, t + i * HOUR_MS) - HORIZON
            val h2 = altitudeRad(latitude, longitude, t + (i + 1) * HOUR_MS) - HORIZON
            val a = (h0 + h2) / 2 - h1
            val b = (h2 - h0) / 2
            val xe = -b / (2 * a)
            ye = (a * xe + b) * xe + h1
            val disc = b * b - 4 * a * h1
            var roots = 0
            var x1 = 0.0
            var x2 = 0.0
            if (disc >= 0) {
                val dx = sqrt(disc) / (abs(a) * 2)
                x1 = xe - dx
                x2 = xe + dx
                if (abs(x1) <= 1) roots++
                if (abs(x2) <= 1) roots++
                if (x1 < -1) x1 = x2
            }
            if (roots == 1) {
                if (h0 < 0) { if (rise == null) rise = i + x1 } else { if (set == null) set = i + x1 }
            } else if (roots == 2) {
                if (rise == null) rise = i + if (ye < 0) x2 else x1
                if (set == null) set = i + if (ye < 0) x1 else x2
            }
            if (rise != null && set != null) break
            h0 = h2
            i += 2
        }
        val riseMillis = rise?.let { t + (it * HOUR_MS).toLong() }?.takeIf { it < dayEnd }
        val setMillis = set?.let { t + (it * HOUR_MS).toLong() }?.takeIf { it < dayEnd }
        val alwaysUp = riseMillis == null && setMillis == null && altitudeRad(latitude, longitude, t + 12 * HOUR_MS) > HORIZON
        return MoonTimes(riseMillis, setMillis, alwaysUp)
    }

    /** Next time after [fromMillis] the moon reaches [targetPhase] (0 = new, 0.5 = full).
     *  Steps forward 6 hours, then bisects the crossing down to about a minute. */
    fun nextPhase(fromMillis: Long, targetPhase: Double): Long {
        fun offset(millis: Long): Double = (elongationPhase(millis) - targetPhase).mod(1.0)
        val step = 6 * HOUR_MS
        var lo = fromMillis
        var prev = offset(lo)
        while (true) {
            val hi = lo + step
            val cur = offset(hi)
            // Offset climbs 0 -> 1 through the month and wraps back to ~0 at the target.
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
}
