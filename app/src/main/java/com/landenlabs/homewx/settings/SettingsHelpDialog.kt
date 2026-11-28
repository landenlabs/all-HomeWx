// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.settings

import android.content.Context
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.landenlabs.homewx.R

/** Settings > Help: plain-language notes on what each setting does ([R.string.settings_help_html]).
 *  Same scrolling-HTML dialog shape as [PrivacyDialog]. */
object SettingsHelpDialog {
    fun show(context: Context) {
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val text = TextView(context).apply {
            text = HtmlCompat.fromHtml(context.getString(R.string.settings_help_html), HtmlCompat.FROM_HTML_MODE_LEGACY).trim()
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.settings_help_title)
            .setView(ScrollView(context).apply { addView(text) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
