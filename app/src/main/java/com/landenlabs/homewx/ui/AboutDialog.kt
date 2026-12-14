// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.text.method.LinkMovementMethod
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.text.HtmlCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.landenlabs.homewx.BuildConfig
import com.landenlabs.homewx.R
import com.landenlabs.homewx.weather.WeatherSourceConfig
import com.landenlabs.homewx.weather.WeatherSourceId

/**
 * Tap the app icon in the weather panel's bottom-start corner: version, build, copyright,
 * owner and links (GitHub, Play Store, privacy policy, website). Links open in the browser.
 */
object AboutDialog {
    private const val GITHUB_URL = "https://github.com/landenlabs/all-HomeWx"
    private const val PRIVACY_URL = "https://landenlabs.github.io/all-HomeWx/privacy-policy.html"
    private const val WEBSITE_URL = "https://landenlabs.com"

    fun show(context: Context) {
        val density = context.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val text = TextView(context).apply {
            text = HtmlCompat.fromHtml(buildHtml(context), HtmlCompat.FROM_HTML_MODE_LEGACY).trim()
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setLinkTextColor(0xFF8AB4F8.toInt())
            movementMethod = LinkMovementMethod.getInstance()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_launcher)
            val size = (64 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply { topMargin = pad / 2 }
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(icon)
            addView(text)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.app_name))
            .setView(ScrollView(context).apply { addView(content) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun link(url: String, label: String = url) = "<a href=\"$url\">$label</a>"

    private fun buildHtml(context: Context): String {
        val pkg = context.packageName
        val playUrl = "https://play.google.com/store/apps/details?id=$pkg"
        val buildType = if (BuildConfig.DEBUG) "debug" else "release"
        val source = when (WeatherSourceConfig.getActiveSource(context)) {
            WeatherSourceId.OPEN_METEO -> "Open-Meteo"
            WeatherSourceId.WXDATA -> "WxData"
        }
        return buildString {
            append("Version: <b>${BuildConfig.VERSION_NAME}</b> (${BuildConfig.VERSION_CODE})<br/>")
            append("Build: <b>${BuildConfig.FLAVOR} $buildType</b>, ${BuildConfig.BUILD_TIME}<br/>")
            append("Package: $pkg<br/>")
            append("Weather source: <b>$source</b><br/><br/>")
            append("${context.getString(R.string.settings_about_copyright)}<br/>")
            append("Owner: Dennis Lang - LanDen Labs<br/><br/>")
            append("GitHub: ${link(GITHUB_URL)}<br/>")
            append("Play Store: ${link(playUrl, "HomeWx on Google Play")}<br/>")
            append("Privacy policy: ${link(PRIVACY_URL)}<br/>")
            append("Website: ${link(WEBSITE_URL)}<br/><br/>")
            append("<small>Licensed under the Apache License, Version 2.0.</small>")
        }
    }
}
