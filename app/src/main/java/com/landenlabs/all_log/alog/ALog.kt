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

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.Debug
import android.os.Looper
import android.os.Process
import android.util.Log
import android.widget.Toast
import java.io.File
import java.lang.ref.WeakReference

/**
 * Log wrapper (helper) enumeration class. Built-in joining of object strings or formatting
 * delayed until logging is required.
 *
 * Avoid pre-joining strings, such as:
 * ```
 *    ALog.d.tagMsg(this, " var1=" + var1 + " var2=" + var2)
 * ```
 * Instead, let ALog do the joining to avoid overhead when logging is disabled.
 * ```
 *    ALog.d.tagMsg(this, " var1=", var1, " var2=", var2)
 * ```
 *
 * Primary methods (caller provides tag - first argument is a String tag, `this`, or [TAG_PREFIX]):
 *  - tagMsg(tag, args...)  /  msg(tag, args...)
 *  - tagMsg(tag, msg, throwable)  /  msg(tag, msg, throwable)
 *  - tagMsgStack(tag, args...)
 *  - tagFmt(tag, fmt, args...)
 *
 * Slower methods automatically generate TAG from the stack trace (or a tag set by tag()/self()):
 *  - msg(msg)
 *  - msg(msg, throwable)
 *  - fmt(fmt, args...)
 *  - cat(separator, args...)
 *  - tr(throwable)
 *
 * Examples:
 * ```
 *    // Set once at app startup, every logcat tag starts with it.
 *    ALog.TAG_PREFIX = "HomeWx"
 *
 *    // Optimized methods, caller provides TAG.
 *    ALog.d.msg(this, "log this message")
 *    ALog.d.msg(ALog.TAG_PREFIX, "log with just the app tag")
 *    ALog.d.tagMsg(this, "log this message with exception", ex)
 *    ALog.d.tagMsg(this, "Data", badData, " should be", goodData)
 *    ALog.d.tagFmt(TAG, "First:%s Last:%s", firstName, lastName)
 *
 *    // Slower calls will generate TAG from stack trace.
 *    ALog.d.msg("log this message")
 *    ALog.d.msg("log this message with exception", ex)
 *    ALog.d.fmt("First:%s Last:%s", firstName, lastName)
 *
 *    // Cascaded usage:
 *    ALog.e.tag("MyFooClass").fmt("First:%s Last:%s", mFirst, mLast)
 *
 *    // Log levels prefixed with 'f' go to the private log file (see ALogFileWriter.init).
 *    ALog.fi.msg(this, "written to file only")
 * ```
 * @see AppLog
 * @author Dennis Lang
 */
@Suppress("unused", "MemberVisibilityCanBePrivate", "EnumEntryName")
enum class ALog(private val mLevel: Int, private val filePrinter: Boolean = false) {

    // Logging levels (2=V, 3=D, 4=I, 5=W 6=E 7=A)

    // ==== Log levels to system log file.
    /** Verbose log priority level 2 */
    v(Log.VERBOSE),
    /** Debug log priority level 3 */
    d(Log.DEBUG),
    /** Info log priority level 4 */
    i(Log.INFO),
    /** Warning log priority level 5 */
    w(Log.WARN),
    /** Error log priority level 6 */
    e(Log.ERROR),
    /** Assert log priority level 7 */
    a(Log.ASSERT),

    /** Disabled log priority level 8 */
    none(Log.ASSERT + 1),

    // ==== Log levels to private log file.
    fv(Log.VERBOSE, true),
    fd(Log.DEBUG, true),
    fi(Log.INFO, true),
    fw(Log.WARN, true),
    fe(Log.ERROR, true),
    fa(Log.ASSERT, true),
    ;

    private val mOut = ALogOut().also { if (filePrinter) it.outPrn = ALogFileWriter.Default }

    /**
     * True if a message at this level goes anywhere: file levels (fv..fa) check [fileMinLevel],
     * system levels check [minLevel] or the file copy threshold [fileCopyLevel].
     */
    val isLoggable: Boolean
        get() = if (filePrinter) mLevel >= fileMinLevel else mLevel >= minLevel || mLevel >= fileCopyLevel

    // ---------------------------------------------------------------------------------------------

    /**
     * Custom formatting TAGs - uses optional parameters following ALog.Fmt.xxx tag
     *
     * Extend this enum to support your own custom formatting needs. The goal is to avoid
     * preformatting any log information until the log message is needed (inside log level threshold).
     *
     * Id - identical to the default Tag value which is the objects class name and unique id.
     * Useful to monitor a collection of similar objects, the unique id helps distinguish instances.
     *
     * Example:
     *    ALog.d.tagMsg(this, "pre msg", " Foo=", ALog.Fmt.Id, objFoo, " trailer msg")
     */
    enum class Fmt {
        Id {
            override fun append(delimiter: CharSequence, idx: Int, tokens: Array<out Any?>, sb: StringBuilder) {
                // Throws exception if missing argument.
                sb.append(tagId(tokens[idx]))
                join(delimiter, idx + 1, tokens, sb)
            }
        },
        ;

        internal open fun append(delimiter: CharSequence, idx: Int, tokens: Array<out Any?>, sb: StringBuilder) {
            join(delimiter, idx, tokens, sb)
        }
    }

    /**
     * Replace this level's output target. Note - the level is a singleton, so this changes the
     * target for every later use of this level, not just the current chained call.
     *
     * Example:
     *   ALog.i.out(ALogFileWriter.Default).tag("FooBar").cat(" ", "aaaa", "bbbbb", "ccccc")
     */
    fun out(logPrn: ALogOut.LogPrinter): ALog {
        mOut.outPrn = logPrn
        return this
    }

    // =============================================================================================
    // Common API for logging messages - caller provides tag.
    // =============================================================================================

    /** If valid log level, print tag and msg. */
    fun tagMsg(tagObj: Any?, msgStr: String) {
        if (isLoggable) {
            println(tagStr(tagObj), msgStr)
        }
    }

    /**
     * If valid log level, print tag with args joined together. Pass values as separate args
     * instead of pre-concatenating, so no string building happens when the level is disabled:
     * `tagMsg(this, "count=", count)` not `tagMsg(this, "count=$count")`.
     * A Throwable as the last arg also gets its stack trace appended.
     */
    fun tagMsg(tagObj: Any?, vararg args: Any?) {
        if (isLoggable) {
            println(tagStr(tagObj), joinWithStack(args))
        }
    }

    /** If valid log level, print tag, msg and Throwable's message and stack trace. */
    fun tagMsg(tagObj: Any?, msgStr: String, tr: Throwable?) {
        if (isLoggable) {
            println(tagStr(tagObj), msgStr + "\n" + Log.getStackTraceString(tr))
        }
    }

    /**
     * Same as [tagMsg]; first argument is the tag (String, `this`, or [TAG_PREFIX]).
     * Pass values as separate args: `msg(this, "hello", " world")` not `msg(this, "hello" + " world")`.
     * A Throwable as the last arg also gets its stack trace appended.
     */
    fun msg(tagObj: Any?, vararg args: Any?) {
        if (isLoggable) {
            println(tagStr(tagObj), joinWithStack(args))
        }
    }

    /** Same as [tagMsg] with Throwable; first argument is the tag (String, `this`, or [TAG_PREFIX]). */
    fun msg(tagObj: Any?, msgStr: String, tr: Throwable?) {
        tagMsg(tagObj, msgStr, tr)
    }

    /** If valid log level, print tag, msg and the current stack trace. */
    fun tagMsgStack(tagObj: Any?, vararg args: Any?) {
        if (isLoggable) {
            println(tagStr(tagObj), join("", 0, args, null) + " -stack- " + getMsgStack(null))
        }
    }

    /** If valid log level, format message with String.format and print. */
    fun tagFmt(tagObj: Any?, fmt: String, vararg args: Any?) {
        if (isLoggable) {
            println(tagStr(tagObj), String.format(fmt, *args))
        }
    }

    /** Helper to format objects into strings, empty if level is not loggable. */
    fun toString(obj: Any?): String {
        if (!isLoggable) return ""
        return if (obj is Throwable) {
            "Exception Msg=" + obj.localizedMessage + (obj.cause?.let { " Cause=$it" } ?: "")
        } else {
            obj.toString()
        }
    }

    // =============================================================================================
    // Tag manipulation (cascaded API)
    // =============================================================================================

    /** Set tag used by subsequent slow-path calls on this thread; null/empty = generate from stack. */
    fun tag(tagStr: String?): ALog {
        if (isLoggable) {
            THREAD_TAG.set(tagStr?.takeIf { it.isNotEmpty() })
        }
        return this
    }

    /** Set tag from object's simple class name and id. */
    fun tag(obj: Any?): ALog {
        if (isLoggable) {
            THREAD_TAG.set(tagStr(obj))
        }
        return this
    }

    /**
     * Set tag to automatically identify self (class calling ALog by stack inspection).
     * Warning - Stack inspection is very slow.
     */
    fun self(): ALog {
        if (isLoggable) {
            THREAD_TAG.set(null)
        }
        return this
    }

    // =============================================================================================
    // Slow methods which automatically generate TAG from stack trace (or tag()/self()).
    // =============================================================================================

    /** If valid log level, print msg with any previously set tag. */
    fun msg(msgStr: String) {
        if (isLoggable) {
            println(findTag(), msgStr)
        }
    }

    /** If valid log level, print msg with Throwable and any previously set tag. */
    fun msg(msgStr: String, tr: Throwable?) {
        if (isLoggable) {
            println(findTag(), msgStr + "\n" + Log.getStackTraceString(tr))
        }
    }

    /** If valid log level, format message and print. */
    fun fmt(fmt: String, vararg args: Any?) {
        if (isLoggable) {
            println(findTag(), String.format(fmt, *args))
        }
    }

    /** If valid log level, concatenate args with [separator]. */
    fun cat(separator: String, vararg args: Any?) {
        if (isLoggable) {
            println(findTag(), join(separator, 0, args, null))
        }
    }

    /** If valid log level, log Throwable message and stacktrace. */
    fun tr(tr: Throwable) {
        if (isLoggable) {
            println(findTag(), "${tr.localizedMessage}\n" + Log.getStackTraceString(tr))
        }
    }

    /**
     * Log process + device memory with message. Runs a GC first so the Java heap number reflects
     * live objects, which makes a slow leak visible across samples instead of hidden by garbage.
     *
     * Fields (KB unless noted): pss=total PSS, java/native/graphics/code/stack=PSS summary,
     * heap=Java heap used/max, natAlloc=native heap allocated, threads, fds=open file descriptors,
     * sysAvail/sysTotal (MB)=device memory, sysLow=device is below its low-memory threshold.
     */
    fun memory(tagObj: Any?, context: Context, vararg args: Any?) {
        if (isLoggable) {
            println(tagStr(tagObj), join("", 0, args, null) + " " + memoryString(context))
        }
    }

    /** Get previously set tag or generate a tag by inspecting the stacktrace. */
    fun findTag(): String = THREAD_TAG.get() ?: makeTag()

    // =============================================================================================
    // Utility methods.
    // =============================================================================================

    /** Print level, tag and message to output target (and the file copy, see [fileCopyLevel]). */
    private fun println(tag: String, msg: String) {
        val printer = mOut.outPrn
        try {
            val fullTag = if (tag.startsWith(TAG_PREFIX)) tag else TAG_PREFIX + tag
            if (filePrinter || mLevel >= minLevel) {
                // Logcat tags are limited to 23 characters. If tag is too long, only show
                // prefix in Tag field and present remainder in message field.
                if (fullTag.length <= printer.maxTagLen()) {
                    printer.println(mLevel, fullTag, msg)
                } else {
                    printer.println(mLevel, TAG_PREFIX, "$tag: $msg")
                }
            }

            val fileWriter = ALogFileWriter.Default
            if (!filePrinter && mLevel >= fileCopyLevel && printer !== fileWriter && fileWriter.isOpen) {
                fileWriter.println(mLevel, fullTag, msg)
            }

            val context = contextRef?.get()
            if (context != null && mLevel >= ERROR && Looper.getMainLooper().thread === Thread.currentThread()) {
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        } catch (ex: IllegalArgumentException) {
            printer.println(mLevel, TAG_PREFIX, ex.message ?: ex.toString())
        }
    }

    companion object {
        /** Log levels. */
        const val VERBOSE = Log.VERBOSE
        const val DEBUG = Log.DEBUG
        const val INFO = Log.INFO
        const val WARN = Log.WARN
        const val ERROR = Log.ERROR
        const val ASSERT = Log.ASSERT
        const val NOLOGGING = Log.ASSERT + 1

        /** Global minimum priority level for the system levels (v..a) to log, defaults to WARN. */
        @JvmField
        var minLevel = WARN

        /** Minimum priority level for the file levels (fv..fa), defaults to WARN. */
        @JvmField
        var fileMinLevel = WARN

        /**
         * System levels (v..a) at or above this are also copied to [ALogFileWriter.Default] (once it
         * is open), independent of [minLevel], so warnings and errors survive in the file even when
         * logcat output is off. Defaults to [NOLOGGING] (no copy).
         */
        @JvmField
        var fileCopyLevel = NOLOGGING

        /**
         * Prefix added to every tag, set it to an abbreviation of the app, ex "HomeWx".
         * Pass it as the tag argument to log with just the prefix: ALog.d.msg(ALog.TAG_PREFIX, "...").
         */
        @JvmField
        var TAG_PREFIX = "ALOG_"

        /** Optional context, if set a Toast message appears when ERROR occurs on the main thread. */
        @JvmField
        var contextRef: WeakReference<Context>? = null

        private val THREAD_TAG = ThreadLocal<String?>()

        // Helper to make Log tag from stack, provide class and line number.
        private val NAME: String = ALog::class.java.name

        /**
         * Set [minLevel] for the build type, then let the `log.tag.<TAG_PREFIX>` system property
         * override it, so a release build can get full logging back without a rebuild:
         * ```
         *   adb shell setprop log.tag.HomeWx VERBOSE   # or DEBUG, INFO, WARN, ERROR, ASSERT, SUPPRESS
         *   adb shell setprop log.tag.HomeWx ""        # back to the build default
         * ```
         * Call after setting [TAG_PREFIX]; call again to pick up a changed property. Reads the
         * property with getprop (Log.isLoggable can't tell an unset property from INFO).
         *
         * @param debugBuild true = default to VERBOSE, false = default to ERROR.
         * @return the [minLevel] now in effect.
         */
        @JvmStatic
        fun setLevelsFromProperty(debugBuild: Boolean): Int {
            val default = if (debugBuild) VERBOSE else ERROR
            minLevel = propertyLevel(readLogProperty()) ?: default
            return minLevel
        }

        /** Level for a log.tag property value (first letter V D I W E A S), null if unset/unknown. */
        @JvmStatic
        fun propertyLevel(value: String?): Int? = when (value?.trim()?.uppercase()?.firstOrNull()) {
            'V' -> VERBOSE
            'D' -> DEBUG
            'I' -> INFO
            'W' -> WARN
            'E' -> ERROR
            'A' -> ASSERT
            'S' -> NOLOGGING  // SUPPRESS
            else -> null
        }

        private fun readLogProperty(): String? = try {
            val proc = Runtime.getRuntime().exec(arrayOf("/system/bin/getprop", "log.tag.$TAG_PREFIX"))
            proc.inputStream.bufferedReader().use { it.readLine() }.also { proc.waitFor() }
        } catch (ex: Exception) {
            null
        }

        /** Generate object ID @uniqueHashCode:className, ex @12345:com.foo.Foo */
        @JvmStatic
        fun id(obj: Any): String =
            "@" + Integer.toHexString(System.identityHashCode(obj)) + ":" + obj.javaClass.name

        /** Tag from [obj] plus thread, ex "Foo@12345#Tmain" or "MyTag#T42". */
        @JvmStatic
        @Suppress("DEPRECATION")  // Thread.threadId() needs API 36
        fun tagStr(obj: Any?): String {
            val str = tagId(obj)
            return if (Looper.getMainLooper().thread === Thread.currentThread()) {
                "$str#Tmain"
            } else {
                "$str#T${Thread.currentThread().id}"
            }
        }

        /** String tags are used as is, objects become SimpleClassName@hash. */
        @JvmStatic
        fun tagId(obj: Any?): String = when (obj) {
            null -> "(null)"
            is String -> obj
            else -> obj.javaClass.simpleName + "@" + Integer.toHexString(System.identityHashCode(obj))
        }

        /**
         * Returns a string containing the tokens joined by delimiters.
         * Similar to TextUtils.join with custom support for stringizing Throwable and [Fmt].
         */
        @JvmStatic
        fun join(delimiter: CharSequence, startIdx: Int, tokens: Array<out Any?>, sbIn: StringBuilder?): String {
            val sb = sbIn ?: StringBuilder()
            var idx = startIdx
            while (idx < tokens.size) {
                val token = tokens[idx]
                if (idx != 0) {
                    sb.append(delimiter)
                }
                idx++
                when (token) {
                    is Throwable -> {
                        sb.append("Exception Msg=").append(token.localizedMessage)
                        token.cause?.let { sb.append(" Cause=").append(it) }
                    }
                    is Fmt -> {
                        token.append(delimiter, idx, tokens, sb)  // format all remaining tokens.
                        break
                    }
                    else -> sb.append(token)
                }
            }
            return sb.toString()
        }

        /** [join] the args; if the last one is a Throwable, append its stack trace like android.util.Log. */
        @JvmStatic
        fun joinWithStack(args: Array<out Any?>): String {
            val last = args.lastOrNull()
            return if (last is Throwable) {
                join("", 0, args, null) + "\n" + Log.getStackTraceString(last)
            } else {
                join("", 0, args, null)
            }
        }

        /** Log exception and throw it. */
        @JvmStatic
        fun throwIt(tag: Any?, ex: Throwable): Nothing {
            e.tagMsg(tag, getMsgStack(ex))
            throw ex
        }

        /** Throwable message and stack trace, or the current stack trace if [tr] is null. */
        @JvmStatic
        fun getMsgStack(tr: Throwable?): String {
            val t = tr ?: Exception("")
            return "${t.localizedMessage}\n" + Log.getStackTraceString(t)
        }

        /** Process and device memory summary, see [memory]. Safe to call from any thread. */
        @JvmStatic
        fun memoryString(context: Context): String {
            Runtime.getRuntime().gc()
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            val rt = Runtime.getRuntime()
            val heapUsedKb = (rt.totalMemory() - rt.freeMemory()) / 1024
            val heapMaxKb = rt.maxMemory() / 1024
            val sys = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(sys)
            val mb = 1024L * 1024L
            return "Memory pss=" + info.totalPss +
                " java=" + info.getMemoryStat("summary.java-heap") +
                " native=" + info.getMemoryStat("summary.native-heap") +
                " graphics=" + info.getMemoryStat("summary.graphics") +
                " code=" + info.getMemoryStat("summary.code") +
                " stack=" + info.getMemoryStat("summary.stack") +
                " heap=" + heapUsedKb + "/" + heapMaxKb +
                " natAlloc=" + Debug.getNativeHeapAllocatedSize() / 1024 +
                " threads=" + threadCount() +
                " fds=" + (File("/proc/self/fd").list()?.size ?: -1) +
                " sysAvail=" + sys.availMem / mb + "MB" +
                " sysTotal=" + sys.totalMem / mb + "MB" +
                " sysThreshold=" + sys.threshold / mb + "MB" +
                " sysLow=" + sys.lowMemory +
                " netRcv=" + TrafficStats.getUidRxBytes(Process.myUid())
        }

        /** Thread count from /proc (includes native threads), falls back to Java's estimate. */
        private fun threadCount(): Int = try {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("Threads:") }?.substringAfter(':')?.trim()?.toInt()
            } ?: Thread.activeCount()
        } catch (ex: Exception) {
            Thread.activeCount()
        }

        /** Make a Log tag by locating the first stack frame outside ALog, "filename:lineNumber". */
        private fun makeTag(): String {
            val ste = Thread.currentThread().stackTrace
            var idx = 0
            while (idx < ste.size) {
                var elem = ste[idx]
                if (elem.methodName == "makeTag" && elem.className.startsWith(NAME)) {
                    while (++idx < ste.size) {
                        elem = ste[idx]
                        if (!elem.className.startsWith(NAME)) {
                            break
                        }
                    }
                    return "${elem.fileName}:${elem.lineNumber}"
                }
                idx++
            }
            return ""
        }

        /**
         * Make a Log tag by locating class calling ALog, then backup until found entry with
         * [containsClass], "filename:lineNumber".
         */
        @JvmStatic
        fun makeTag(containsClass: String): String {
            val ste = Thread.currentThread().stackTrace
            var idx = 0
            while (idx < ste.size) {
                var elem = ste[idx]
                if (elem.methodName == "makeTag" && elem.className.startsWith(NAME)) {
                    idx++  // skip caller
                    while (++idx < ste.size) {
                        elem = ste[idx]
                        if (elem.className.contains(containsClass)) {
                            break
                        }
                    }
                    return "${elem.fileName}:${elem.lineNumber}"
                }
                idx++
            }
            return ""
        }
    }
}
