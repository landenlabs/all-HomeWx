// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.alerts

import org.junit.Assert.assertEquals
import org.junit.Test

class AlertCategoryTest {
    private val byName = mapOf(
        "Air Quality" to AlertCategory.AIR_QUALITY,
        "Rain/Flood" to AlertCategory.RAIN_FLOOD,
        "Temperature" to AlertCategory.TEMPERATURE,
        "Thunderstorm" to AlertCategory.THUNDERSTORM,
        "Tropical" to AlertCategory.TROPICAL,
        "Visibility" to AlertCategory.VISIBILITY,
        "Wind" to AlertCategory.WIND,
        "Winter Precipitation" to AlertCategory.WINTER,
        "Coastal" to AlertCategory.OTHER,
        "Avalanche" to AlertCategory.OTHER,
        "Miscellaneous" to AlertCategory.OTHER
    )

    @Test
    fun everyUsaCodeMapsToItsTableCategory() {
        val rows = javaClass.getResource("/usa_alert_phenomena.csv")!!.readText().trim().lines().drop(1)
        assertEquals(138, rows.size)
        for (row in rows) {
            val (category, event, phenomena, significance) = row.split(",")
            assertEquals(row, byName.getValue(category), AlertCategory.of(phenomena, significance, event))
        }
    }

    @Test
    fun eventNameIsUsedOnlyWithoutACode() {
        assertEquals(AlertCategory.AIR_QUALITY, AlertCategory.of(null, null, "Air Quality Alert"))
        assertEquals(AlertCategory.OTHER, AlertCategory.of(null, null, "Special Weather Statement"))
        assertEquals(AlertCategory.OTHER, AlertCategory.of("??", "W", "Air Quality Alert"))
    }
}
