// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.alerts

import com.landenlabs.homewx.weather.GeoLocation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** CAP severity, most to least severe - the order the alert list and the icon tint use. */
enum class AlertSeverity {
    EXTREME, SEVERE, MODERATE, MINOR, UNKNOWN;

    companion object {
        /** Parses the CAP severity word both NWS and TWC send ("Extreme", "Severe", ...). */
        fun parse(text: String?): AlertSeverity =
            values().firstOrNull { it.name.equals(text?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

/** One active watch/warning/advisory for the home location, from whichever [AlertProvider] ran.
 *  Times are epoch millis, null when the source left them out. */
data class WeatherAlert(
    val id: String,
    /** Kind of alert, e.g. "Winter Storm Warning". */
    val event: String,
    val headline: String?,
    val severity: AlertSeverity,
    val urgency: String?,
    val certainty: String?,
    val description: String?,
    val instruction: String?,
    val areaDesc: String?,
    val senderName: String?,
    val issuedMillis: Long?,
    val effectiveMillis: Long?,
    val onsetMillis: Long?,
    val expiresMillis: Long?,
    val endsMillis: Long?,
    /** Short source label shown in the panel ("NWS", "WxData"). */
    val source: String,
    /** Phenomenon code, e.g. "WS" (winter storm). Null when the source sent none. */
    val phenomena: String? = null,
    /** "W" warning, "A" watch, "Y" advisory, "S" statement, ... */
    val significance: String? = null
) {
    val category: AlertCategory get() = AlertCategory.of(phenomena, significance, event)

    /** When the hazard itself is over - [endsMillis] if given, else when this message [expiresMillis]. */
    val untilMillis: Long? get() = endsMillis ?: expiresMillis

    /** When the hazard begins. Onset first: CAP "effective" is when the message itself took effect,
     *  usually the issue time, even for a storm that is still two days away. */
    val startMillis: Long? get() = onsetMillis ?: effectiveMillis

    /** Short label for an alert that hasn't begun yet: the time ("7:00 PM") if it begins later
     *  today, else the day of the week ("Tue"). Null once it has begun, or if the start is unknown. */
    fun upcomingStartLabel(
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String? {
        val start = startMillis?.takeIf { it > nowMillis } ?: return null
        val startTime = Instant.ofEpochMilli(start).atZone(zone)
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val pattern = if (startTime.toLocalDate() == today) "h:mm a" else "EEE"
        return startTime.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun isActive(nowMillis: Long): Boolean = untilMillis?.let { it > nowMillis } ?: true
}

/** Returns the alerts in effect at [GeoLocation]. Blocking network call - run on Dispatchers.IO. */
interface AlertProvider {
    val sourceLabel: String
    fun getActiveAlerts(location: GeoLocation): List<WeatherAlert>
}

/** Most severe first, then soonest to end. */
fun List<WeatherAlert>.sortedForDisplay(): List<WeatherAlert> =
    sortedWith(compareBy<WeatherAlert> { it.severity.ordinal }.thenBy { it.untilMillis ?: Long.MAX_VALUE })
