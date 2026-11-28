// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.landenlabs.homewx.R

/**
 * Full-screen [Dialog] that temporarily re-parents an existing [view] out of its split-screen
 * container, then puts it back at the same index with the same layout params on dismiss - the
 * view is only moved, never recreated, so a chart keeps its data and listeners. Same idea as
 * [FullScreenWebViewDialog], minus the WebView-specific close button. [onDismissed] runs after
 * the view is back home (e.g. to re-hide a legend shown only while full screen).
 */
class FullScreenViewDialog(
    context: Context,
    private val view: View,
    private val onDismissed: () -> Unit = {}
) : Dialog(context, R.style.Theme_HomeWx_FullScreenDialog) {

    private val originalParent = view.parent as ViewGroup
    private val originalIndex = originalParent.indexOfChild(view)
    private val originalLayoutParams = view.layoutParams

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(context)
        originalParent.removeView(view)
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Keep the chart's axis labels clear of the status/navigation bars if the window is
        // drawn edge-to-edge.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val margin = (8 * context.resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + margin, bars.top + margin, bars.right + margin, bars.bottom + margin)
            insets
        }
        setContentView(root)
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** Back press and [cancel] both route through here - the one place the view is handed back. */
    override fun dismiss() {
        (view.parent as? ViewGroup)?.removeView(view)
        if (originalParent.indexOfChild(view) == -1) {
            originalParent.addView(view, originalIndex.coerceIn(0, originalParent.childCount), originalLayoutParams)
        }
        super.dismiss()
        onDismissed()
    }
}
