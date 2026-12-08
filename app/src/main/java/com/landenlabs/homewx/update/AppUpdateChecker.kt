// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import com.landenlabs.all_log.alog.ALog
import com.landenlabs.homewx.state.AppState
import kotlinx.coroutines.flow.update

/**
 * Asks Google Play (In-App Updates API) whether a newer version of this app is published and
 * puts its versionCode in [com.landenlabs.homewx.model.UiState.availableUpdateVersionCode], which
 * turns the Settings gear green and shows the update banner at the top of Settings.
 *
 * Detection only - the actual update goes through the Play Store page ([openStorePage]), so the
 * dashboard is never interrupted by an update flow. Play only answers for installs that came
 * from Play: an adb / Android Studio install fails with ERROR_APP_NOT_OWNED (or similar), which
 * is logged at info level and leaves the state unchanged.
 */
object AppUpdateChecker {
    private const val TAG = "HomeWxUpdate"

    fun check(context: Context) {
        val appContext = context.applicationContext
        try {
            AppUpdateManagerFactory.create(appContext).appUpdateInfo
                .addOnSuccessListener { info ->
                    val available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    val versionCode = if (available) info.availableVersionCode() else null
                    if (AppState.uiState.value.availableUpdateVersionCode != versionCode) {
                        ALog.i.msg(TAG, "update available versionCode=", versionCode)
                    }
                    AppState.uiState.update { it.copy(availableUpdateVersionCode = versionCode) }
                }
                .addOnFailureListener { ex ->
                    // Expected for sideloaded/debug installs and devices without the Play Store.
                    ALog.i.msg(TAG, "update check unavailable: ", ex.message)
                }
        } catch (ex: Exception) {
            ALog.i.msg(TAG, "update check failed ", ex)
        }
    }

    /** Opens this app's Play Store listing (the Play app if present, else the web page). */
    fun openStorePage(context: Context) {
        val pkg = context.packageName
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
            .setPackage("com.android.vending")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(market)
        } catch (_: ActivityNotFoundException) {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
