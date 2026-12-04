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

import android.content.Context
import android.util.Log

/**
 * Holds the output target for one [ALog] level and defines the [LogPrinter] interface.
 *
 * @author Dennis Lang
 */
class ALogOut {

    interface LogPrinter {
        fun println(priority: Int, tag: String, msg: String)
        fun open(context: Context)
        fun maxTagLen(): Int

        companion object {
            const val MAX_TAG_LEN = 100
        }
    }

    // =============================================================================================
    /** Android system log (logcat). */
    class SysLog : LogPrinter {
        override fun println(priority: Int, tag: String, msg: String) {
            Log.println(priority, tag, msg)
        }

        override fun open(context: Context) {}

        // Tag must not exceed 23 characters before API 26; kept for all levels so tags stay uniform.
        override fun maxTagLen(): Int = LOG_TAG_LEN

        companion object {
            const val LOG_TAG_LEN = 23
        }
    }

    @JvmField
    var outPrn: LogPrinter = SysLog()
}
