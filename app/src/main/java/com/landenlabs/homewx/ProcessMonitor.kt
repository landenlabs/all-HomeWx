// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.pm.PackageInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.webkit.WebView
import com.landenlabs.all_log.alog.ALog
import com.landenlabs.all_log.alog.ALogCrashHandler
import com.landenlabs.all_log.alog.ALogFileWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Long-run diagnostics written to our own log file, so an unattended tablet that drops the app
 * leaves a record behind (logcat's ring buffer wraps within an hour or two, and Crashlytics never
 * sees an OS kill):
 *  - every 20 min: process + device memory ([ALog.memoryString])
 *  - uncaught exceptions, with full stack, written synchronously before the process dies
 *  - lifecycle events (activities, monitor service, onTrimMemory/onLowMemory)
 *  - at startup, how the previous process ended. Android has no callback when it kills a
 *    process, so a 1-minute heartbeat file records the last time we were alive and the last
 *    event; on Android 11+ the system's own exit reason (low memory, crash, ANR, ...) is added.
 *    Packages updated since the last heartbeat are listed too: an update of Play Services or
 *    WebView force-stops every app that has its code loaded, which looks like a silent kill.
 *
 * File: /sdcard/Android/data/com.landenlabs.all_homewx/files/logs/com.landenlabs.all_homewx.filelog.txt
 * (plus .gz with the previous 10 MB). Pull with:
 *   adb pull /sdcard/Android/data/com.landenlabs.all_homewx/files/logs
 *
 * Release builds log only ERROR to logcat; `adb shell setprop log.tag.HomeWx VERBOSE` restores
 * full logcat output within a minute, no restart needed. The file always gets INFO from this
 * class plus WARN and above from everything else.
 */
object ProcessMonitor {
    private const val TAG = "Process"
    private const val MEMORY_INTERVAL_MS = 20 * 60 * 1000L
    private const val HEARTBEAT_INTERVAL_MS = 60 * 1000L
    private const val HEARTBEAT_FILE = "process_heartbeat.txt"
    private const val MAX_EXIT_REASONS = 5
    private const val MAX_UPDATED_PACKAGES = 10
    /** An update this soon after the last heartbeat is reported as the likely killer. */
    private const val UPDATE_KILL_WINDOW_MS = 3 * HEARTBEAT_INTERVAL_MS

    private lateinit var app: Application
    private lateinit var handler: Handler
    private lateinit var heartbeatFile: File
    private val startMillis = System.currentTimeMillis()

    @Volatile
    private var lastEvent = "start"

    /** Most recent [ALog.memoryString] sample, kept in the heartbeat so a kill shows the memory before it. */
    @Volatile
    private var lastMemory = ""

    /** Previous run's last heartbeat, for the package-update scan (0 = none). */
    private var prevBeat = 0L

    private val timeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }

    private fun time(millis: Long): String = timeFmt.get()!!.format(Date(millis))

    /** Call first thing in Application.onCreate, after Telemetry.init so the crash handler chains to Crashlytics. */
    fun start(application: Application) {
        app = application
        heartbeatFile = File(app.filesDir, HEARTBEAT_FILE)

        ALog.TAG_PREFIX = "HomeWx"
        ALog.setLevelsFromProperty(BuildConfig.DEBUG)
        ALog.fileMinLevel = ALog.INFO
        ALog.fileCopyLevel = ALog.WARN
        ALogFileWriter.init(app)
        ALogCrashHandler.install { thread, ex ->
            lastEvent = "crash " + ex.javaClass.name + " on thread " + thread.name
            writeHeartbeat()
        }

        log(
            "START pid=", Process.myPid(), " version=", BuildConfig.VERSION_NAME,
            " built=", BuildConfig.BUILD_TIME, " flavor=", BuildConfig.FLAVOR,
            " device=", Build.MANUFACTURER, " ", Build.MODEL, " android=", Build.VERSION.RELEASE,
            " sdk=", Build.VERSION.SDK_INT, " logcatLevel=", ALog.minLevel,
            " file=", ALogFileWriter.Default.getFile()
        )
        reportPreviousRun()
        writeHeartbeat()

        app.registerActivityLifecycleCallbacks(activityCallbacks)

        handler = Handler(HandlerThread("ProcessMonitor").apply { start() }.looper)
        handler.post(memoryTask)   // baseline sample right away
        if (prevBeat > 0) handler.post { reportUpdatedPackages(prevBeat) }
        handler.postDelayed(heartbeatTask, HEARTBEAT_INTERVAL_MS)
    }

    /** Record a lifecycle event in the log and as the heartbeat's last event. */
    fun event(vararg args: Any?) {
        log(*args)
        lastEvent = ALog.join("", 0, args, null)
        if (::handler.isInitialized) handler.post { writeHeartbeat() }
    }

    fun onTrimMemory(level: Int) {
        event("onTrimMemory level=", trimLevelName(level))
        // A memory sample alongside each system memory-pressure signal (UI_HIDDEN is just "went to background").
        if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && ::handler.isInitialized) {
            handler.post { log("trim ", ALog.memoryString(app)) }
        }
    }

    fun onLowMemory() {
        event("onLowMemory")
        if (::handler.isInitialized) handler.post { log("lowMemory ", ALog.memoryString(app)) }
    }

    // ---------------------------------------------------------------------------------------------

    /** Writes to the file (fi) and, when enabled, logcat (i). */
    private fun log(vararg args: Any?) {
        ALog.fi.msg(TAG, *args)
        ALog.i.msg(TAG, *args)
    }

    private val memoryTask = object : Runnable {
        override fun run() {
            lastMemory = ALog.memoryString(app)
            log(lastMemory)
            writeHeartbeat()
            handler.postDelayed(this, MEMORY_INTERVAL_MS)
        }
    }

    private val heartbeatTask = object : Runnable {
        override fun run() {
            writeHeartbeat()
            val before = ALog.minLevel
            if (ALog.setLevelsFromProperty(BuildConfig.DEBUG) != before) {
                log("logcat level changed ", before, " -> ", ALog.minLevel, " (log.tag.HomeWx)")
            }
            handler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
        }
    }

    @Synchronized
    private fun writeHeartbeat() {
        try {
            heartbeatFile.writeText(
                "pid=" + Process.myPid() + "\n" +
                    "start=" + startMillis + "\n" +
                    "beat=" + System.currentTimeMillis() + "\n" +
                    "event=" + lastEvent.replace('\n', ' ') + "\n" +
                    "mem=" + lastMemory.replace('\n', ' ') + "\n"
            )
        } catch (ex: Exception) {
            ALog.w.msg(TAG, "heartbeat write failed ", ex)
        }
    }

    /** How the previous process ended: our heartbeat record, plus the system's exit reasons on API 30+. */
    private fun reportPreviousRun() {
        var prevStart = 0L
        try {
            if (heartbeatFile.exists()) {
                val values = heartbeatFile.readLines()
                    .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 } }
                    .associate { it[0] to it[1] }
                prevStart = values["start"]?.toLongOrNull() ?: 0L
                val beat = values["beat"]?.toLongOrNull() ?: 0L
                val event = values["event"] ?: "?"
                prevBeat = beat
                val bootMillis = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                val cause = when {
                    event.startsWith("crash") -> "ended by uncaught exception"
                    beat < bootMillis -> "device rebooted since (boot at " + time(bootMillis) + ")"
                    else -> "no exit callback - killed by the OS (low memory / app sleep), force-stop, or update"
                }
                log(
                    "PREVIOUS RUN pid=", values["pid"], " started=", time(prevStart),
                    " lastAlive=", time(beat), " (", (startMillis - beat) / 1000, "s before this start)",
                    " ranFor=", (beat - prevStart) / 60000, "min lastEvent=[", event, "] -> ", cause
                )
                values["mem"]?.takeIf { it.isNotBlank() }?.let { log("PREVIOUS RUN last ", it) }
            } else {
                log("PREVIOUS RUN none recorded (first run with ProcessMonitor)")
            }
        } catch (ex: Exception) {
            ALog.w.msg(TAG, "previous run read failed ", ex)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val am = app.getSystemService(ActivityManager::class.java)
                am.getHistoricalProcessExitReasons(app.packageName, 0, MAX_EXIT_REASONS)
                    .filter { it.timestamp > prevStart }
                    .forEach { info ->
                        log(
                            "EXIT REASON pid=", info.pid, " at=", time(info.timestamp),
                            " reason=", exitReasonName(info.reason), " status=", info.status,
                            " importance=", info.importance, " pssKB=", info.pss, " rssKB=", info.rss,
                            " desc=", info.description
                        )
                    }
            } catch (ex: Exception) {
                ALog.w.msg(TAG, "exit reasons failed ", ex)
            }
        }
    }

    /**
     * Packages installed or updated between the previous run's last heartbeat and now. Android
     * force-stops every process that has an updated package's code loaded (Play Services via
     * Firebase, WebView), and pre-11 devices give no exit reason, so this is the only trace.
     * Android 11+ only sees packages declared in the manifest `<queries>` (plus the WebView
     * provider, looked up directly).
     */
    private fun reportUpdatedPackages(beat: Long) {
        try {
            val now = System.currentTimeMillis()
            val packages = HashMap<String, PackageInfo>()
            @Suppress("DEPRECATION")
            app.packageManager.getInstalledPackages(0).forEach { packages[it.packageName] = it }
            WebView.getCurrentWebViewPackage()?.let { packages[it.packageName] = it }

            val updated = packages.values
                .filter { it.lastUpdateTime > beat - HEARTBEAT_INTERVAL_MS && it.lastUpdateTime <= now }
                .sortedBy { it.lastUpdateTime }
            if (updated.isEmpty()) {
                log("PREVIOUS RUN no packages updated since lastAlive (checked ", packages.size, ")")
                return
            }
            updated.take(MAX_UPDATED_PACKAGES).forEach { info ->
                val self = if (info.packageName == app.packageName) " (this app)" else ""
                log(
                    "PREVIOUS RUN package updated ", info.packageName, self, " version=", info.versionName,
                    " at=", time(info.lastUpdateTime), " (", (info.lastUpdateTime - beat) / 1000, "s after lastAlive)"
                )
            }
            if (updated.size > MAX_UPDATED_PACKAGES) {
                log("PREVIOUS RUN ... ", updated.size - MAX_UPDATED_PACKAGES, " more packages updated")
            }
            updated.firstOrNull { it.lastUpdateTime - beat <= UPDATE_KILL_WINDOW_MS }?.let {
                log("PREVIOUS RUN likely killed by update of ", it.packageName, " at ", time(it.lastUpdateTime))
            }
        } catch (ex: Exception) {
            ALog.w.msg(TAG, "updated packages scan failed ", ex)
        }
    }

    private val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
            event(activity.javaClass.simpleName, ".onCreate restored=", savedInstanceState != null)

        override fun onActivityStarted(activity: Activity) = event(activity.javaClass.simpleName, ".onStart")
        override fun onActivityStopped(activity: Activity) = event(activity.javaClass.simpleName, ".onStop")

        override fun onActivityDestroyed(activity: Activity) = event(
            activity.javaClass.simpleName, ".onDestroy finishing=", activity.isFinishing,
            " configChange=", activity.isChangingConfigurations
        )

        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    @Suppress("DEPRECATION")
    private fun trimLevelName(level: Int): String = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> "RUNNING_MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> "RUNNING_LOW"
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "RUNNING_CRITICAL"
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> "UI_HIDDEN"
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> "BACKGROUND"
        ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "MODERATE"
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "COMPLETE"
        else -> level.toString()
    }

    private fun exitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> reason.toString()
    }
}
