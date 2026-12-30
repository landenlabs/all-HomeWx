// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Rect
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.withStarted
import com.landenlabs.all_log.alog.ALog
import com.landenlabs.homewx.R
import com.landenlabs.homewx.databinding.PanelRadarBinding
import com.landenlabs.homewx.settings.AppSettings
import com.landenlabs.homewx.settings.IdleSubPanelKeys
import com.landenlabs.homewx.state.AppState
import com.landenlabs.homewx.weather.HomeLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.CantContinueException
import org.osmdroid.tileprovider.modules.IFilesystemCache
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.tileprovider.util.SimpleInvalidationHandler
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.util.RectL
import org.osmdroid.util.TileSystem
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.TilesOverlay
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

private const val HOME_ZOOM = 7.0

// While the tab is showing, the live layer is reloaded on this period - the same cadence as IEM's
// 5-minute NEXRAD composites and the tiles' max-age=300.
private const val AUTO_REFRESH_MS = 5 * 60 * 1000L
/** How long the layer picker stays up after it's shown or last touched before fading out. */
private const val LAYER_PICKER_VISIBLE_MS = 5_000L
private const val LAYER_PICKER_FADE_IN_MS = 150L
private const val LAYER_PICKER_FADE_OUT_MS = 600L
// The live IEM tiles are written to osmdroid's disk cache with this much shaved off the server's
// max-age. Without it, tiles that finished downloading a few seconds after one refresh would
// still be "fresh" when the next refresh fires exactly 5 minutes later, so they'd be reused from
// disk and the radar would only really update every other tick (10 minutes).
private const val LIVE_TILE_EARLY_EXPIRY_MS = 60 * 1000L
// Bottom of the house path in ic_home_marker (y=21 of 24), so the doorstep sits on the point.
private const val HOME_MARKER_ANCHOR_Y = 21f / 24f
private const val LIVE_TILE_URL = "https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/nexrad-n0q-900913/"

// IEM's "Q2" radar-based rainfall estimate, summed over the last 72 hours (inches). A rolling
// total, not a series of time steps, so it has no history frames and no animation. Same host and
// {z}/{x}/{y} order as the NEXRAD layer above; the server sends max-age=300, so osmdroid's disk
// cache expires it on its own like the live radar tiles.
private const val RAIN_72H_TILE_URL = "https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/q2-p72h-900913/"
private const val RAIN_72H_MAX_ZOOM = 10 // data is ~1 km; deeper zooms would only be upscaled

// NOAA WPC quantitative precipitation forecast, cumulative over the next 72 hours (days 1-3).
// An ArcGIS MapServer with no pre-rendered tiles, so [WpcQpfTileSource] asks it to render each
// tile on demand via /export. Layer 9 is "QPF 72 Hour Day 1-3" in that service.
private const val WPC_QPF_EXPORT_URL = "https://mapservices.weather.noaa.gov/vector/rest/services/precip/wpc_qpf/MapServer/export"
private const val WPC_QPF_72H_LAYER = 9
private const val WPC_QPF_MAX_ZOOM = 10
private const val WEB_MERCATOR_WORLD_METERS = 40075016.685578488

// NOAA NDFD forecast sustained 10 m wind speed (CONUS), a free no-key WMS rendered per tile like
// the QPF layer. The layer's "vtit" dimension picks the valid time (yyyy-MM-ddTHH:00 UTC, hourly
// for the first ~2.5 days); without it the server returns its oldest valid time, not the current
// one. Grid is ~2.5 km, so deeper zooms would only be upscaled. The server sends max-age=300.
private const val NDFD_WMS_URL = "https://digital.weather.gov/ndfd/wms"
private const val NDFD_WIND_LAYER = "ndfd.conus.windspd"
private const val NDFD_WIND_MAX_ZOOM = 9
// The wind field is opaque everywhere it has data, so let some of the base map show through.
private const val WIND_ALPHA = 0.8f

// IEM's time-indexed national composite layer, distinct from the live-only layer above -
// each 5-minute UTC mark back to 2011 is addressable as ridge::USCOMP-N0Q-<yyyyMMddHHmm>.
private const val HISTORY_TILE_URL_PREFIX = "https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/ridge::USCOMP-N0Q-"
private const val ANIMATION_HISTORY_MINUTES = 120
private const val RADAR_STEP_MINUTES = 5
// Minimum time each frame stays on screen. A frame can stay longer if the hidden buffer is
// still loading the next one (see playFrames' per-pass log).
private const val ANIMATION_FRAME_DELAY_MS = 200L

// NASA GIBS GOES-East satellite imagery (free, no API key), served as WMTS tiles. Frames are
// every 10 minutes and appear ~15-20 minutes after their valid time, so history frames end
// SATELLITE_LATENCY_MINUTES back from now rather than at the current mark (those tiles don't
// exist yet). GeoColor is true-color visible by day and IR-based at night; Band 13 is clean IR.
// GIBS orders the URL path {z}/{y}/{x}, unlike osmdroid's default {z}/{x}/{y}.
private const val GIBS_BASE_URL = "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/"
private const val SATELLITE_STEP_MINUTES = 10
// Measured 2026-10-14: GIBS GeoColor frames lag ~50-60 min, IR ~30 min; newer timestamps 404.
private const val SATELLITE_LATENCY_MINUTES = 60
// 2026-12-07: GeoColor also skips frames (e.g. 19:50Z missing while 20:00Z/20:10Z exist), so the
// frames come from GIBS's DescribeDomains time list instead - see RadarPanel.loadGibsTimes.
private const val GIBS_TIMES_WINDOW_MINUTES = 6 * 60
private const val GIBS_TIMES_MAX_AGE_MS = 5 * 60_000L

/** GIBS's available frame times for one layer, oldest first, and when they were fetched
 *  ([SystemClock.elapsedRealtime]). */
private class GibsTimes(val fetchedAt: Long, val times: List<Date>)

// Satellite imagery is fully opaque, so it's drawn at partial alpha to leave the base map's
// roads/borders/labels visible through it. Radar is already transparent where there's no echo.
private const val INFRARED_ALPHA = 0.6f
// TEMP: clouds left fully opaque while retesting; restore a partial value (was 0.6f) later.
private const val CLOUDS_ALPHA = 1f

// osmdroid's in-memory tile cache is cleared on every tileSource swap and is keyed only by
// (z,x,y) - not by source - so it can never hold more than one frame's tiles at a time. Without
// pre-warming, each 400ms frame flip races the network/disk to fill the viewport from scratch,
// which is why most frames render blank. Prefetching every frame's visible tiles into osmdroid's
// disk cache first means playback only has to read from disk, which comfortably fits the budget.
private const val PREFETCH_CONCURRENCY = 16
private const val PREFETCH_PROGRESS_STEP = 20
private const val TAG = "RadarPanel"

// Playback starts as soon as this many frames (downloaded newest first) are cached; the older
// frames join the loop as their downloads finish, instead of waiting ~12 s for all 25.
private const val MIN_FRAMES_TO_START = 3
// How long a frame may take to load into the hidden buffer before it's shown anyway - e.g. a
// tile the server doesn't have never "arrives", and the loop mustn't stall on it.
private const val FRAME_LOAD_TIMEOUT_MS = 2_000L
private const val FRAME_LOAD_POLL_MS = 25L
// The same wait for a frame already known to have tiles the server wouldn't deliver.
private const val PARTIAL_FRAME_LOAD_TIMEOUT_MS = 300L
// A frame is left out of the loop when more than 1/this of its tiles couldn't be downloaded.
private const val MAX_MISSING_TILE_FRACTION = 4

// Esri "Dark Gray Canvas" (no API key; attribution: Esri, HERE, Garmin, (c) OpenStreetMap contributors).
// CARTO's dark tiles now return an "API KEY REQUIRED" watermark. The base has no labels or
// boundaries - those come from a separate transparent reference layer drawn above the radar.
private const val ESRI_CANVAS_URL = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/"
private const val ESRI_MAX_ZOOM = 16
private val DARK_BASE_TILE_SOURCE = EsriTileSource("ESRI-DarkGrayBase", "World_Dark_Gray_Base", ".jpg")
private val DARK_REFERENCE_TILE_SOURCE = EsriTileSource("ESRI-DarkGrayReference", "World_Dark_Gray_Reference", ".png")

/** Esri ArcGIS REST tile source; like GIBS it orders the URL path {z}/{y}/{x}. */
private class EsriTileSource(name: String, private val service: String, ext: String) :
    OnlineTileSourceBase(name, 0, ESRI_MAX_ZOOM, 256, ext, arrayOf(ESRI_CANVAS_URL)) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        "$baseUrl$service/MapServer/tile/${MapTileIndex.getZoom(pMapTileIndex)}/" +
            "${MapTileIndex.getY(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}"
}

/** Expires cached tiles [LIVE_TILE_EARLY_EXPIRY_MS] before the server says to (never before
 *  now), so each auto-refresh finds the previous tick's tiles stale and re-downloads them. */
private class EarlyExpiryTilePolicy : TileSourcePolicy() {
    override fun computeExpirationTime(pHttpExpiresHeader: String?, pHttpCacheControlHeader: String?, pNow: Long): Long =
        maxOf(pNow, super.computeExpirationTime(pHttpExpiresHeader, pHttpCacheControlHeader, pNow) - LIVE_TILE_EARLY_EXPIRY_MS)
}

/** Ignores the server's cache headers and keeps every tile for [lifetimeMs]. GIBS sends
 *  "Expires: 1970" + "max-age=0, no-store", so with the default policy every tile lands already
 *  expired; osmdroid re-requests expired tiles on each redraw and each download triggers a redraw,
 *  so the visible tiles loop forever (~30 downloads/s seen 2026-12-07) and the rest of the
 *  viewport never loads. A GIBS frame for a fixed timestamp never changes, so a long life is safe. */
private class FixedLifetimeTilePolicy(private val lifetimeMs: Long) : TileSourcePolicy() {
    override fun computeExpirationTime(pHttpExpiresHeader: String?, pHttpCacheControlHeader: String?, pNow: Long): Long =
        pNow + lifetimeMs
}

private const val GIBS_TILE_LIFETIME_MS = 24 * 60 * 60_000L
// A past radar composite never changes either. IEM sends max-age=300 for all of them, which made
// every loop pass re-download the frames it was showing.
private const val HISTORY_TILE_LIFETIME_MS = 24 * 60 * 60_000L
// WPC and NDFD sources are named by the hour, so a tile is good for as long as its name is in use.
private const val HOURLY_TILE_LIFETIME_MS = 60 * 60_000L

// After a live-frame load or a pan/zoom, the tiles in view are checked once after the first delay
// and then re-fetched after each later one until none are missing or stale. osmdroid alone won't
// do this: a failed tile is only retried on a redraw, and not within 5 s (UrlBackoff).
private val TILE_REPAIR_DELAYS_MS = longArrayOf(1_500L, 2_500L, 5_000L, 10_000L, 20_000L, 40_000L)
private const val TILE_REPAIR_CONCURRENCY = 4
private const val MAP_MOVE_SETTLE_MS = 500L
// IEM's max-age (5 min) less the early expiry: a live tile was downloaded this long before it expires.
private const val LIVE_TILE_LIFETIME_MS = 5 * 60 * 1000L - LIVE_TILE_EARLY_EXPIRY_MS

/** Tiles in view that aren't usable for [source]; [oldest] is when the most out-of-date stale one
 *  was downloaded, or null if they are all absent. */
private class TileGap(val source: OnlineTileSourceBase, val isOverlay: Boolean, val tiles: List<Long>, val oldest: Long?)

/** Which tile layer the radar tab overlays on the base map. [maxZoom] is the deepest zoom level
 *  the server actually has tiles for - deeper map zooms are scaled up from it by osmdroid. */
private enum class RadarLayer(val maxZoom: Int, val stepMinutes: Int, val gibsLayer: String?, val gibsMatrixSet: String?) {
    RADAR(18, RADAR_STEP_MINUTES, null, null),
    CLOUDS(7, SATELLITE_STEP_MINUTES, "GOES-East_ABI_GeoColor", "GoogleMapsCompatible_Level7"),
    INFRARED(6, SATELLITE_STEP_MINUTES, "GOES-East_ABI_Band13_Clean_Infrared", "GoogleMapsCompatible_Level6"),

    /** 72-hour rainfall total; [stepMinutes] is unused since it is never animated. */
    RAIN_72H(RAIN_72H_MAX_ZOOM, RADAR_STEP_MINUTES, null, null),

    /** Forecast 72-hour rainfall total; same no-animation treatment as [RAIN_72H]. */
    RAIN_FORECAST_72H(WPC_QPF_MAX_ZOOM, RADAR_STEP_MINUTES, null, null),

    /** NDFD forecast wind speed for the current hour; not animated (yet) - see [NdfdWindTileSource]. */
    WIND(NDFD_WIND_MAX_ZOOM, RADAR_STEP_MINUTES, null, null);

    val isSatellite: Boolean get() = gibsLayer != null
    val isAnimatable: Boolean get() = this != RAIN_72H && this != RAIN_FORECAST_72H && this != WIND

    /** Opaque wherever it has data, so the country/state borders are drawn over it. */
    val needsBorders: Boolean get() = isSatellite || this == WIND
}

/** Web Mercator bounding box of an osmdroid tile, as "minX,minY,maxX,maxY" meters. */
private fun webMercatorBbox(pMapTileIndex: Long): String {
    val tileMeters = WEB_MERCATOR_WORLD_METERS / (1 shl MapTileIndex.getZoom(pMapTileIndex))
    val minX = -WEB_MERCATOR_WORLD_METERS / 2 + MapTileIndex.getX(pMapTileIndex) * tileMeters
    val maxY = WEB_MERCATOR_WORLD_METERS / 2 - MapTileIndex.getY(pMapTileIndex) * tileMeters
    return "$minX,${maxY - tileMeters},${minX + tileMeters},$maxY"
}

/** WPC QPF rendered per tile: converts the tile's z/x/y to its Web Mercator bounding box and
 *  requests that box from the MapServer's export endpoint as a transparent 256px PNG. [name] must
 *  be unique per fetch window - osmdroid's disk cache is keyed by source name, and this server
 *  sends max-age=0 - so [liveTileSource] stamps it with the current hour. */
private class WpcQpfTileSource(name: String) :
    OnlineTileSourceBase(name, 0, WPC_QPF_MAX_ZOOM, 256, ".png", arrayOf(WPC_QPF_EXPORT_URL), null,
        FixedLifetimeTilePolicy(HOURLY_TILE_LIFETIME_MS)) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        "$baseUrl?bbox=${webMercatorBbox(pMapTileIndex)}" +
            "&bboxSR=3857&imageSR=3857&size=256,256&format=png32&transparent=true" +
            "&layers=show:$WPC_QPF_72H_LAYER&f=image"
}

/** NDFD wind speed rendered per tile through WMS GetMap for valid time [validTime]
 *  (yyyy-MM-ddTHH:00, UTC). [name] must be unique per valid time - osmdroid's disk cache is
 *  keyed by source name - so [liveTileSource] stamps it with the hour. */
private class NdfdWindTileSource(name: String, private val validTime: String) :
    OnlineTileSourceBase(name, 0, NDFD_WIND_MAX_ZOOM, 256, ".png", arrayOf(NDFD_WMS_URL), null,
        FixedLifetimeTilePolicy(HOURLY_TILE_LIFETIME_MS)) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        "$baseUrl?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=$NDFD_WIND_LAYER&STYLES=" +
            "&CRS=EPSG:3857&BBOX=${webMercatorBbox(pMapTileIndex)}&WIDTH=256&HEIGHT=256" +
            "&FORMAT=image/png&TRANSPARENT=true&VTIT=$validTime"
}

/** GIBS WMTS tile source for one [RadarLayer] at one [timeStamp] (ISO-8601 UTC, or "default"
 *  for the newest frame). [name] must be unique per frame - osmdroid's disk cache is keyed by
 *  source name, not URL. */
private class GibsTileSource(name: String, layer: RadarLayer, private val timeStamp: String) :
    OnlineTileSourceBase(name, 0, layer.maxZoom, 256, ".png", arrayOf(GIBS_BASE_URL), null,
        FixedLifetimeTilePolicy(GIBS_TILE_LIFETIME_MS)) {
    private val gibsLayer = layer.gibsLayer!!
    private val matrixSet = layer.gibsMatrixSet!!

    override fun getTileURLString(pMapTileIndex: Long): String {
        val url = "$baseUrl$gibsLayer/default/$timeStamp/$matrixSet/" +
            "${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}.png"
        // Log.d(TAG, "GibsTileSource.getTileURLString: $url")
        return url
    }
}

/** NEXRAD composite reflectivity tiles (free, no API key) from the Iowa Environmental Mesonet,
 *  or GOES satellite cloud imagery from NASA GIBS (see [RadarLayer]), drawn as an overlay on
 *  top of the standard OpenStreetMap base layer. Inflates itself into
 *  [container]. Tiles are cached to disk by osmdroid with a short expiry, so [refresh] just
 *  needs to invalidate the map to pick up whatever the server currently has. The play button
 *  loops through the last 2 hours of 5-minute composite frames; [stopAnimation] returns to the
 *  live layer and is called from outside whenever the Radar tab is no longer visible. While the
 *  tab is visible and the activity is started, the live layer reloads every [AUTO_REFRESH_MS].
 *  A house marker shows home: the device's own fix when it is within +/- 5 miles, otherwise the
 *  Settings zip centroid ([HomeLocation]). */
class RadarPanel(
    container: ViewGroup,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val lifecycle: Lifecycle,
) {

    private val context = container.context
    private var centeredOn: com.landenlabs.homewx.weather.GeoLocation = HomeLocation.DEFAULT

    // Must run before [binding] is inflated: inflating creates the MapView, whose built-in
    // base-map tile provider sizes its download/filesystem thread pools from Configuration at
    // construction and never re-reads it. Kotlin runs initializers in declaration order.
    init {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName
            // Raise these from osmdroid's defaults (2 download threads, 8 filesystem threads) for
            // the base map and every TilesOverlay provider, and so the animation prefetch can
            // actually saturate PREFETCH_CONCURRENCY.
            tileDownloadThreads = 8
            tileDownloadMaxQueueSize = 100
            tileFileSystemThreads = 16
            tileFileSystemMaxQueueSize = 100
            // Logs every tile request and cache miss (tag "OsmDroid"): thousands of lines a second
            // during playback. ReliableTileDownloader already logs failures, so leave these off.
            isDebugMode = false
            isDebugMapTileDownloader = false
            // Must stay off: besides logging, TilesOverlay draws each tile's top/left edge and
            // z/x/y index onto the map when this is set.
            isDebugTileProviders = false
        }
        // Resolve the cache dir with a Context first, as MapView's constructor does. Without a
        // Context osmdroid's base path is null, it caches "/tiles" as the tile cache for the rest
        // of the process, and the SQLite cache (shared by every layer) can never open.
        Configuration.getInstance().getOsmdroidTileCache(context)
        // Switch osmdroid's shared SQLite tile cache to WAL before the MapView (and its base-map
        // provider) starts using it - see [WalSqlTileWriter].
        WalSqlTileWriter()
    }

    private val binding = PanelRadarBinding.inflate(LayoutInflater.from(context), container, false)
    val root: View get() = binding.root

    private val updatedAtFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    /** Data that failed to update may be from another day, so this one includes it. */
    private val staleAtFormat = SimpleDateFormat("EEE h:mm a", Locale.getDefault())
    private val frameTimestampFormat = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    private val ndfdHourFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:00", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    private val gibsTimeFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    private val radarTileProvider: MapTileProviderBasic
    private val tileDownloader = ReliableTileDownloader()
    /** Save/download timings for the radar and reference providers plus the prefetches; logged
     *  (tag "TileCache") and reset at the end of each prefetch and on each auto-refresh tick. */
    private val tileTiming = TileTimingStats()
    private var animationJob: Job? = null
    private var overzoomJob: Job? = null
    private var autoRefreshJob: Job? = null
    private var gibsTimesJob: Job? = null
    private var tileRepairJob: Job? = null
    private val gibsTimes = HashMap<RadarLayer, GibsTimes>()
    private var layer = RadarLayer.RADAR
    private val radarOverlay: TilesOverlay
    /** Animation back buffer, the same kind of layer as [radarTileProvider]/[radarOverlay] and
     *  drawn in the same z position. During playback the two alternate: the next frame loads into
     *  whichever one is hidden while the other keeps showing the current frame, and they swap
     *  only once it has fully loaded - see [startAnimation]. Disabled (and its cache empty)
     *  whenever no animation is playing. Two providers are needed because osmdroid's memory tile
     *  cache is keyed by z/x/y only and cleared on every tileSource swap, so one provider can
     *  never hold two frames at once. */
    private val frameTileProvider: MapTileProviderBasic
    private val frameOverlay: TilesOverlay
    /** Animation prefetch progress (0-100) while it is still downloading, else null. */
    private var prefetchPercent: Int? = null
    /** True once [playFrames] has shown its first frame, until [stopAnimation]. */
    private var playbackRunning = false
    /** During playback, the overlay on screen and the one the next frame loads into. */
    private var shownBuffer: Pair<TilesOverlay, MapTileProviderBasic>
    private var hiddenBuffer: Pair<TilesOverlay, MapTileProviderBasic>
    private val referenceTileProvider: MapTileProviderBasic
    private val referenceOverlay: TilesOverlay
    private val bordersOverlay = BordersOverlay(container.resources.displayMetrics.density).apply { isEnabled = false }
    private val homeMarker = Marker(binding.radarMapView).apply {
        icon = ContextCompat.getDrawable(context, R.drawable.ic_home_marker)
        setAnchor(Marker.ANCHOR_CENTER, HOME_MARKER_ANCHOR_Y)
        setInfoWindow(null)
        // Swallow taps so they neither open a (missing) info window nor recenter the map.
        setOnMarkerClickListener { _, _ -> true }
    }

    init {
        radarTileProvider = ReliableTileProvider(context, liveTileSource(), TimingTileWriter(WalSqlTileWriter(), tileTiming))
        // Unlike the MapView's own built-in tile provider (which MapView wires to a
        // SimpleInvalidationHandler itself), a standalone MapTileProviderBasic like this one has
        // no handler by default - every asynchronous tile load completes with nowhere to report
        // to, so the view never redraws to show it. Without this, tiles that finish loading after
        // the initial (empty-cache) draw pass sit in memory unseen until some unrelated redraw
        // (e.g. panning) happens to reveal them.
        radarTileProvider.tileRequestCompleteHandlers.add(SimpleInvalidationHandler(binding.radarMapView))
        radarOverlay = TilesOverlay(radarTileProvider, context).apply {
            loadingBackgroundColor = Color.TRANSPARENT
            loadingLineColor = Color.TRANSPARENT
        }

        frameTileProvider = ReliableTileProvider(context, liveTileSource(), TimingTileWriter(WalSqlTileWriter(), tileTiming))
        // Same reason as radarTileProvider: needed if a frame is shown before all its tiles
        // landed (FRAME_LOAD_TIMEOUT_MS) so the late ones still get drawn.
        frameTileProvider.tileRequestCompleteHandlers.add(SimpleInvalidationHandler(binding.radarMapView))
        frameOverlay = TilesOverlay(frameTileProvider, context).apply {
            loadingBackgroundColor = Color.TRANSPARENT
            loadingLineColor = Color.TRANSPARENT
            isEnabled = false
        }

        shownBuffer = radarOverlay to radarTileProvider
        hiddenBuffer = frameOverlay to frameTileProvider

        referenceTileProvider = ReliableTileProvider(context, DARK_REFERENCE_TILE_SOURCE, TimingTileWriter(WalSqlTileWriter(), tileTiming))
        referenceTileProvider.tileRequestCompleteHandlers.add(SimpleInvalidationHandler(binding.radarMapView))
        referenceOverlay = TilesOverlay(referenceTileProvider, context).apply {
            loadingBackgroundColor = Color.TRANSPARENT
            loadingLineColor = Color.TRANSPARENT
            isEnabled = AppSettings.isDarkMapTheme(context)
        }

        binding.radarMapView.apply {
            // Replaces the MapView's built-in provider so the base map gets the same timeouts/retries.
            setTileProvider(ReliableTileProvider(context, baseTileSource(), TimingTileWriter(WalSqlTileWriter(), tileTiming)))
            addMapListener(DelayedMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean { scheduleTileRepair(); return false }
                override fun onZoom(event: ZoomEvent?): Boolean { scheduleTileRepair(); return false }
            }, MAP_MOVE_SETTLE_MS))
            setMultiTouchControls(true)
            overlays.add(radarOverlay)
            overlays.add(frameOverlay)
            // Dark-theme labels/boundaries, above the radar/satellite so they stay readable.
            overlays.add(referenceOverlay)
            // Above the satellite tiles so borders stay visible; only enabled for those layers.
            overlays.add(bordersOverlay)
            // Last, so the home pin draws on top of every tile layer.
            overlays.add(homeMarker)
            controller.setZoom(HOME_ZOOM)
            centeredOn = HomeLocation.current(context)
            controller.setCenter(GeoPoint(centeredOn.latitude, centeredOn.longitude))
        }
        homeMarker.position = GeoPoint(centeredOn.latitude, centeredOn.longitude)

        binding.radarLayerGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = when (checkedId) {
                R.id.radarLayerClouds -> RadarLayer.CLOUDS
                R.id.radarLayerInfrared -> RadarLayer.INFRARED
                R.id.radarLayerRain72 -> RadarLayer.RAIN_72H
                R.id.radarLayerRainForecast72 -> RadarLayer.RAIN_FORECAST_72H
                R.id.radarLayerWind -> RadarLayer.WIND
                else -> RadarLayer.RADAR
            }
            if (selected == layer) return@setOnCheckedChangeListener
            // Also stops a running animation: its frames were built for the old layer.
            stopAnimation()
            layer = selected
            // Only the opaque satellite imagery and wind field need the borders drawn over them; radar
            // and the rainfall totals are transparent where there's no data, so the base map shows through.
            bordersOverlay.isEnabled = layer.needsBorders
            applyPrecipLegend()
            applyPlayButtonState()
            applyLayerAlpha()
            showLiveFrame()
            ALog.i.msg(TAG, "layer switched to ", layer, ": zoom=", binding.radarMapView.zoomLevelDouble,
                " overlayEnabled=", radarOverlay.isEnabled, " overlays=",
                binding.radarMapView.overlays.size, " providerSource=",
                radarTileProvider.tileSource.name(), " alpha=", layerAlpha())
            if (layer.isSatellite) probeLiveTile()
        }

        lifecycleScope.launch {
            withContext(Dispatchers.IO) { bordersOverlay.load(context) }
            binding.radarMapView.invalidate()
        }

        // Any touch anywhere in the panel - tap, pan or pinch on the map, the zoom buttons, the
        // picker itself - brings the faded picker + legend back and restarts the fade-out
        // countdown. Every event (including each MOVE of a drag) restarts it, so it only fades
        // once the user has been idle for LAYER_PICKER_VISIBLE_MS.
        binding.root.onAnyTouch = { showLayerPicker() }

        applyPrecipLegend()
        applyPlayButtonState()
        binding.radarPlayButton.setOnClickListener {
            if (animationJob == null) startAnimation() else stopAnimation()
        }

        // Base map + radar tiles are both network-dependent, and osmdroid doesn't surface a
        // per-tile failure callback we can hook cleanly - the network's own reachable flag
        // (already tracked in HomeWxMonitorService) is a simpler, reliable proxy for "this map
        // has nothing new to show right now" than trying to infer it from tile load failures.
        lifecycleScope.launch {
            AppState.uiState.map { it.networkReachable }.distinctUntilChanged().collect { reachable ->
                binding.radarNoDataText.visibility = if (reachable) View.GONE else View.VISIBLE
            }
        }

        container.addView(root)
    }

    /** Diagnostic: fetches one live tile for the current layer straight over HTTP, bypassing
     *  osmdroid, and logs status / content type / size / whether it decodes as a bitmap. Tells us
     *  whether "invisible" means the server/URL is bad or osmdroid isn't drawing what it got. */
    private fun probeLiveTile() {
        val source = liveTileSource() as? GibsTileSource ?: return
        val zoom = Math.round(binding.radarMapView.zoomLevelDouble).toInt().coerceAtMost(layer.maxZoom)
        val tile = visibleTileIndices().firstOrNull() ?: return
        val url = source.getTileURLString(tile)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                // The shared HttpResponseCache can be closed under us ("cache is closed").
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", context.packageName)
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val code = conn.responseCode
                val bytes =(if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
                val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                ALog.i.msg(TAG, "probeLiveTile: ", url, " -> HTTP ", code, " type=", conn.contentType, " bytes=",
                    bytes?.size, " decoded=", bmp?.width, "x", bmp?.height, " zoom=", zoom)
            } catch (e: Exception) {
                ALog.e.msg(TAG, "probeLiveTile: ", url, " failed", e)
            }
        }
    }

    private fun baseTileSource() =
        if (AppSettings.isDarkMapTheme(context)) DARK_BASE_TILE_SOURCE else TileSourceFactory.MAPNIK

    /** Swaps the base map if the Settings theme changed since it was last applied. */
    private fun applyMapTheme() {
        referenceOverlay.isEnabled = AppSettings.isDarkMapTheme(context)
        val wanted = baseTileSource()
        if (binding.radarMapView.tileProvider.tileSource.name() == wanted.name()) return
        ALog.i.msg(TAG, "applyMapTheme: base map -> ", wanted.name())
        binding.radarMapView.setTileSource(wanted)
    }

    private fun layerAlpha(): Float = when (layer) {
        RadarLayer.RADAR -> 1f
        RadarLayer.CLOUDS -> CLOUDS_ALPHA
        RadarLayer.INFRARED -> INFRARED_ALPHA
        RadarLayer.RAIN_72H, RadarLayer.RAIN_FORECAST_72H -> 1f
        RadarLayer.WIND -> WIND_ALPHA
    }

    /** The rainfall totals and the wind forecast are single images with no frames to step through
     *  (yet), so their play button is dimmed and inert; every other layer animates as before. */
    private fun applyPlayButtonState() {
        binding.radarPlayButton.isEnabled = layer.isAnimatable
        binding.radarPlayButton.alpha = if (layer.isAnimatable) 1f else 0.3f
    }

    /** Shows the color bar for the two rainfall-total layers and the wind layer (each in its own
     *  server's palette) and hides it for radar/satellite. It lives in [PanelRadarBinding.radarTopOverlay] with the
     *  picker, so it fades out and back in along with it. */
    private fun applyPrecipLegend() {
        val legend = when (layer) {
            RadarLayer.RAIN_72H -> PrecipLegend.RAIN_72H
            RadarLayer.RAIN_FORECAST_72H -> PrecipLegend.RAIN_FORECAST_72H
            RadarLayer.WIND -> PrecipLegend.WIND
            else -> null
        }
        binding.radarPrecipLegend.legend = legend
        binding.radarPrecipLegend.visibility = if (legend == null) View.GONE else View.VISIBLE
    }

    private fun applyLayerAlpha() {
        val filter = if (layerAlpha() >= 1f) null
            else ColorMatrixColorFilter(ColorMatrix().apply { setScale(1f, 1f, 1f, layerAlpha()) })
        radarOverlay.setColorFilter(filter)
        frameOverlay.setColorFilter(filter)
    }

    /** Faded as one: the layer picker plus the rainfall legend above it. */
    private val topOverlay: View get() = binding.radarTopOverlay

    /** True from [showLayerPicker] until the fade-out starts. */
    private var layerPickerShowing = false

    private val fadeOutLayerPicker = Runnable {
        layerPickerShowing = false
        topOverlay.animate()
            .alpha(0f)
            .setDuration(LAYER_PICKER_FADE_OUT_MS)
            // INVISIBLE (not just transparent) so touches up there fall through to the map
            // instead of hitting the hidden radio buttons.
            .withEndAction { topOverlay.visibility = View.INVISIBLE }
            .start()
    }

    /** Fades the layer picker and legend in (if they had faded out) and restarts the
     *  [LAYER_PICKER_VISIBLE_MS] countdown. Called when the map tab is opened and on every touch
     *  event inside the panel. */
    fun showLayerPicker() {
        val picker = topOverlay
        // Called for every touch event (each MOVE of a drag included), so only (re)start the
        // fade-in when it isn't already up or on its way up - restarting it every few ms would
        // keep resetting the interpolator and stall it near transparent.
        if (!layerPickerShowing) {
            layerPickerShowing = true
            // Cancelling also drops a pending fade-out's end action, so it can't re-hide the picker.
            picker.animate().cancel()
            picker.visibility = View.VISIBLE
            picker.animate().alpha(1f).setDuration(LAYER_PICKER_FADE_IN_MS).start()
        }
        scheduleLayerPickerFade()
    }

    private fun scheduleLayerPickerFade() {
        val picker = topOverlay
        picker.removeCallbacks(fadeOutLayerPicker)
        picker.postDelayed(fadeOutLayerPicker, LAYER_PICKER_VISIBLE_MS)
    }

    /** Picks the layer named by an [IdleSubPanelKeys] Map key (default: radar) through the same
     *  radio group a tap would use, so animation stop, alpha and borders all follow. */
    fun selectLayer(key: String) {
        binding.radarLayerGroup.check(
            when (key) {
                IdleSubPanelKeys.MAP_CLOUDS -> R.id.radarLayerClouds
                IdleSubPanelKeys.MAP_IR -> R.id.radarLayerInfrared
                IdleSubPanelKeys.MAP_RAIN_PAST -> R.id.radarLayerRain72
                IdleSubPanelKeys.MAP_RAIN_FORECAST -> R.id.radarLayerRainForecast72
                IdleSubPanelKeys.MAP_WIND -> R.id.radarLayerWind
                else -> R.id.radarLayerRadar
            }
        )
    }

    /** Clears the cached radar tiles and redraws, so reopening this tab shows the latest sweep.
     *  Also re-run by the [AUTO_REFRESH_MS] timer while the tab stays visible. */
    fun refresh() {
        // Home location changed in Settings - move the map there (otherwise leave the user's pan alone).
        val home = HomeLocation.current(context)
        if (home != centeredOn) {
            centeredOn = home
            binding.radarMapView.controller.setCenter(GeoPoint(home.latitude, home.longitude))
        }
        applyMapTheme()
        // A running loop refreshes itself, and loading the live layer into one of its two buffers
        // would flash the wrong frame.
        if (animationJob == null) showLiveFrame()
        updateHomeMarker()
    }

    /** Re-arms the one-shot auto-refresh. Called after every live-frame load, so the next reload
     *  is always [AUTO_REFRESH_MS] after the last one however it was triggered (tab switch, layer
     *  switch, end of animation). The job just ends - no reload, nothing re-armed - if the tab is
     *  hidden or an animation is playing when it fires; the next [refresh]/[stopAnimation] re-arms
     *  it. While the activity is stopped it waits, then reloads as soon as it is started again. */
    private fun scheduleAutoRefresh() {
        autoRefreshJob?.cancel()
        autoRefreshJob = lifecycleScope.launch {
            delay(AUTO_REFRESH_MS)
            lifecycle.withStarted {}
            autoRefreshJob = null
            if (root.isShown && animationJob == null) {
                ALog.i.msg(TAG, "auto-refresh: reloading layer=", layer)
                tileTiming.report("live loads since last report")
                refresh()
            }
        }
    }

    /** Puts the house marker on the Settings zip centroid - the same point the weather data is
     *  fetched for (the app holds no location permission). */
    private fun updateHomeMarker() {
        val home = HomeLocation.current(context)
        homeMarker.position = GeoPoint(home.latitude, home.longitude)
        binding.radarMapView.invalidate()
    }

    /** Stops any running animation and drops back to the live tile source. Safe to call even
     *  when nothing is playing, so callers can invoke it unconditionally on tab switch. */
    fun stopAnimation() {
        if (animationJob == null) return
        animationJob?.cancel()
        animationJob = null
        prefetchPercent = null
        playbackRunning = false
        binding.radarPlayButton.setImageResource(R.drawable.ic_play)
        binding.radarPlayButton.contentDescription = context.getString(R.string.radar_play_animation)
        shownBuffer = radarOverlay to radarTileProvider
        hiddenBuffer = frameOverlay to frameTileProvider
        // The live layer always lives in radarOverlay; drop the back buffer and its frame.
        radarOverlay.isEnabled = true
        frameOverlay.isEnabled = false
        frameTileProvider.clearTileCache()
        showLiveFrame()
    }

    /** Plays the loop until [stopAnimation], rebuilding the frame list every [AUTO_REFRESH_MS] so a
     *  loop left running keeps up with the current time. Frames already on disk aren't fetched again. */
    private fun startAnimation() {
        if (!layer.isAnimatable) return
        tileRepairJob?.cancel()
        // Switch the button right away: downloading the first frames can take a few seconds.
        binding.radarPlayButton.setImageResource(R.drawable.ic_pause)
        binding.radarPlayButton.contentDescription = context.getString(R.string.radar_pause_animation)
        animationJob = lifecycleScope.launch {
            while (playLatestFrames()) Unit
            ALog.w.msg(TAG, "startAnimation: no playable frames - back to the live layer")
            Toast.makeText(context, R.string.radar_loop_failed, Toast.LENGTH_LONG).show()
            stopAnimation()
        }
    }

    /** Downloads and plays the current set of frames until they are due for a refresh. Returns
     *  false if none could be downloaded. */
    private suspend fun playLatestFrames(): Boolean {
        if (layer.isSatellite) loadGibsTimes(layer)
        val frameTimes = buildFrameTimestamps()
        ALog.i.msg(TAG, "playLatestFrames: ", frameTimes.size, " frames, oldest=", frameTimes.first(), " newest=",
            frameTimes.last())
        // Main-thread only: which frames are in the disk cache and can be played, and how many of
        // each one's tiles could not be downloaded.
        val cached = BooleanArray(frameTimes.size)
        val missing = IntArray(frameTimes.size)
        var cachedCount = 0
        return coroutineScope {
            val prefetch = launch {
                prefetchFrames(frameTimes) { frame, missingTiles, tileCount ->
                    missing[frame] = missingTiles
                    if (missingTiles * MAX_MISSING_TILE_FRACTION <= tileCount) {
                        cached[frame] = true
                        cachedCount++
                    }
                }
            }
            val startAfter = minOf(MIN_FRAMES_TO_START, frameTimes.size)
            while (cachedCount < startAfter && prefetch.isActive) delay(FRAME_LOAD_POLL_MS)
            if (cachedCount == 0) return@coroutineScope false
            playFrames(frameTimes, cached, missing)
            true
        }
    }

    /** Loops over the cached frames in time order (skipping ones still downloading),
     *  double-buffered so a frame never flashes blank: the next frame loads into the hidden
     *  overlay while the current one stays on screen, then the two swap. Returns at the end of the
     *  first pass after [AUTO_REFRESH_MS], leaving the last frame on screen. */
    private suspend fun playFrames(frameTimes: List<Date>, cached: BooleanArray, missing: IntArray) {
        val refreshAt = SystemClock.uptimeMillis() + AUTO_REFRESH_MS
        var index = -1
        var lastSwap = 0L
        var passStart = SystemClock.uptimeMillis()
        var passFrames = 0
        var passLoadMs = 0L
        while (true) {
            val next = nextCachedFrame(cached, index)
            if (next <= index) {
                // Wrapped around: one full pass through the loop.
                val elapsed = SystemClock.uptimeMillis() - passStart
                ALog.i.msg(TAG, "playFrames: pass of ", passFrames, " frames in ", elapsed, "ms (",
                    elapsed / passFrames.coerceAtLeast(1), "ms/frame, load avg ",
                    passLoadMs / passFrames.coerceAtLeast(1), "ms, target ",
                    ANIMATION_FRAME_DELAY_MS, "ms)")
                if (prefetchPercent == null && SystemClock.uptimeMillis() >= refreshAt) return
                passStart = SystemClock.uptimeMillis()
                passFrames = 0
                passLoadMs = 0L
            }
            index = next
            val time = frameTimes[index]
            val loadStart = SystemClock.uptimeMillis()
            loadFrameInto(hiddenBuffer.first, hiddenBuffer.second, historyTileSource(time),
                if (missing[index] > 0) PARTIAL_FRAME_LOAD_TIMEOUT_MS else FRAME_LOAD_TIMEOUT_MS)
            passLoadMs += SystemClock.uptimeMillis() - loadStart
            passFrames++
            val wait = ANIMATION_FRAME_DELAY_MS - (SystemClock.uptimeMillis() - lastSwap)
            if (wait > 0) delay(wait)
            hiddenBuffer.first.isEnabled = true
            shownBuffer.first.isEnabled = false
            binding.radarMapView.invalidate()
            lastSwap = SystemClock.uptimeMillis()
            if (!playbackRunning) ALog.i.msg(TAG, "playFrames: first frame on screen, prefetch at ",
                prefetchPercent ?: 100, "%")
            playbackRunning = true
            // Log.d(TAG, "playFrames: showing ${frameTimestampFormat.format(time)}")
            binding.radarUpdatedText.text = prefetchPercent?.let {
                context.getString(R.string.radar_frame_loading, updatedAtFormat.format(time), it)
            } ?: updatedAtFormat.format(time)
            shownBuffer = hiddenBuffer.also { hiddenBuffer = shownBuffer }
        }
    }

    /** The next cached frame after [after], wrapping around; at least one is always cached. */
    private fun nextCachedFrame(cached: BooleanArray, after: Int): Int {
        for (step in 1..cached.size) {
            val i = (after + step).mod(cached.size)
            if (cached[i]) return i
        }
        error("no cached frame")
    }

    /** Points the hidden [overlay]'s [provider] at [source] and has it load every tile in view
     *  into its memory cache without drawing anything: TilesOverlay.drawTiles with a null canvas
     *  only requests tiles (osmdroid's own "download, don't display" path), and
     *  protectDisplayedTilesForCache stops them being evicted before they're shown. Returns
     *  once every tile is in memory, or after [timeoutMs] with whatever arrived. */
    private suspend fun loadFrameInto(overlay: TilesOverlay, provider: MapTileProviderBasic, source: OnlineTileSourceBase,
                                      timeoutMs: Long): Boolean {
        provider.tileSource = source
        provider.clearTileCache()
        val viewPort = RectL()
        val start = SystemClock.uptimeMillis()
        while (true) {
            val projection = binding.radarMapView.projection
            projection.getMercatorViewPort(viewPort)
            overlay.protectDisplayedTilesForCache(null, projection)
            overlay.drawTiles(null, projection, projection.zoomLevel, viewPort)
            val states = overlay.tileStates
            if (states.notFound == 0) return true
            if (SystemClock.uptimeMillis() - start >= timeoutMs) {
                ALog.w.msg(TAG, "loadFrameInto: ", source.name(), " still missing ", states.notFound, "/", states.total,
                    " tiles after ", timeoutMs, "ms - showing it anyway")
                return false
            }
            delay(FRAME_LOAD_POLL_MS)
        }
    }

    /** Downloads every frame's visible tiles into osmdroid's on-disk cache before playback starts.
     *  Without this, each frame flip during [startAnimation]'s loop has to fetch its tiles from
     *  the network from scratch - osmdroid's in-memory tile cache is cleared on every tileSource
     *  swap and can only ever hold one frame's worth of tiles - so most frames rendered blank.
     *  Tiles already on disk are skipped. [onFrameDone] runs on the main thread. */
    private suspend fun prefetchFrames(
        frameTimes: List<Date>, onFrameDone: (frame: Int, missingTiles: Int, tileCount: Int) -> Unit
    ) {
        val tileIndices = visibleTileIndices()
        if (tileIndices.isEmpty()) {
            ALog.w.msg(TAG, "prefetchFrames: no visible tile indices for current viewport/zoom - skipping prefetch")
            frameTimes.indices.forEach { onFrameDone(it, 0, 0) }
            return
        }
        val writer = radarTileProvider.tileWriter
        val semaphore = Semaphore(PREFETCH_CONCURRENCY)
        val total = frameTimes.size * tileIndices.size
        val completed = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val reused = AtomicInteger(0)
        val missing = frameTimes.map { AtomicInteger(0) }
        val sampleSource = historyTileSource(frameTimes.last())
        ALog.i.msg(TAG, "prefetchFrames: fetching ", total, " tiles (", frameTimes.size, " frames x ", tileIndices.size,
            " tiles), sample url=", sampleSource.getTileURLString(tileIndices.first()))
        if (!playbackRunning) binding.radarUpdatedText.text = context.getString(R.string.radar_loading_animation)
        prefetchPercent = 0
        // Tiles still to download per frame; a frame becomes playable when its count hits 0.
        val remaining = frameTimes.map { AtomicInteger(tileIndices.size) }
        tileTiming.report("before prefetchFrames (live/background loads)")
        val prefetchStart = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            // Newest first, so playback can start on the latest frames within a second or two.
            // The semaphore is fair (FIFO), so frames finish roughly in this order.
            frameTimes.indices.reversed().flatMap { frame ->
                val source = historyTileSource(frameTimes[frame])
                tileIndices.map { tileIndex ->
                    async {
                        semaphore.withPermit {
                            if (isTileFresh(writer, source, tileIndex)) {
                                reused.incrementAndGet()
                            } else if (!downloadTile(tileIndex, writer, source)) {
                                failed.incrementAndGet()
                                missing[frame].incrementAndGet()
                            }
                        }
                        val done = completed.incrementAndGet()
                        val frameDone = remaining[frame].decrementAndGet() == 0
                        if (frameDone || done == total || done % PREFETCH_PROGRESS_STEP == 0) {
                            withContext(Dispatchers.Main) {
                                if (frameDone) onFrameDone(frame, missing[frame].get(), tileIndices.size)
                                prefetchPercent = done * 100 / total
                                // Once playback is running, playFrames shows the % beside the frame time.
                                if (!playbackRunning) {
                                    binding.radarUpdatedText.text = context.getString(
                                        R.string.radar_loading_animation_progress, done * 100 / total
                                    )
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        prefetchPercent = null
        ALog.i.msg(TAG, "prefetchFrames: done, ", total - failed.get(), "/", total, " tiles cached (", reused.get(),
            " already on disk), ", failed.get(), " failed")
        tileTiming.report("prefetchFrames $total tiles x$PREFETCH_CONCURRENCY", System.currentTimeMillis() - prefetchStart)
    }

    /** Tile indices (z/x/y, encoded) that osmdroid's TilesOverlay will draw for the current
     *  viewport, computed exactly the way its TileLooper does (mercator viewport ->
     *  TileSystem.getTileFromMercator at the map zoom), so a prefetch covers the drawn tiles with
     *  no padding. For layers whose [RadarLayer.maxZoom] is below the map zoom it returns the
     *  maxZoom parents of those tiles instead - the overlay scales those up. */
    private fun visibleTileIndices(maxZoom: Int = layer.maxZoom): List<Long> {
        val projection = binding.radarMapView.projection
        val viewPort = projection.getMercatorViewPort(RectL())
        val mapZoom = projection.zoomLevel
        val drawRect = Rect()
        TileSystem.getTileFromMercator(viewPort, TileSystem.getTileSize(mapZoom), drawRect)
        val drawZoom = TileSystem.getInputTileZoomLevel(mapZoom)
        val zoom = drawZoom.coerceAtMost(maxZoom)
        val shift = drawZoom - zoom
        val tileUpperBound = 1 shl zoom
        val tiles = LinkedHashSet<Long>()
        for (x in drawRect.left..drawRect.right) {
            for (y in drawRect.top..drawRect.bottom) {
                // Arithmetic shift floors negative (wrapped) indices too.
                val zx = x shr shift
                val zy = y shr shift
                if (zy < 0 || zy >= tileUpperBound) continue
                tiles.add(MapTileIndex.getTileIndex(zoom, zx.mod(tileUpperBound), zy))
            }
        }
        return tiles.toList()
    }

    /** Every [RadarLayer.stepMinutes] UTC mark over the last 2 hours, oldest first. For the
     *  satellite layers this is the frames GIBS actually has (see [loadGibsTimes]) - its lag
     *  varies and it skips frames, so a guessed time can 404 every tile. Falls back to marks
     *  ending [SATELLITE_LATENCY_MINUTES] back if that list hasn't been fetched. */
    private fun buildFrameTimestamps(): List<Date> {
        if (layer.isSatellite) {
            val available = gibsTimes[layer]?.times
            if (!available.isNullOrEmpty()) {
                val oldest = available.last().time - ANIMATION_HISTORY_MINUTES * 60_000L
                return available.filter { it.time >= oldest }
            }
            ALog.w.msg(TAG, "buildFrameTimestamps: no GIBS time list for ", layer, " - guessing ",
                SATELLITE_LATENCY_MINUTES, " min latency")
        }
        val step = layer.stepMinutes
        val latency = if (layer == RadarLayer.RADAR) 0 else SATELLITE_LATENCY_MINUTES
        val flooredNow = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis -= latency * 60_000L
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            set(Calendar.MINUTE, get(Calendar.MINUTE) / step * step)
        }.timeInMillis
        return (ANIMATION_HISTORY_MINUTES downTo 0 step step)
            .map { minutesAgo -> Date(flooredNow - minutesAgo * 60_000L) }
    }

    /** Fetches GIBS's list of available frame times for [forLayer] (WMTS DescribeDomains, ~0.5 KB)
     *  over the last [GIBS_TIMES_WINDOW_MINUTES], unless a list younger than [GIBS_TIMES_MAX_AGE_MS]
     *  is cached. Returns true if a new list was stored. */
    private suspend fun loadGibsTimes(forLayer: RadarLayer): Boolean {
        val cached = gibsTimes[forLayer]
        if (cached != null && SystemClock.elapsedRealtime() - cached.fetchedAt < GIBS_TIMES_MAX_AGE_MS) return false
        val now = System.currentTimeMillis()
        val url = "${GIBS_BASE_URL}1.0.0/${forLayer.gibsLayer}/default/${forLayer.gibsMatrixSet}/all/" +
            "${gibsTimeFormat.format(Date(now - GIBS_TIMES_WINDOW_MINUTES * 60_000L))}--${gibsTimeFormat.format(Date(now))}.xml"
        val domain = withContext(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.useCaches = false
                conn.setRequestProperty("User-Agent", context.packageName)
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val code = conn.responseCode
                val body = (if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }
                val domain = body?.let { Regex("<Domain>(.*?)</Domain>").find(it)?.groupValues?.get(1) }
                if (code != 200 || domain == null) {
                    ALog.w.msg(TAG, "loadGibsTimes: ", url, " -> HTTP ", code, " body=", body?.take(300))
                }
                domain
            } catch (e: Exception) {
                ALog.w.msg(TAG, "loadGibsTimes: ", url, " failed", e)
                null
            }
        } ?: return false
        // Parsed back on the main thread: gibsTimeFormat (SimpleDateFormat) isn't thread-safe.
        val times = parseGibsDomain(domain, forLayer.stepMinutes)
        ALog.i.msg(TAG, "loadGibsTimes: ", forLayer, " domain=", domain, " -> ", times.size, " frames, newest=",
            times.lastOrNull()?.let(gibsTimeFormat::format))
        if (times.isEmpty()) return false
        gibsTimes[forLayer] = GibsTimes(SystemClock.elapsedRealtime(), times)
        return true
    }

    /** Expands a WMTS time domain - comma-separated "start/end/PTnM" ranges or single instants -
     *  into a sorted list of frame times. */
    private fun parseGibsDomain(domain: String, defaultStepMinutes: Int): List<Date> {
        val out = sortedSetOf<Long>()
        domain.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
            val pieces = part.split('/')
            val start = runCatching { gibsTimeFormat.parse(pieces[0]) }.getOrNull()?.time ?: return@forEach
            if (pieces.size < 2) {
                out += start
                return@forEach
            }
            val end = runCatching { gibsTimeFormat.parse(pieces[1]) }.getOrNull()?.time ?: return@forEach
            val stepMin = pieces.getOrNull(2)?.let { Regex("PT(\\d+)M").find(it)?.groupValues?.get(1)?.toIntOrNull() }
                ?: defaultStepMinutes
            var t = start
            while (t <= end) {
                out += t
                t += stepMin * 60_000L
            }
        }
        return out.map { Date(it) }
    }

    /** Satellite layers only: refreshes the GIBS time list in the background and, if the newest
     *  available frame differs from what's showing, re-shows the live frame. */
    private fun refreshGibsTimesThenReshow() {
        if (!layer.isSatellite || gibsTimesJob?.isActive == true) return
        val forLayer = layer
        gibsTimesJob = lifecycleScope.launch {
            if (!loadGibsTimes(forLayer)) return@launch
            if (layer != forLayer || animationJob != null) return@launch
            val wanted = liveTileSource()
            if (wanted.name() != radarTileProvider.tileSource.name()) {
                ALog.i.msg(TAG, "refreshGibsTimesThenReshow: ", radarTileProvider.tileSource.name(), " -> ", wanted.name())
                showLiveFrame()
                probeLiveTile()
            }
        }
    }

    private fun showLiveFrame() {
        refreshGibsTimesThenReshow()
        val source = liveTileSource()
        ALog.i.msg(TAG, "showLiveFrame: layer=", layer, " source=", source.name(), " maxZoom=", source.maximumZoomLevel)
        radarTileProvider.tileSource = source
        radarTileProvider.clearTileCache()
        binding.radarMapView.invalidate()
        // Says "updated" only once the tiles in view really are - see [scheduleTileRepair].
        binding.radarUpdatedText.text = context.getString(R.string.radar_loading_layer)
        scheduleTileRepair()
        prefetchOverzoomParents(source)
        scheduleAutoRefresh()
    }

    /** Checks the tiles in view shortly after a load or a pan/zoom and keeps re-fetching any that
     *  are missing or stale, on all three tile layers, then sets the status text to what is really
     *  on screen: updated, or how old the data is. Each call restarts it. */
    private fun scheduleTileRepair() {
        tileRepairJob?.cancel()
        if (animationJob != null) return
        tileRepairJob = lifecycleScope.launch {
            var gaps = emptyList<TileGap>()
            TILE_REPAIR_DELAYS_MS.forEachIndexed { pass, delayMs ->
                delay(delayMs)
                // Reopening the tab runs refresh(), which starts this again.
                if (!root.isShown) return@launch
                gaps = findTileGaps()
                // The first pass only looks: osmdroid's own downloads may still be under way.
                if (pass > 0 && gaps.isNotEmpty()) {
                    val before = gaps.sumOf { it.tiles.size }
                    fetchTiles(gaps)
                    gaps = findTileGaps()
                    ALog.i.msg(TAG, "tileRepair: pass ", pass, " fetched ", before, " tiles, ", gaps.sumOf { it.tiles.size },
                        " still missing/stale")
                }
                // Draws whatever arrived since the last redraw, including osmdroid's own downloads.
                binding.radarMapView.invalidate()
                if (gaps.none { it.isOverlay }) showLiveStatus(null)
                if (gaps.isEmpty()) return@launch
            }
            gaps.firstOrNull { it.isOverlay }?.let(::showLiveStatus)
        }
    }

    /** Sets the status text for the live layer; [gap] is what could not be loaded, null if nothing. */
    private fun showLiveStatus(gap: TileGap?) {
        binding.radarUpdatedText.text = when {
            gap == null -> context.getString(
                when (layer) {
                    RadarLayer.RAIN_72H -> R.string.radar_rain_72h_updated
                    RadarLayer.RAIN_FORECAST_72H -> R.string.radar_rain_forecast_72h_updated
                    RadarLayer.WIND -> R.string.radar_wind_updated
                    else -> R.string.radar_updated
                },
                updatedAtFormat.format(Date())
            )
            gap.oldest != null -> context.getString(R.string.radar_stale, staleAtFormat.format(Date(gap.oldest)))
            else -> context.getString(R.string.radar_tiles_missing)
        }
    }

    /** The tiles in view that are absent from the disk cache - or, for the weather layer, expired. */
    private suspend fun findTileGaps(): List<TileGap> {
        val writer = radarTileProvider.tileWriter
        val overlaySource = radarTileProvider.tileSource as OnlineTileSourceBase
        val sources = listOfNotNull(
            overlaySource,
            binding.radarMapView.tileProvider.tileSource as? OnlineTileSourceBase,
            DARK_REFERENCE_TILE_SOURCE.takeIf { referenceOverlay.isEnabled }
        ).map { it to visibleTileIndices(it.maximumZoomLevel) }
        return withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            sources.mapNotNull { (source, tiles) ->
                val isOverlay = source === overlaySource
                val expirations = tiles.associateWith { writer.getExpirationTimestamp(source, it) }
                val bad = expirations.filterValues { it == null || (isOverlay && it < now) }
                if (bad.isEmpty()) null
                else TileGap(source, isOverlay, bad.keys.toList(), bad.values.filterNotNull().minOrNull()?.minus(LIVE_TILE_LIFETIME_MS))
            }
        }
    }

    private suspend fun fetchTiles(gaps: List<TileGap>) {
        val writer = radarTileProvider.tileWriter
        val semaphore = Semaphore(TILE_REPAIR_CONCURRENCY)
        withContext(Dispatchers.IO) {
            gaps.flatMap { gap ->
                gap.tiles.map { tile -> async { semaphore.withPermit { downloadTile(tile, writer, gap.source) } } }
            }.awaitAll()
        }
    }

    private fun isTileFresh(writer: IFilesystemCache, source: OnlineTileSourceBase, tile: Long): Boolean =
        (writer.getExpirationTimestamp(source, tile) ?: 0L) > System.currentTimeMillis()

    /** Downloads one tile into the disk cache, bypassing osmdroid's queue. Blocking. */
    private fun downloadTile(tile: Long, writer: IFilesystemCache, source: OnlineTileSourceBase): Boolean {
        val start = System.nanoTime()
        source.acquire() // honors the source's own limit on parallel downloads
        try {
            return tileDownloader.downloadTile(tile, writer, source) != null
        } catch (e: CantContinueException) {
            ALog.w.msg(TAG, "downloadTile: low memory", e)
            return false
        } finally {
            source.release()
            tileTiming.recordDownload(System.nanoTime() - start)
        }
    }

    /** The overlay asks for tiles at the map's zoom, but GIBS satellite layers stop at
     *  [RadarLayer.maxZoom] (IR: 6, home zoom: 7). Those over-zoomed requests just fail; osmdroid
     *  instead fills them by scaling up lower-zoom tiles it already has cached - and on a fresh
     *  layer switch nothing has fetched those, so the layer stays blank until a pan/zoom happens
     *  to pull them in. Fetching the max-zoom tiles for the viewport up front fixes that. */
    private fun prefetchOverzoomParents(source: OnlineTileSourceBase) {
        overzoomJob?.cancel()
        val mapZoom = Math.round(binding.radarMapView.zoomLevelDouble).toInt()
        if (layer == RadarLayer.RADAR || mapZoom <= layer.maxZoom) return
        val tiles = visibleTileIndices()
        val writer = radarTileProvider.tileWriter
        overzoomJob = lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                tiles.map { tile ->
                    async {
                        if (!isTileFresh(writer, source, tile)) downloadTile(tile, writer, source)
                    }
                }.awaitAll()
            }
            tileTiming.report("prefetchOverzoomParents ${tiles.size} tiles")
            ALog.i.msg(TAG, "prefetchOverzoomParents: cached ", tiles.size, " z", layer.maxZoom, " tiles for map zoom ",
                mapZoom)
            binding.radarMapView.invalidate()
        }
    }

    private fun liveTileSource(): OnlineTileSourceBase = when (layer) {
        RadarLayer.RADAR -> XYTileSource("IEM-NEXRAD", 0, 18, 256, ".png", arrayOf(LIVE_TILE_URL), null, EarlyExpiryTilePolicy())
        RadarLayer.RAIN_72H -> XYTileSource(
            "IEM-Q2-72H", 0, RAIN_72H_MAX_ZOOM, 256, ".png", arrayOf(RAIN_72H_TILE_URL), null, EarlyExpiryTilePolicy()
        )
        RadarLayer.RAIN_FORECAST_72H -> WpcQpfTileSource("WPC-QPF-72H-${frameTimestampFormat.format(Date()).take(10)}")
        RadarLayer.WIND -> Date().let { now ->
            NdfdWindTileSource("NDFD-WIND-${frameTimestampFormat.format(now).take(10)}", ndfdHourFormat.format(now))
        }
        // The newest frame that should exist by now, named by its own timestamp so each new
        // 10-minute frame gets a fresh disk-cache key rather than depending on cache expiry.
        else -> historyTileSource(buildFrameTimestamps().last())
    }

    private fun historyTileSource(time: Date): OnlineTileSourceBase {
        val stamp = frameTimestampFormat.format(time)
        if (layer.isSatellite) {
            return GibsTileSource("GIBS-${layer.name}-$stamp", layer, gibsTimeFormat.format(time))
        }
        return XYTileSource(
            "IEM-NEXRAD-HISTORY-$stamp", 0, 18, 256, ".png",
            arrayOf("$HISTORY_TILE_URL_PREFIX$stamp/"), null, FixedLifetimeTilePolicy(HISTORY_TILE_LIFETIME_MS)
        )
    }
}
