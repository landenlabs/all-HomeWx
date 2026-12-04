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
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileWriter
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

/**
 * Custom Log output which saves to a log file. Lines are queued and written by a background thread;
 * [flushSync] drains the queue on the calling thread (used by [ALogCrashHandler] before the process dies).
 *
 * When the file exceeds its size limit it is gzipped to `<name>.gz` (replacing the previous archive)
 * and a new empty file is started, so at most limit + one compressed archive is kept.
 *
 * Default location is the app-specific external directory, which adb can pull without root:
 * ```
 *   /sdcard/Android/data/<package>/files/logs/<package>.filelog.txt
 * ```
 *
 * @author Dennis Lang
 */
@Suppress("unused", "MemberVisibilityCanBePrivate")
class ALogFileWriter : ALogOut.LogPrinter {

    private var msgFmt = "%s/%c %s - %s"  // timestamp, level, tag, message
    private var logDir: File? = null
    private var logFileName = FILENAME
    private var fileSizeLimit = DEFAULT_FILE_SIZE_LIMIT
    private var logFile: File? = null
    private var writer: BufferedWriter? = null
    private var writerThread: Thread? = null
    private val writeQueue = ArrayBlockingQueue<String>(QUEUE_SIZE)
    private val droppedCount = AtomicInteger(0)
    private val lock = Any()

    /**
     * Set row format for four fields: date-time string, severity char, tag string, message string.
     * Examples: "%s/%c %s - %s", "%s,%c,%s,%s", "%1$s,%4$s"
     */
    fun setFormat(fmt: String) {
        msgFmt = fmt
    }

    /** Set log file directory, must be called before [open]. */
    fun setDir(dir: File) {
        logDir = dir
    }

    fun setDir(dirPath: String) {
        logDir = File(dirPath)
    }

    /** Open `<package>.filelog.txt` with the default 10 MB size limit. */
    override fun open(context: Context) {
        open(context.packageName + "." + FILENAME, DEFAULT_FILE_SIZE_LIMIT)
    }

    /**
     * Open log file (append) with maximum file size.
     * When logging exceeds maximum size it is archived and a new file opened. Only one archive kept.
     */
    fun open(fileName: String, sizeLimit: Long) {
        synchronized(lock) {
            closeLocked()
            fileSizeLimit = sizeLimit
            val dir = logDir ?: throw IllegalStateException("ALogFileWriter.setDir() not called")
            if (!dir.exists() && !dir.mkdirs()) {
                Log.e(TAG, "mkdirs failed on $dir")
            }
            val file = File(dir, fileName)
            logFile = file
            logFileName = file.name
            try {
                checkFileSizeLocked()
                writer = BufferedWriter(FileWriter(file, true))
            } catch (ex: IOException) {
                Log.e(TAG, "open failed on $file", ex)
            }
        }
    }

    /** Current log file, flushed so readers see everything written so far. */
    fun getFile(): File? {
        synchronized(lock) {
            try {
                writer?.flush()
            } catch (ignore: IOException) {
            }
            return logFile
        }
    }

    /** Previous (gzipped) log file, may not exist. */
    fun getArchiveFile(): File? = logFile?.let { File(it.parentFile, it.name + ".gz") }

    val isOpen: Boolean get() = writer != null

    /** Close current log file. Subsequent logging is discarded until re-opened. */
    fun close() {
        synchronized(lock) { closeLocked() }
    }

    /** Close and delete file. Log file is not re-opened, so subsequent logging is discarded. */
    fun delete() {
        synchronized(lock) {
            closeLocked()
            logFile?.let { deleteFile(it) }
        }
    }

    /** Clear current logging by deleting the current file, then re-open an empty file. */
    fun clear() {
        synchronized(lock) {
            closeLocked()
            logFile?.let {
                deleteFile(it)
                open(logFileName, fileSizeLimit)
            }
        }
    }

    /** Queue log level, tag and message for the writer thread. Never blocks the caller. */
    override fun println(priority: Int, tag: String, msg: String) {
        if (writer == null) return
        initWriterThread()
        if (!writeQueue.offer(formatMsg(priority, tag, msg))) {
            droppedCount.incrementAndGet()
        }
    }

    /**
     * Write [lines] plus anything still queued, on the calling thread, and flush to disk.
     * For use when the process is about to die (uncaught exception) and the writer thread
     * may never get to run again.
     */
    fun flushSync(priority: Int, tag: String, vararg lines: String) {
        synchronized(lock) {
            val pending = ArrayList<String>()
            writeQueue.drainTo(pending)
            for (line in pending) writeLocked(line)
            for (line in lines) writeLocked(formatMsg(priority, tag, line))
        }
    }

    override fun maxTagLen(): Int = ALogOut.LogPrinter.MAX_TAG_LEN

    // ---------------------------------------------------------------------------------------------

    /** Start worker thread to complete file i/o. */
    private fun initWriterThread() {
        if (writerThread != null) return
        synchronized(lock) {
            if (writerThread != null) return
            writerThread = Thread({
                try {
                    while (!Thread.currentThread().isInterrupted) {
                        val msg = writeQueue.take()
                        synchronized(lock) { writeLocked(msg) }
                    }
                } catch (ignore: InterruptedException) {
                }
            }, "ALogFileWriter").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun writeLocked(msg: String) {
        val out = writer ?: return
        try {
            val dropped = droppedCount.getAndSet(0)
            if (dropped > 0) {
                out.write(formatMsg(ALog.WARN, TAG, "$dropped log lines dropped, queue full"))
            }
            out.write(msg)
            out.flush()
            if (checkFileSizeLocked()) {
                out.close()
                writer = BufferedWriter(FileWriter(logFile, true))
            }
        } catch (ex: IOException) {
            Log.e(TAG, "write failed", ex)
        }
    }

    private fun closeLocked() {
        try {
            writer?.close()
        } catch (ignore: IOException) {
        }
        writer = null
    }

    private fun formatMsg(level: Int, tag: String, msg: String): String =
        String.format(msgFmt, timeStamp(), LEVELS[level and 7], tag, msg) + "\n"

    /**
     * If file size has been exceeded, gzip it to `.gz` (replacing the old archive) and truncate it.
     * @return True if current file was archived and a new empty file created.
     */
    private fun checkFileSizeLocked(): Boolean {
        val file = logFile ?: return false
        if (file.length() <= fileSizeLimit) return false
        try {
            val archive = File(file.parentFile, file.name + ".gz")
            GZIPOutputStream(FileOutputStream(archive)).use { gz ->
                FileInputStream(file).use { it.copyTo(gz) }
            }
        } catch (ex: IOException) {
            Log.e(TAG, "archive failed on $file", ex)
        }
        // Truncate, even if archiving failed, so the file can't grow without bound.
        FileOutputStream(file, false).close()
        return true
    }

    companion object {
        private const val TAG = "ALogFileWriter"
        private const val FILENAME = "filelog.txt"
        private const val DEFAULT_FILE_SIZE_LIMIT = 10L * 1024 * 1024
        private const val QUEUE_SIZE = 500
        private val LEVELS = charArrayOf('0', '1', 'V', 'D', 'I', 'W', 'E', 'A')

        // SimpleDateFormat is not thread safe and lines are formatted on the caller's thread.
        private val dateFmt = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        }

        private fun timeStamp(): String = dateFmt.get()!!.format(Date())

        @JvmField
        val Default = ALogFileWriter()

        /**
         * Open [Default] in [dir], defaults to the app's external files `logs` directory
         * (pullable with adb), or internal files `logs` if external storage is unavailable.
         */
        @JvmStatic
        @JvmOverloads
        fun init(context: Context, dir: File = defaultDir(context)): Boolean {
            return try {
                Default.setDir(dir)
                Default.open(context)
                Default.isOpen
            } catch (ex: Exception) {
                Log.e(TAG, "init failed", ex)
                false
            }
        }

        @JvmStatic
        fun defaultDir(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "logs")

        @JvmStatic
        fun deleteFile(file: File?) {
            try {
                if (file != null && file.exists() && !file.delete()) {
                    Log.e(TAG, "delete failed on $file")
                }
            } catch (ex: Exception) {
                Log.e(TAG, "delete failed on $file", ex)
            }
        }
    }
}
