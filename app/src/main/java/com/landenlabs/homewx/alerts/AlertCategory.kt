// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.alerts

/**
 * Kind of hazard, from the alert's phenomenon code (USA codes only) - picks the alert icon.
 * The full code table is in src/test/resources/usa_alert_phenomena.csv. Its Coastal, Avalanche
 * and Miscellaneous categories share the generic icon, so they are all [OTHER] here, as is any
 * unknown code.
 */
enum class AlertCategory(private vararg val phenomena: String) {
    AIR_QUALITY("TAP", "TAQ", "AS", "TOZ"),
    RAIN_FLOOD("FF", "FA", "TSF", "HY", "FL"),
    TEMPERATURE("EH", "XH", "EC", "FZ", "FR", "HT", "CW"),
    THUNDERSTORM("SV", "TSA", "TO"),
    TROPICAL("HU", "SS", "TR", "TTP", "TY"),
    VISIBILITY("AF", "MH", "DU", "FG", "MF", "MS", "SM", "DS"),
    WIND("BW", "EW", "HW", "WI"),
    WINTER("BZ", "ZF", "IS", "LE", "SQ", "WS", "WW"),
    OTHER;

    companion object {
        /** [event] is only used when there is no code: NWS sends none for a few products. */
        fun of(phenomena: String?, significance: String?, event: String): AlertCategory {
            val code = phenomena?.trim()?.uppercase()
            if (code.isNullOrEmpty()) return ofEvent(event)
            // The one code whose category depends on significance: Dust Advisory is Air Quality,
            // Dust Storm Warning is Visibility.
            if (code == "DS" && significance?.trim().equals("Y", ignoreCase = true)) return AIR_QUALITY
            return values().firstOrNull { code in it.phenomena } ?: OTHER
        }

        private fun ofEvent(event: String): AlertCategory = when {
            listOf("Air Quality", "Air Pollution", "Ozone").any { event.startsWith(it, ignoreCase = true) } -> AIR_QUALITY
            event.startsWith("Hydrologic", ignoreCase = true) -> RAIN_FLOOD
            event.startsWith("Severe Weather", ignoreCase = true) -> THUNDERSTORM
            event.startsWith("Tropical", ignoreCase = true) -> TROPICAL
            else -> OTHER
        }
    }
}
