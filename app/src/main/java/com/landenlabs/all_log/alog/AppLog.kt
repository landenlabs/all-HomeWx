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
 *  @author Dennis Lang  (Jan-2017)
 *  @see https://LanDenLabs.com
 *
 */

package com.landenlabs.all_log.alog

/**
 * Application top level logger, defines flavors of logging used to group common activities
 * together like Fragments, Network, Parsing, etc.
 *
 * Each enumeration sets its output (system log, file, or none). Logging happens only if the
 * flavor's output is enabled and the level is at or above the global [ALog.minLevel].
 *
 * Example:
 * ```
 *     AppLog.setMinLevel(Log.DEBUG)
 *     AppLog.LOG_FRAG.d().tag(mTag).cat(" ", "mapViewWidth=", mapViewWidth)
 *     AppLog.LOGFILE.d().self().fmt("%s=%s", "key", "value")
 * ```
 *
 * @author Dennis Lang
 */
@Suppress("unused")
enum class AppLog(@JvmField var out: OutLog) {

    /** Logging to android log system. */
    LOG(OutLog.LogSys),

    /** Logging to private log file. */
    LOGFILE(OutLog.LogFile),

    // =========== Application specific log flavors ===========

    /** General Fragment logging */
    LOG_FRAG(OutLog.LogSys),

    /** General Network activity (currently disabled). */
    LOG_NETWORK(OutLog.LogNone),

    /** General Parsing activity (currently disabled). */
    LOG_PARSING(OutLog.LogNone),
    ;

    enum class OutLog(
        val v: ALog, val d: ALog, val i: ALog, val w: ALog, val e: ALog, val a: ALog
    ) {
        LogSys(ALog.v, ALog.d, ALog.i, ALog.w, ALog.e, ALog.a),
        LogFile(ALog.fv, ALog.fd, ALog.fi, ALog.fw, ALog.fe, ALog.fa),
        LogNone(ALog.none, ALog.none, ALog.none, ALog.none, ALog.none, ALog.none),
    }

    // Logging levels.
    fun v(): ALog = out.v
    fun d(): ALog = out.d
    fun i(): ALog = out.i
    fun w(): ALog = out.w
    fun e(): ALog = out.e
    fun a(): ALog = out.a

    companion object {
        /** Set global minimum log level for both system and file levels. */
        @JvmStatic
        fun setMinLevel(level: Int) {
            ALog.minLevel = level
            ALog.fileMinLevel = level
        }
    }
}
