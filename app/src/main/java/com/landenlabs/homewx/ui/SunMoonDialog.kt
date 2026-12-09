// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.landenlabs.homewx.R
import com.landenlabs.homewx.weather.DaylightDay
import com.landenlabs.homewx.weather.DaylightYear
import com.landenlabs.homewx.weather.GeoLocation
import com.landenlabs.homewx.weather.MoonCalculator
import com.landenlabs.homewx.weather.SkyPosition
import com.landenlabs.homewx.weather.SunCalculator
import com.landenlabs.homewx.weather.SunTimes
import com.landenlabs.homewx.weather.daylightMillis
import com.landenlabs.homewx.weather.isSameDay
import com.landenlabs.homewx.weather.startOfDay
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Tap the day/night timeline bar: sun, twilight, moon, time zone and year-round daylight
 * extremes for the home location on the day the weather panel is showing. Everything is
 * computed on the device ([SunCalculator], [MoonCalculator], [DaylightYear]), and all times are
 * in the device's time zone - the same clock the timeline bar draws against.
 */
object SunMoonDialog {
    private const val DAY_MS = 86_400_000L

    fun show(context: Context, location: GeoLocation, dayMillis: Long) {
        val now = System.currentTimeMillis()
        val isToday = isSameDay(dayMillis, now)
        val html = buildHtml(location, dayMillis, now, isToday)

        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val text = TextView(context).apply {
            text = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).trim()
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("Sun & Moon - ${SimpleDateFormat("EEE MMM d, yyyy", Locale.getDefault()).format(Date(dayMillis))}")
            .setView(ScrollView(context).apply { addView(text) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private val timeFmt get() = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dateFmt get() = SimpleDateFormat("EEE MMM d", Locale.getDefault())
    private val dateTimeFmt get() = SimpleDateFormat("EEE MMM d, h:mm a", Locale.getDefault())

    internal fun buildHtml(location: GeoLocation, dayMillis: Long, now: Long, isToday: Boolean): String {
        val lat = location.latitude
        val lon = location.longitude
        val solar = SunCalculator.solarDay(lat, lon, dayMillis)
        val sun = solar.sun
        val daylight = sun.daylightMillis
        val yesterday = SunCalculator.sunTimes(lat, lon, dayMillis - DAY_MS).daylightMillis
        val tomorrow = SunCalculator.sunTimes(lat, lon, dayMillis + DAY_MS).daylightMillis
        val year = DaylightYear.scan(lat, lon, dayMillis)
        val sb = StringBuilder()

        fun section(title: String) = sb.append("<p><b><font color=\"#8AB4F8\">$title</font></b><br/>")
        fun row(label: String, value: String) = sb.append("$label: <b>$value</b><br/>")
        fun end() = sb.append("</p>")

        // --- Location -----------------------------------------------------------------
        section("Location")
        row("Place", location.label)
        row("Coordinates", "%.4f°%s, %.4f°%s".format(
            abs(lat), if (lat >= 0) "N" else "S", abs(lon), if (lon >= 0) "E" else "W"))
        end()

        // --- Sun ----------------------------------------------------------------------
        section("Sun")
        when {
            sun.sunriseMillis == null && sun.alwaysDay -> row("Sunrise / sunset", "sun up all day (polar day)")
            sun.sunriseMillis == null -> row("Sunrise / sunset", "sun down all day (polar night)")
            else -> {
                row("Sunrise", time(sun.sunriseMillis) + bearing(lat, lon, sun.sunriseMillis))
                row("Sunset", time(sun.sunsetMillis) + bearing(lat, lon, sun.sunsetMillis))
            }
        }
        row("Solar noon", "${time(solar.solarNoonMillis)} (sun ${solar.noonAltitudeDeg.roundToInt()}° high)")
        daylight?.let { row("Daylight", duration(it)) }
        daylight?.let { d -> yesterday?.let { row("vs. yesterday", signedDuration(d - it)) } }
        daylight?.let { d -> tomorrow?.let { row("Tomorrow", signedDuration(it - d)) } }
        daylight?.let { row("Darkness", duration(DAY_MS - it)) }
        if (isToday) {
            val pos = SunCalculator.sunPosition(lat, lon, now)
            row("Sun now", position(pos))
            sun.sunsetMillis?.takeIf { it > now && (sun.sunriseMillis ?: 0) <= now }
                ?.let { row("Daylight left", duration(it - now)) }
        }
        end()

        // --- Twilight -----------------------------------------------------------------
        section("Twilight (morning / evening)")
        row("Golden hour", span(solar.goldenHour, morningEnds = true))
        row("Civil (sun 6° down)", span(solar.civil))
        row("Nautical (12° down)", span(solar.nautical))
        row("Astronomical (18° down)", span(solar.astronomical))
        end()

        // --- Moon ---------------------------------------------------------------------
        section("Moon")
        val moon = MoonCalculator.moonTimes(lat, lon, dayMillis)
        val moonEventsAt = if (isToday) now else startOfDay(dayMillis) + DAY_MS / 2
        row("Moonrise", moon.riseMillis?.let(::time) ?: if (moon.alwaysUp) "up all day" else "none this day")
        row("Moonset", moon.setMillis?.let(::time) ?: if (moon.alwaysUp) "up all day" else "none this day")
        val illum = MoonCalculator.illumination(moonEventsAt)
        val litPct = illum.fraction * 100
        row("Phase", "${illum.phaseName}, ${if (litPct < 10) "%.1f".format(litPct) else litPct.roundToInt().toString()}% lit")
        row("Age", "%.1f days".format(illum.ageDays))
        row("Next full moon", dateTime(MoonCalculator.nextPhase(moonEventsAt, 0.5)))
        row("Next new moon", dateTime(MoonCalculator.nextPhase(moonEventsAt, 0.0)))
        row("Next first quarter", dateTime(MoonCalculator.nextPhase(moonEventsAt, 0.25)))
        row("Next last quarter", dateTime(MoonCalculator.nextPhase(moonEventsAt, 0.75)))
        val (moonPos, distKm) = MoonCalculator.position(lat, lon, moonEventsAt)
        if (isToday) row("Moon now", position(moonPos))
        row("Distance", "%,d mi (%,d km)".format((distKm * 0.621371).roundToLong(), distKm.roundToLong()))
        end()

        // --- Year ---------------------------------------------------------------------
        section("Year ahead here")
        row("Shortest day", extreme(year.shortest, dayMillis))
        row("Longest day", extreme(year.longest, dayMillis))
        // Solstice/equinox instants: daylight barely changes for days around a solstice, so the
        // shortest/longest day above can land a day off the astronomical date.
        listOf(
            0.0 to "March equinox", 90.0 to "June solstice",
            180.0 to "September equinox", 270.0 to "December solstice"
        ).map { (deg, name) -> name to SunCalculator.nextSeason(startOfDay(dayMillis), deg) }
            .sortedBy { it.second }
            .forEach { (name, at) -> row(name, dateTime(at)) }
        year.earliestSunrise?.let { row("Earliest sunrise", "${time(it.sun.sunriseMillis)}, ${whenDay(it, dayMillis)}") }
        year.latestSunrise?.let { row("Latest sunrise", "${time(it.sun.sunriseMillis)}, ${whenDay(it, dayMillis)}") }
        year.earliestSunset?.let { row("Earliest sunset", "${time(it.sun.sunsetMillis)}, ${whenDay(it, dayMillis)}") }
        year.latestSunset?.let { row("Latest sunset", "${time(it.sun.sunsetMillis)}, ${whenDay(it, dayMillis)}") }
        end()

        // --- Time zone ----------------------------------------------------------------
        section("Time zone (this device)")
        val zone = ZoneId.systemDefault()
        val instant = Instant.ofEpochMilli(dayMillis)
        val rules = zone.rules
        val isDst = rules.isDaylightSavings(instant)
        val tz = TimeZone.getDefault()
        row("Zone", "${zone.id} (${tz.getDisplayName(isDst, TimeZone.SHORT)})")
        row("Name", tz.getDisplayName(isDst, TimeZone.LONG))
        row("UTC offset", rules.getOffset(instant).id.replace("Z", "+00:00"))
        row("Daylight saving", if (!tz.useDaylightTime() && !isDst) "not used" else if (isDst) "in effect" else "not in effect")
        rules.nextTransition(instant)?.let { t ->
            val change = (t.offsetAfter.totalSeconds - t.offsetBefore.totalSeconds) / 60
            row("Next clock change", "${dateTime(t.instant.toEpochMilli())} " +
                "(${if (change > 0) "forward" else "back"} ${abs(change)} min)")
        }
        // Mean solar time vs clock: how far the zone's clock runs ahead of the sun here.
        // Positive = clock reads later than local mean solar time (location west of the zone's
        // meridian, or DST in effect).
        val clockAheadMin = (rules.getOffset(instant).totalSeconds / 60.0 - lon * 4.0).roundToInt()
        row("Clock vs. sun here", when {
            clockAheadMin == 0 -> "in step"
            clockAheadMin > 0 -> "clock ${duration(clockAheadMin * 60_000L)} ahead of the sun"
            else -> "clock ${duration(-clockAheadMin * 60_000L)} behind the sun"
        })
        sb.append("<small>Zone shown: ${zone.getDisplayName(TextStyle.FULL, Locale.getDefault())}. ")
        sb.append("All times use this device's time zone.</small>")
        end()

        return sb.toString()
    }

    private fun time(millis: Long?): String = millis?.let { timeFmt.format(Date(it)) } ?: "--"
    private fun dateTime(millis: Long): String = dateTimeFmt.format(Date(millis))

    private fun bearing(lat: Double, lon: Double, millis: Long?): String {
        millis ?: return ""
        val az = SunCalculator.sunPosition(lat, lon, millis).azimuthDeg
        return " (${compass(az)} ${az.roundToInt()}°)"
    }

    private fun position(pos: SkyPosition): String {
        val alt = pos.altitudeDeg.roundToInt()
        val where = if (alt >= 0) "$alt° up" else "${-alt}° below horizon"
        return "$where, ${compass(pos.azimuthDeg)} ${pos.azimuthDeg.roundToInt()}°"
    }

    private fun compass(az: Double): String {
        val points = arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
        return points[((az / 22.5).roundToInt()).mod(16)]
    }

    /** "6:12 AM / 4:58 PM" - morning crossing then evening. For golden hour the morning one is
     *  when it ends (sun climbs past 6°) and the evening one when it starts. */
    private fun span(t: SunTimes, morningEnds: Boolean = false): String = when {
        t.sunriseMillis != null && t.sunsetMillis != null ->
            if (morningEnds) "until ${time(t.sunriseMillis)} / from ${time(t.sunsetMillis)}"
            else "${time(t.sunriseMillis)} / ${time(t.sunsetMillis)}"
        t.alwaysDay -> if (morningEnds) "none (sun stays high)" else "never this dark"
        else -> if (morningEnds) "all day (sun stays low)" else "dark all night"
    }

    private fun extreme(day: DaylightDay, fromDay: Long): String =
        "${whenDay(day, fromDay)} - ${duration(day.daylightMillis)}" +
            (day.sun.sunriseMillis?.let { " (${time(it)} to ${time(day.sun.sunsetMillis)})" } ?: "")

    private fun whenDay(day: DaylightDay, fromDay: Long): String {
        val days = ((startOfDay(day.dayMillis) - startOfDay(fromDay) + DAY_MS / 2) / DAY_MS).toInt()
        val rel = when (days) {
            0 -> "today"
            1 -> "tomorrow"
            else -> "in $days days"
        }
        return "${dateFmt.format(Date(day.dayMillis))} ($rel)"
    }

    private fun duration(millis: Long): String {
        val totalMin = (millis / 60_000.0).roundToLong()
        return if (totalMin < 60) "${totalMin}m" else "%dh %02dm".format(totalMin / 60, totalMin % 60)
    }

    private fun signedDuration(millis: Long): String {
        val totalSec = (abs(millis) / 1000.0).roundToLong()
        val sign = if (millis >= 0) "+" else "-"
        val text = if (totalSec >= 60) "${totalSec / 60}m %02ds".format(totalSec % 60) else "${totalSec}s"
        return "$sign$text"
    }
}
