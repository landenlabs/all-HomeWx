/*
 *  Copyright (c) 2026 Dennis Lang (LanDen Labs)
 *
 *  Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
 *  associated documentation files (the "Software"), to deal in the Software without restriction, including
 *  without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 *  copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the
 *  following conditions:
 *
 *  The above copyright notice and this permission notice shall be included in all copies or substantial
 *  portions of the Software.
 *
 *  THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
 *  LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN
 *  NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 *  WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 *  SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 *
 *  @author Dennis Lang
 *  @see https://LanDenLabs.com
 *
 */

package com.landenlabs.all_log.alog

import android.util.Log

/**
 * Global uncaught-exception logger. Writes the fatal exception to logcat and synchronously to
 * [ALogFileWriter.Default] (if open), then hands off to the previously installed handler
 * (Crashlytics, then the platform's "app has stopped" handler) so normal crash reporting still runs.
 *
 * Install after any crash reporter (ex Firebase Crashlytics) so this runs first and chains to it.
 */
object ALogCrashHandler : Thread.UncaughtExceptionHandler {

    private var previous: Thread.UncaughtExceptionHandler? = null
    private var onCrash: ((Thread, Throwable) -> Unit)? = null

    /**
     * Install as the default handler. [onCrash] runs first (on the crashing thread) for app-specific
     * bookkeeping, ex marking a heartbeat file; keep it short and synchronous.
     */
    @JvmStatic
    @JvmOverloads
    fun install(onCrash: ((Thread, Throwable) -> Unit)? = null) {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current === this) return
        previous = current
        this.onCrash = onCrash
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    @Suppress("DEPRECATION")  // Thread.threadId() needs API 36
    override fun uncaughtException(thread: Thread, ex: Throwable) {
        try {
            val stack = Log.getStackTraceString(ex)
            val header = "FATAL uncaught exception on thread=" + thread.name + " id=" + thread.id
            Log.e(ALog.TAG_PREFIX, header + "\n" + stack)
            ALogFileWriter.Default.flushSync(ALog.ASSERT, ALog.TAG_PREFIX + "Crash", header, stack)
            onCrash?.invoke(thread, ex)
        } catch (ignore: Throwable) {
            // Never let logging prevent the original handler from running.
        } finally {
            previous?.uncaughtException(thread, ex)
        }
    }
}
