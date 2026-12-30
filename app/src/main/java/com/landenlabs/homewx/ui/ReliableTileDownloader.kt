// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.SystemClock
import com.landenlabs.all_log.alog.ALog
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.CantContinueException
import org.osmdroid.tileprovider.modules.IFilesystemCache
import org.osmdroid.tileprovider.modules.INetworkAvailablityCheck
import org.osmdroid.tileprovider.modules.MapTileDownloader
import org.osmdroid.tileprovider.modules.TileDownloader
import org.osmdroid.tileprovider.tilesource.BitmapTileSourceBase
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.thread

private const val TAG = "TileDownload"
private const val CONNECT_TIMEOUT_MS = 10_000
private const val READ_TIMEOUT_MS = 15_000
/** Pause before each retry; its size is the number of retries. */
private val RETRY_DELAYS_MS = longArrayOf(300L, 1_000L)
/** Failures are logged at most this often, with a count, so an outage doesn't flood the log. */
private const val FAILURE_LOG_INTERVAL_MS = 5_000L

/** True for statuses worth another try: the server (or a proxy) was busy, not "no such tile". */
internal fun isRetryableTileStatus(code: Int): Boolean = code == 408 || code == 429 || code in 500..599

/**
 * Replaces osmdroid's tile download, which has no connect/read timeout (a stalled connection holds
 * one of the few download threads forever), never retries, and disconnects after each tile so every
 * tile pays for a new TLS handshake. This one times out, retries brief failures, keeps connections
 * alive, and only caches data that decodes as an image. Blocking; runs on tile/IO threads.
 */
class ReliableTileDownloader : TileDownloader() {
    private val failures = AtomicInteger()
    private val lastFailureLog = AtomicLong(-FAILURE_LOG_INTERVAL_MS)
    private val active = ConcurrentHashMap<HttpURLConnection, String>()
    /** Only downloads for this source are wanted; null (the default) accepts any. */
    @Volatile private var wantedSource: String? = null

    /** Abandons downloads for every source but [name]. osmdroid tracks requests by tile position
     *  alone, so a slow one left over from the previous layer blocks that position in the new one. */
    fun switchTo(name: String) {
        wantedSource = name
        val stale = active.filterValues { it != name }.keys
        // Closing a TLS socket writes to it, which isn't allowed on the main thread.
        if (stale.isNotEmpty()) thread(name = "tile-cancel") { stale.forEach { runCatching { it.disconnect() } } }
    }

    private fun isWanted(source: ITileSource): Boolean = wantedSource.let { it == null || it == source.name() }

    override fun downloadTile(
        pMapTileIndex: Long, redirectCount: Int, targetUrl: String?,
        pFilesystemCache: IFilesystemCache?, pTileSource: OnlineTileSourceBase
    ): Drawable? {
        if (targetUrl.isNullOrEmpty()) return null
        for (attempt in 0..RETRY_DELAYS_MS.size) {
            if (attempt > 0) {
                try {
                    Thread.sleep(RETRY_DELAYS_MS[attempt - 1])
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
            if (!isWanted(pTileSource)) return null
            var openConn: HttpURLConnection? = null
            try {
                val conn = URL(targetUrl).openConnection() as HttpURLConnection
                openConn = conn
                active[conn] = pTileSource.name()
                conn.connectTimeout = CONNECT_TIMEOUT_MS
                conn.readTimeout = READ_TIMEOUT_MS
                // The shared HttpResponseCache can be closed under us; tiles have their own cache.
                conn.useCaches = false
                val config = Configuration.getInstance()
                conn.setRequestProperty(config.userAgentHttpHeader, config.userAgentValue)
                config.additionalHttpRequestProperties.forEach { (k, v) -> conn.setRequestProperty(k, v) }

                val code = conn.responseCode
                // Reading to the end and closing (not disconnecting) returns the connection to the pool.
                val body = (if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
                if (code == 200 && body != null) {
                    val drawable = pTileSource.getDrawable(ByteArrayInputStream(body))
                    if (drawable != null) {
                        val expires = pTileSource.tileSourcePolicy.computeExpirationTime(conn, System.currentTimeMillis())
                        pFilesystemCache?.saveFile(pTileSource, pMapTileIndex, ByteArrayInputStream(body), expires)
                        return drawable
                    }
                    logFailure(targetUrl, "undecodable ${conn.contentType} ${body.size}B")
                } else {
                    logFailure(targetUrl, "HTTP $code")
                    if (!isRetryableTileStatus(code)) return null
                }
            } catch (e: BitmapTileSourceBase.LowMemoryException) {
                throw CantContinueException(e)
            } catch (e: SSLHandshakeException) {
                logFailure(targetUrl, e.toString())
                return null // a rejected certificate won't be accepted a second later
            } catch (e: IOException) {
                if (!isWanted(pTileSource)) return null // cancelled by switchTo
                logFailure(targetUrl, e.toString())
            } catch (e: RuntimeException) {
                if (isWanted(pTileSource)) logFailure(targetUrl, e.toString())
                return null
            } finally {
                openConn?.let(active::remove)
            }
        }
        return null
    }

    private fun logFailure(url: String, reason: String) {
        val count = failures.incrementAndGet()
        val now = SystemClock.elapsedRealtime()
        val last = lastFailureLog.get()
        if (now - last >= FAILURE_LOG_INTERVAL_MS && lastFailureLog.compareAndSet(last, now)) {
            failures.addAndGet(-count)
            ALog.w.msg(TAG, count, " failed tile request(s) since last report, latest: ", url, " -> ", reason)
        }
    }
}

/** osmdroid's standard provider chain, downloading through a [ReliableTileDownloader]. */
class ReliableTileProvider(context: Context, source: ITileSource, writer: IFilesystemCache) :
    MapTileProviderBasic(context, source, writer) {
    // Assigned while the superclass constructor runs, so it must not have an initializer.
    private lateinit var downloader: ReliableTileDownloader

    override fun createDownloaderProvider(
        aNetworkAvailablityCheck: INetworkAvailablityCheck?, pTileSource: ITileSource?
    ): MapTileDownloader = MapTileDownloader(pTileSource, tileWriter, aNetworkAvailablityCheck).apply {
        downloader = ReliableTileDownloader()
        setTileDownloader(downloader)
    }

    override fun setTileSource(aTileSource: ITileSource) {
        super.setTileSource(aTileSource)
        if (::downloader.isInitialized) downloader.switchTo(aTileSource.name())
    }
}
