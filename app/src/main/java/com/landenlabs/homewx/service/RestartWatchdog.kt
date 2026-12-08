// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.service

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.landenlabs.all_log.alog.ALog
import com.landenlabs.homewx.MainActivity
import com.landenlabs.homewx.ProcessMonitor

/**
 * Brings the dashboard back after the process is killed while it was on screen - e.g. a system
 * WebView update ("stop com.google.android.webview due to installPackageLI"), an OS memory kill,
 * or an install of this app over adb. None of those give the dying process a callback, so:
 *
 *  - While armed, a one-shot alarm sits [RESTART_DELAY_MS] in the future and is pushed forward
 *    every [REARM_INTERVAL_MS] by this process. A live process never lets it fire; a dead one
 *    stops pushing, so the system fires it and [RestartReceiver] relaunches [MainActivity].
 *    The alarm is inexact (no exact-alarm permission), so the relaunch lands a few minutes after
 *    the kill, possibly up to ~10 min later.
 *  - [RestartReceiver] also handles ACTION_MY_PACKAGE_REPLACED, so an update of HomeWx itself
 *    relaunches right away.
 *
 * Armed means "the dashboard should be showing": it arms when [MainActivity] starts and disarms
 * when the user leaves on purpose - backs out of MainActivity, or the app's last started activity
 * stops while the screen is on (home / app switch). Opening Settings keeps it armed, and so does
 * a stop caused by the screen turning off. Force-stop clears the alarm too, so a deliberate
 * force-stop is never undone. Hooked up by [install] from HomeWxApp.onCreate.
 *
 * Android 10+ blocks activity starts from the background unless the app may draw overlays
 * ("Display over other apps"), so the relaunch only works once that is granted
 * (Settings > Display > Auto-restart). Without it the attempt is logged and nothing else happens.
 */
object RestartWatchdog {
    private const val TAG = "HomeWxRestart"
    private const val PREFS = "restart_watchdog"
    private const val KEY_ARMED = "armed"
    private const val REQUEST_CODE = 7101
    private const val RESTART_DELAY_MS = 3 * 60 * 1000L
    private const val REARM_INTERVAL_MS = 60 * 1000L

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var appContext: Context
    private var startedActivities = 0

    /** Call from Application.onCreate. */
    fun install(application: Application) {
        appContext = application
        application.registerActivityLifecycleCallbacks(activityCallbacks)
    }

    private val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities++
            if (activity is MainActivity) arm(activity)
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities--
            if (startedActivities > 0 || activity.isChangingConfigurations) return
            val screenOn = activity.getSystemService(PowerManager::class.java)?.isInteractive ?: true
            if (screenOn) disarm(activity, "app left with screen on")
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity is MainActivity && activity.isFinishing) disarm(activity, "MainActivity finished")
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    private val rearmTask = object : Runnable {
        override fun run() {
            if (!isArmed(appContext)) return
            scheduleAlarm(appContext)
            handler.postDelayed(this, REARM_INTERVAL_MS)
        }
    }

    /** True when the OS will let [RestartReceiver] start [MainActivity] from the background. */
    fun canRelaunch(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isArmed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ARMED, false)

    fun arm(context: Context) {
        appContext = context.applicationContext
        if (!isArmed(appContext)) ProcessMonitor.event("RestartWatchdog armed canRelaunch=", canRelaunch(appContext))
        setArmed(appContext, true)
        handler.removeCallbacks(rearmTask)
        rearmTask.run()
    }

    fun disarm(context: Context, why: String) {
        appContext = context.applicationContext
        if (isArmed(appContext)) ProcessMonitor.event("RestartWatchdog disarmed - ", why)
        setArmed(appContext, false)
        handler.removeCallbacks(rearmTask)
        alarmManager(appContext).cancel(pendingIntent(appContext))
    }

    private fun setArmed(context: Context, armed: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ARMED, armed).apply()
    }

    private fun scheduleAlarm(context: Context) {
        try {
            alarmManager(context).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + RESTART_DELAY_MS,
                pendingIntent(context)
            )
        } catch (ex: Exception) {
            ALog.w.msg(TAG, "watchdog alarm schedule failed ", ex)
        }
    }

    private fun alarmManager(context: Context) = context.getSystemService(AlarmManager::class.java)

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_CODE,
        Intent(context, RestartReceiver::class.java).setAction(RestartReceiver.ACTION_WATCHDOG),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** Called by [RestartReceiver] in a (usually freshly started) process. */
    internal fun relaunch(context: Context, trigger: String) {
        if (!isArmed(context)) {
            ProcessMonitor.event("RestartWatchdog ", trigger, " ignored - not armed")
            return
        }
        val allowed = canRelaunch(context)
        ProcessMonitor.event("RestartWatchdog relaunching MainActivity trigger=", trigger, " canRelaunch=", allowed)
        if (!allowed) {
            ALog.w.msg(TAG, "relaunch blocked: 'Display over other apps' not granted - enable Settings > Auto-restart")
        }
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (ex: Exception) {
            ALog.w.msg(TAG, "relaunch startActivity failed ", ex)
        }
    }
}

/** Fires for the [RestartWatchdog] alarm and for updates of this app (ACTION_MY_PACKAGE_REPLACED). */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_WATCHDOG -> RestartWatchdog.relaunch(context, "watchdog alarm")
            Intent.ACTION_MY_PACKAGE_REPLACED -> RestartWatchdog.relaunch(context, "package replaced")
        }
    }

    companion object {
        const val ACTION_WATCHDOG = "com.landenlabs.homewx.action.RESTART_WATCHDOG"
    }
}
