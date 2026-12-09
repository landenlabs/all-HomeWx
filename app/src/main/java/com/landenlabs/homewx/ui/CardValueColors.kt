// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import androidx.annotation.ColorRes
import com.landenlabs.homewx.R

/** Shared threshold colors for the Past / Hourly / Daily forecast cards. Both compare the
 *  rounded value the card displays, so e.g. "32°F" is always purple and "20 mph" always red.
 *  Keep [R.string.hourly_legend_html] in step with these. */
internal const val FREEZING_TEMP_F = 32
internal const val STRONG_WIND_MPH = 20

/** Temperature text color: at/below freezing is purple, overriding the hottest-of-set yellow
 *  ([isHottest]); otherwise yellow for the hottest, purple for the coldest ([isColdest]). */
@ColorRes
internal fun cardTempColorRes(tempRounded: Int?, isHottest: Boolean = false, isColdest: Boolean = false): Int = when {
    tempRounded != null && tempRounded <= FREEZING_TEMP_F -> R.color.accent_purple
    isHottest -> R.color.accent_warm
    isColdest -> R.color.accent_purple
    else -> R.color.text_primary
}

/** Wind text color: light red at/above [STRONG_WIND_MPH], matching the current-conditions wind. */
@ColorRes
internal fun cardWindColorRes(windRounded: Int?): Int =
    if (windRounded != null && windRounded >= STRONG_WIND_MPH) R.color.wind_strong else R.color.text_primary
