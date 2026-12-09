// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.landenlabs.homewx.R

/** Shown when an hourly forecast card is tapped: explains the colors and borders
 *  [HourlyForecastAdapter] applies. Colors come from the same resources the adapter uses, so the
 *  legend text matches the cards. Same scrolling-HTML dialog shape as SettingsHelpDialog. */
object HourlyCardLegendDialog {
    fun show(context: Context) {
        fun hex(@ColorRes res: Int) = String.format("#%06X", 0xFFFFFF and ContextCompat.getColor(context, res))
        val html = context.getString(
            R.string.hourly_legend_html,
            hex(R.color.accent_day_marker),
            hex(R.color.accent_cool),
            hex(R.color.accent_warm),
            hex(R.color.accent_purple),
            hex(R.color.accent_cool),
            hex(R.color.wind_strong)
        )
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val text = TextView(context).apply {
            text = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).trim()
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.hourly_legend_title)
            .setView(ScrollView(context).apply { addView(text) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
