// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import com.landenlabs.all_log.alog.ALog
import org.osmdroid.tileprovider.modules.IFilesystemCache
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.ITileSource
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "TileCache"

/**
 * osmdroid's SQLite tile cache with write-ahead logging (WAL) turned on. osmdroid keeps a single
 * static database for every tile provider (base map, radar, reference, prefetch) and opens it in
 * the default rollback-journal mode, where Android gives it one connection: every disk read waits
 * behind every write, and each tile save is its own fsync'd commit. With WAL, reads run alongside
 * the single writer and commits are cheaper. The mode is a property of the shared static handle,
 * so enabling it through any one instance covers every provider, including the MapView's own.
 */
class WalSqlTileWriter : SqlTileWriter() {
    init {
        enableWal()
    }

    private fun enableWal() {
        if (walEnabled) return
        synchronized(walLock) {
            if (walEnabled) return
            val database = db ?: return
            walEnabled = try {
                database.enableWriteAheadLogging().also { ALog.i.msg(TAG, "WAL enabled=", it, " on ", database.path) }
            } catch (e: IllegalStateException) {
                // Thrown if a transaction (e.g. osmdroid's startup cache trim) is in progress;
                // left false so the next WalSqlTileWriter instance retries.
                ALog.w.msg(TAG, "WAL not enabled yet, will retry", e)
                false
            }
        }
    }

    companion object {
        private val walLock = Any()
        @Volatile private var walEnabled = false
    }
}

/** Running totals for [TimingTileWriter] - count, total and worst time - reported and reset by
 *  [report]. Save time includes waiting for the shared SQLite connection, so it shows contention. */
class TileTimingStats {
    private val saves = AtomicLong()
    private val saveNanos = AtomicLong()
    private val saveMaxNanos = AtomicLong()
    private val downloads = AtomicLong()
    private val downloadNanos = AtomicLong()
    private val downloadMaxNanos = AtomicLong()

    fun recordSave(nanos: Long) = record(saves, saveNanos, saveMaxNanos, nanos)

    /** [nanos] is the whole TileDownloader.downloadTile call (network + save). */
    fun recordDownload(nanos: Long) = record(downloads, downloadNanos, downloadMaxNanos, nanos)

    private fun record(count: AtomicLong, total: AtomicLong, max: AtomicLong, nanos: Long) {
        count.incrementAndGet()
        total.addAndGet(nanos)
        max.accumulateAndGet(nanos) { a, b -> maxOf(a, b) }
    }

    /** Logs everything recorded since the last report, then resets. */
    fun report(label: String, wallMillis: Long? = null) {
        val saveCount = saves.getAndSet(0)
        val saveTotal = saveNanos.getAndSet(0)
        val saveMax = saveMaxNanos.getAndSet(0)
        val dlCount = downloads.getAndSet(0)
        val dlTotal = downloadNanos.getAndSet(0)
        val dlMax = downloadMaxNanos.getAndSet(0)
        if (saveCount == 0L && dlCount == 0L) return
        fun ms(n: Long) = n / 1_000_000
        val avgSave = if (saveCount > 0) ms(saveTotal / saveCount) else 0
        val avgDl = if (dlCount > 0) ms(dlTotal / dlCount) else 0
        ALog.i.msg(TAG, label, ": ", (wallMillis?.let { "wall=${it}ms " } ?: ""), "downloadTile n=", dlCount, " avg=",
            avgDl, "ms max=", ms(dlMax), "ms | save n=", saveCount, " avg=", avgSave, "ms max=", ms(saveMax),
            "ms total=", ms(saveTotal), "ms | network~avg=", (avgDl - avgSave).coerceAtLeast(0), "ms")
    }
}

/**
 * Passes everything through to [delegate], timing [saveFile]. osmdroid's downloader calls
 * saveFile once per downloaded tile, so this splits "download" time into network vs. cache-write
 * (including the wait for the SQLite lock). Disk *reads* for drawing don't come through here:
 * osmdroid's SQL cache provider reads the shared database directly.
 */
class TimingTileWriter(private val delegate: IFilesystemCache, private val stats: TileTimingStats) : IFilesystemCache by delegate {
    override fun saveFile(pTileSourceInfo: ITileSource, pMapTileIndex: Long, pStream: InputStream, pExpirationTime: Long?): Boolean {
        val start = System.nanoTime()
        try {
            return delegate.saveFile(pTileSourceInfo, pMapTileIndex, pStream, pExpirationTime)
        } finally {
            stats.recordSave(System.nanoTime() - start)
        }
    }
}
