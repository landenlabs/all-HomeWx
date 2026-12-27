// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.view.GestureDetector
import android.view.ScaleGestureDetector
import android.view.MotionEvent
import android.view.View
import android.util.TypedValue
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.core.view.ViewCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.landenlabs.homewx.data.DailySnapshot
import com.landenlabs.homewx.data.DailySnapshotStore
import com.landenlabs.homewx.data.SensorHistoryStore
import com.landenlabs.homewx.data.WeatherMetricsHistoryStore
import com.landenlabs.homewx.data.WeatherMetricsPoint
import com.landenlabs.homewx.databinding.ActivityMainBinding
import com.landenlabs.homewx.model.LightMode
import com.landenlabs.homewx.model.SensorReading
import android.view.ViewGroup
import com.landenlabs.homewx.model.UiState
import com.landenlabs.homewx.ui.NightModePanel
import com.landenlabs.homewx.news.NewsItem
import com.landenlabs.homewx.power.ScreenPowerController
import com.landenlabs.homewx.rivers.RiverGaugeSettings
import com.landenlabs.homewx.data.NestHistoryStore
import com.landenlabs.homewx.data.RiverHistoryStore
import com.landenlabs.homewx.service.HomeWxMonitorService
import com.landenlabs.homewx.settings.AppSettings
import com.landenlabs.homewx.settings.CredentialStore
import com.landenlabs.homewx.settings.IdlePanel
import com.landenlabs.homewx.settings.IdleSubPanelKeys
import com.landenlabs.homewx.settings.SettingsActivity
import com.landenlabs.homewx.state.AppState
import com.landenlabs.homewx.ui.AlertPanel
import com.landenlabs.homewx.ui.ForecastNarrativeAdapter
import com.landenlabs.homewx.ui.ArticlePanel
import com.landenlabs.homewx.ui.ForecastPanel
import com.landenlabs.homewx.ui.ForecastRange
import com.landenlabs.homewx.ui.ReportPanel
import com.landenlabs.homewx.ui.NewsPanel
import com.landenlabs.homewx.ui.RadarPanel
import com.landenlabs.homewx.ui.NestPanel
import com.landenlabs.homewx.ui.RiverGraphsPanel
import com.landenlabs.homewx.ui.SensorAdapter
import com.landenlabs.homewx.ui.SensorChartPanel
import com.landenlabs.homewx.ui.SensorGraphsPanel
import com.landenlabs.homewx.ui.UserBackgroundImages
import com.landenlabs.homewx.ui.WX_NONE
import com.landenlabs.homewx.ui.weatherBackground
import com.landenlabs.homewx.ui.setWeatherIcon
import com.landenlabs.homewx.weather.DailyExtreme
import com.landenlabs.homewx.weather.DailyForecastEntry
import com.landenlabs.homewx.weather.HomeLocation
import com.landenlabs.homewx.weather.SunCalculator
import com.landenlabs.homewx.ui.SunMoonDialog
import com.landenlabs.homewx.ui.AboutDialog
import com.landenlabs.homewx.weather.WeatherForecast
import com.landenlabs.homewx.weather.WeatherSourceConfig
import com.landenlabs.homewx.weather.WeatherSourceId
import com.landenlabs.homewx.weather.isSameDay
import com.landenlabs.homewx.weather.startOfDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var screenPowerController: ScreenPowerController
    private val sensorAdapter = SensorAdapter(onSensorClick = ::showSensorHistory)
    private lateinit var newsPanel: NewsPanel
    private lateinit var sensorChartPanel: SensorChartPanel
    private lateinit var articlePanel: ArticlePanel
    private lateinit var forecastPanel: ForecastPanel
    private lateinit var sensorGraphsPanel: SensorGraphsPanel
    private lateinit var radarPanel: RadarPanel
    private lateinit var riverGraphsPanel: RiverGraphsPanel
    private lateinit var nestPanel: NestPanel
    /** The scrolling report over the weather panel - alert details or forecast narratives. */
    private lateinit var reportPanel: ReportPanel
    /** Flashing alert icon + the alert list it opens in [reportPanel]. */
    private lateinit var alertPanel: AlertPanel
    /** Rows for [reportPanel] when the weather icon is tapped (wxdata only). */
    private val narrativeAdapter = ForecastNarrativeAdapter()
    /** Running while [reportPanel] is open; closes it after [REPORT_PANEL_TIMEOUT_MS] with no
     *  interaction (restarted from [onUserInteraction]), so a wall tablet doesn't stay stuck on it. */
    private var reportPanelCloseJob: Job? = null
    private val sensorHistoryStore by lazy { SensorHistoryStore(applicationContext) }
    private val weatherMetricsHistoryStore by lazy { WeatherMetricsHistoryStore(applicationContext) }
    private val dailySnapshotStore by lazy { DailySnapshotStore(applicationContext) }
    private val riverHistoryStore by lazy { RiverHistoryStore(applicationContext) }
    private val nestHistoryStore by lazy { NestHistoryStore(applicationContext) }
    /** [com.landenlabs.homewx.model.UiState.nestUpdatedAtMillis] last drawn - the Nest tab only
     *  re-reads its (up to 30-day) history when a new poll has landed, not on every state tick. */
    private var nestRenderedFor: Pair<Long?, String?>? = null

    private val weatherDateTimeFormat = SimpleDateFormat("dd MMM, EEE hh:mm a", Locale.getDefault())
    private val hourOnlyFormat = SimpleDateFormat("h a", Locale.getDefault())
    private val hourMinuteFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val historicalDayFormat = SimpleDateFormat("dd MMM, EEE", Locale.getDefault())

    private var latestForecast: WeatherForecast? = null
    private var sensorsUpdatedAtMillis: Long? = null
    private var currentInfoPanel = InfoPanelView.NEWS
    /** Room id whose strip chart is currently showing, only meaningful while currentInfoPanel == SENSOR_CHART.
     *  Mirrored onto [sensorAdapter] so the tapped row stays highlighted while its chart is open. */
    private var activeSensorHistoryId: String? = null
        set(value) {
            field = value
            sensorAdapter.selectedSensorId = value
        }
    /**
     * 0 = today (live), negative = that many days in the past (a frozen [DailySnapshot]),
     * positive = that many days into the forecast (a [DailyForecastEntry]).
     */
    private var viewingDayOffset = 0
    /** Set when a "Past" card is tapped in the forecast panel - a specific recorded instant
     *  rather than a whole calendar day, so it can't be represented by [viewingDayOffset]. Takes
     *  priority over it whenever non-null; the two are always kept mutually exclusive. */
    private var viewingPastPoint: WeatherMetricsPoint? = null
    /** Running while a tapped Past/Daily card is being previewed in the weather panel; reverts
     *  to live weather after [FORECAST_PREVIEW_TIMEOUT_MS] of no interaction anywhere in the
     *  app (restarted from [onUserInteraction], same pattern as [wakeOverrideJob]). Null when no
     *  preview is active, which is also what tells [onUserInteraction] there's nothing to extend. */
    private var forecastPreviewRevertJob: Job? = null
    /** True while a tap-to-wake override is forcing the screen ACTIVE despite the light sensor saying QUIET. */
    private var wakeOverrideActive = false
    /** Set by tapping the lux text while the sensor says ACTIVE: shows the night layout until the next tap. */
    private var manualNightActive = false
    private var wakeOverrideJob: Job? = null
    /** Radar is pinned because rain is forecast; see [syncRainHold]. */
    private var rainHoldActive = false
    /** Set when a person left the pinned radar; blocks re-entry until the forecast goes dry. */
    private var rainHoldDismissed = false
    /** True while [syncRainHold] itself changes the panel, so it isn't mistaken for a manual change. */
    private var rainHoldSwitching = false
    private var lastInteractionMillis = 0L
    /** Tracks the previous tick's light mode so a QUIET->ACTIVE transition can be detected in [observeState]. */
    private var lastLightMode: LightMode? = null
    /** Running while auto-cycling tabs after a light-triggered wake; paused (see [autoCycleResumeJob])
     *  on any tap anywhere on screen, and stopped outright on the way back to QUIET. */
    private var autoCycleJob: Job? = null
    /** Running while the auto-cycle is paused after a tap on screen; fires [startAutoCycle] again
     *  after [AUTO_CYCLE_PAUSE_MS] of no further taps. Restarted on every [onUserInteraction] call
     *  so continued tapping keeps extending the pause, same pattern as [wakeOverrideJob]. */
    private var autoCycleResumeJob: Job? = null
    /** The idle panel setting last applied, so [onResume] can re-apply it after Settings changed it. */
    private var lastIdleConfig = ""
    /** The moon phases setting the icons were last drawn with, so [onResume] can redraw them after Settings changed it. */
    private var lastMoonPhases = true

    private val userBackgrounds by lazy { UserBackgroundImages(this) }
    /** What the weather background currently shows: a built-in drawable id (Int) or a user image (Uri). */
    private var shownBackground: Any? = null
    /** The user image being decoded right now, so repeated state ticks don't restart the same load. */
    private var loadingBackground: Uri? = null
    private var backgroundLoadJob: Job? = null
    private var lastBackgroundIconKey: String? = null
    private var lastBackgroundWindMph: Double? = null

    /** Full-screen night layout, drawn over everything while the light sensor says QUIET (and
     *  no tap-to-wake override is active) - see [syncNightOverlay]. */
    private lateinit var nightModePanel: NightModePanel
    /** Re-renders [nightModePanel] once a minute (clock) while it's showing; null while hidden. */
    private var nightRefreshJob: Job? = null
    /** The weather objects [nightModePanel] was last rendered from, so [syncNightOverlay] (called
     *  on every AppState tick, lux readings included) only re-renders when they actually change. */
    private var nightRenderedForecast: Any? = null
    private var nightRenderedWeather: Any? = null

    private val weatherGestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            /** The weather icon isn't clickable itself - that would swallow swipes starting on
             *  it - so a tap is matched against its on-screen bounds here instead. */
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // The day/night bar is only 10dp tall, so its tap target is padded vertically.
                val barSlopPx = DAY_TIMELINE_TAP_SLOP_DP * resources.displayMetrics.density
                if (isOnView(binding.dayTimelineBar, e.rawX, e.rawY, verticalSlopPx = barSlopPx)) {
                    SunMoonDialog.show(this@MainActivity, HomeLocation.current(this@MainActivity), viewedTimelineDayMillis())
                    return true
                }
                // Corner badges are small (28dp), so pad their tap targets on all sides.
                val badgeSlopPx = BADGE_TAP_SLOP_DP * resources.displayMetrics.density
                if (isOnView(binding.appIconBadge, e.rawX, e.rawY, badgeSlopPx, badgeSlopPx)) {
                    AboutDialog.show(this@MainActivity)
                    return true
                }
                if (isOnView(binding.weatherSourceBadge, e.rawX, e.rawY, badgeSlopPx, badgeSlopPx)) {
                    showWeatherSourceTooltip()
                    return true
                }
                if (!isOnView(binding.weatherIcon, e.rawX, e.rawY)) return false
                openForecastNarrativePanel()
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val startX = e1?.x ?: return false
                val deltaX = e2.x - startX
                val deltaY = e2.y - e1.y
                if (abs(deltaX) > abs(deltaY) && abs(deltaX) > SWIPE_THRESHOLD_PX) {
                    // Past is to the left, future to the right: swiping left reveals what's
                    // further right (the future), swiping right reveals what's further left (the past).
                    if (deltaX < 0) goToNewerDay() else goToOlderDay()
                    return true
                }
                return false
            }
        })
    }

    /** Pinch-zoom on the weather panel scales only [binding].weatherDetailsGrid's label/value
     *  text (the right side) - not the icon or temperature on the left. Each cell's layout size is
     *  captured once as its 1x base. The factor persists via [AppSettings.getWeatherTextScale]. */
    private val weatherGridBaseTextPx: List<Pair<TextView, Float>> by lazy {
        val grid = binding.weatherDetailsGrid
        (0 until grid.childCount).mapNotNull { i -> (grid.getChildAt(i) as? TextView)?.let { it to it.textSize } }
    }
    private var weatherTextScale = 1f
    /** Set once a 2nd finger lands, cleared on the next ACTION_DOWN - keeps a pinch's trailing
     *  single-finger movement from also being read as a day-swipe fling. */
    private var weatherMultiTouch = false

    private val weatherScaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val wanted = (weatherTextScale * detector.scaleFactor)
                    .coerceIn(AppSettings.MIN_WEATHER_TEXT_SCALE, AppSettings.MAX_WEATHER_TEXT_SCALE)
                // Growing stops as soon as the grid would no longer fit its panel; shrinking always works.
                if (wanted > weatherTextScale && !weatherGridFitsAt(wanted)) {
                    applyWeatherTextScale(weatherTextScale)
                } else {
                    applyWeatherTextScale(wanted)
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                AppSettings.setWeatherTextScale(this@MainActivity, weatherTextScale)
            }
        })
    }

    private fun setWeatherGridTextScale(scale: Float) {
        weatherGridBaseTextPx.forEach { (view, basePx) -> view.setTextSize(TypedValue.COMPLEX_UNIT_PX, basePx * scale) }
    }

    private fun applyWeatherTextScale(scale: Float) {
        weatherTextScale = scale
        setWeatherGridTextScale(scale)
    }

    /** Whether the details grid's natural size at [scale] still fits: its own (constrained) width
     *  everywhere, and the weather panel's height on tablets - phones scroll the weather block, so
     *  height doesn't matter there. Leaves the text at [scale]; the caller applies the final size. */
    private fun weatherGridFitsAt(scale: Float): Boolean {
        val grid = binding.weatherDetailsGrid
        if (grid.width <= 0) return true
        setWeatherGridTextScale(scale)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        grid.measure(unspecified, unspecified)
        val fitsWidth = grid.measuredWidth <= grid.width
        // Tablets: the grid is centered below the day/night bar, so that strip isn't available.
        val barStrip = binding.dayTimelineBar.bottom - binding.weatherBackgroundImage.top
        val fitsHeight = binding.weatherScroll != null ||
            grid.measuredHeight <= binding.weatherBackgroundImage.height - barStrip
        return fitsWidth && fitsHeight
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // targetSdk 35+ enforces edge-to-edge, so content draws behind the status/nav
        // bars unless we pad for it ourselves; android:fitsSystemWindows is ignored.
        // ConstraintLayout resolves "parent" anchors/guideline percentages against the
        // padded content area, so padding the root keeps every panel clear of the
        // status/nav bars without needing to special-case per-panel containers.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applySystemBarInsetPadding(binding.root)

        screenPowerController = ScreenPowerController(this)
        nightModePanel = NightModePanel(this)
        nightModePanel.hide()
        nightModePanel.setOnSettingsClick { openSettings() }
        applySystemBarInsetPadding(nightModePanel.root)
        addContentView(
            nightModePanel.root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        binding.sensorRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.sensorRecyclerView.adapter = sensorAdapter
        binding.sensorsTitleText.setOnClickListener {
            AppSettings.setSensorsCollapsed(this, !AppSettings.isSensorsCollapsed(this))
            applySensorsCollapsed(animate = true)
        }
        applySensorsCollapsed()
        setupPhoneWeatherScroll()
        binding.weatherBackgroundImage.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) weatherMultiTouch = false
            if (event.pointerCount > 1 && !weatherMultiTouch) {
                weatherMultiTouch = true
                // Phones: keep the weather ScrollView from stealing the pinch as a scroll.
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            weatherScaleDetector.onTouchEvent(event)
            if (weatherMultiTouch) true else weatherGestureDetector.onTouchEvent(event)
        }
        applyWeatherTextScale(AppSettings.getWeatherTextScale(this))
        binding.settingsButton.setOnClickListener { openSettings() }

        newsPanel = NewsPanel(binding.infoPanelContainer, lifecycleScope, onArticleClick = ::showNewsArticle)
        sensorChartPanel = SensorChartPanel(binding.infoPanelContainer)
        articlePanel = ArticlePanel(binding.infoPanelContainer, onBack = ::closeArticle)
        lastMoonPhases = AppSettings.isMoonPhasesEnabled(this)
        forecastPanel = ForecastPanel(
            binding.infoPanelContainer,
            lifecycleScope,
            onPastCardClick = ::showTappedPastPoint,
            onDailyCardClick = ::showTappedForecastDay
        )
        sensorGraphsPanel = SensorGraphsPanel(binding.infoPanelContainer)
        radarPanel = RadarPanel(binding.infoPanelContainer, lifecycleScope, lifecycle)
        riverGraphsPanel = RiverGraphsPanel(binding.infoPanelContainer)
        nestPanel = NestPanel(binding.infoPanelContainer)
        reportPanel = ReportPanel(binding.reportPanel, onBack = ::closeReportPanel)
        alertPanel = AlertPanel(binding.alertIcon, binding.alertStartText, reportPanel, onIconClick = ::openAlertPanel)

        binding.infoPanelTabBar.newsTabButton.setOnClickListener { selectTab(InfoPanelView.NEWS) }
        binding.infoPanelTabBar.forecastTabButton.setOnClickListener { selectTab(InfoPanelView.FORECAST) }
        binding.infoPanelTabBar.sensorGraphsTabButton.setOnClickListener { selectTab(InfoPanelView.SENSOR_GRAPHS) }
        binding.infoPanelTabBar.radarTabButton.setOnClickListener { selectTab(InfoPanelView.RADAR) }
        binding.infoPanelTabBar.riversTabButton.setOnClickListener { selectTab(InfoPanelView.RIVERS) }
        binding.infoPanelTabBar.nestTabButton.setOnClickListener { selectTab(InfoPanelView.NEST) }
        showInfoPanel(InfoPanelView.NEWS)
        // Cycle mode starts on News with no rotation until the first light wake (unchanged); any
        // other idle panel is shown straight away.
        lastIdleConfig = idleConfig()
        if (AppSettings.getIdlePanel(this) != IdlePanel.CYCLE) applyIdlePanel()

        binding.currentLuxText.setOnClickListener { toggleNightMode() }
        observeState()
        startClock()
    }

    /** ACTION_BATTERY_CHANGED is sticky, so registering also delivers the current level immediately. */
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateBatteryLevel(intent)
    }

    override fun onStart() {
        super.onStart()
        // Here rather than onCreate so the service also comes back after Android 15's dataSync
        // time limit stopped it (HomeWxMonitorService.onTimeout) while the activity was backgrounded.
        HomeWxMonitorService.start(this)
        ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )?.let { updateBatteryLevel(it) }
        alertPanel.resume()
    }

    override fun onStop() {
        unregisterReceiver(batteryReceiver)
        alertPanel.pause()
        super.onStop()
    }

    /** Battery percent right of the lux text: hidden at 50%+, yellow for 25..49%, red below 25%. */
    private fun updateBatteryLevel(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val view = binding.batteryLevelText
        if (level < 0 || scale <= 0) {
            view.visibility = View.GONE
            return
        }
        val percent = level * 100 / scale
        if (percent >= BATTERY_SHOW_BELOW_PERCENT) {
            view.visibility = View.GONE
            return
        }
        val color = ContextCompat.getColor(
            this, if (percent < BATTERY_RED_BELOW_PERCENT) R.color.red else R.color.battery_low
        )
        view.text = "$percent%"
        view.setTextColor(color)
        TextViewCompat.setCompoundDrawableTintList(view, ColorStateList.valueOf(color))
        view.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        binding.weatherBackgroundScrim.alpha = AppSettings.getBackgroundDarkenPercent(this) / 100f
        screenPowerController.refresh()
        if (AppSettings.isForcedNightMode(this)) {
            wakeOverrideJob?.cancel()
            wakeOverrideActive = false
            AppState.uiState.update { it.copy(lightMode = LightMode.QUIET) }
        }
        syncNightOverlay(AppState.uiState.value)
        sensorAdapter.submit(visibleSensors(AppState.uiState.value.sensors))
        updateNestTabVisibility()
        updateWeatherSourceBadge()
        reloadUserBackgrounds()
        val moonPhases = AppSettings.isMoonPhasesEnabled(this)
        if (moonPhases != lastMoonPhases) {
            lastMoonPhases = moonPhases
            viewingPastPoint?.let { bindPastPoint(it) } ?: loadViewedDay()
            forecastPanel.redrawIcons()
        }
        if (idleConfig() != lastIdleConfig) {
            lastIdleConfig = idleConfig()
            applyIdlePanel()
        }
        // Coming back to the foreground (e.g. the device waking after a long screen-off
        // stretch) is exactly when stale data is most likely and most visible - force the
        // weather poll loop to check in now instead of waiting out whatever's left of its
        // normal interval. See [AppState.notifyRefreshRequested].
        AppState.notifyRefreshRequested()
    }

    /** The active weather source only changes while this activity is paused (Settings is a
     *  separate Activity), so re-checking here on every resume is enough, no need to watch AppState. */
    private fun updateWeatherSourceBadge() {
        val badgeRes = when (WeatherSourceConfig.getActiveSource(this)) {
            WeatherSourceId.OPEN_METEO -> R.drawable.wx_source_open_meteo
            WeatherSourceId.WXDATA -> R.drawable.wx_source_wxdata
        }
        binding.weatherSourceBadge.setImageResource(badgeRes)
    }

    /** The Nest tab exists only in the wxdata flavor, and only once Nest credentials are saved in
     *  Settings (a separate Activity) - so re-checking on resume is enough. */
    private fun updateNestTabVisibility() {
        val showNestTab = CredentialStore.hasNest(this)
        binding.infoPanelTabBar.nestTabButton.visibility = if (showNestTab) View.VISIBLE else View.GONE
        if (!showNestTab && currentInfoPanel == InfoPanelView.NEST) {
            selectTab(InfoPanelView.NEWS)
        }
    }

    /** A tap anywhere on screen while QUIET wakes the display and holds it ACTIVE for a few
     *  minutes; a tap anywhere while a Past/Daily card preview is showing extends its revert
     *  countdown instead of letting it lapse mid-interaction; a tap anywhere while the tab
     *  auto-cycle is running (or already paused) pauses/extends it too. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteractionMillis = System.currentTimeMillis()
        if (manualNightActive) {
            manualNightActive = false
            screenPowerController.apply(AppState.uiState.value.lightMode)
            syncNightOverlay(AppState.uiState.value)
            return
        }
        if (AppState.uiState.value.lightMode == LightMode.QUIET && !AppSettings.isForcedNightMode(this)) {
            startWakeOverride()
        }
        if (forecastPreviewRevertJob != null) {
            scheduleForecastPreviewRevert()
        }
        if (reportPanelCloseJob != null) {
            scheduleReportPanelClose()
        }
        // A fixed idle panel has no cycle to pause, but taps still restart the countdown that
        // returns to it. Not while rain pins the radar - that hold manages its own panel.
        val returnsToFixedPanel = AppSettings.getIdlePanel(this) != IdlePanel.CYCLE && !rainHoldActive
        if (autoCycleJob != null || autoCycleResumeJob != null || returnsToFixedPanel) {
            pauseAutoCycle()
        }
    }

    /** Lux text tap: from a tap-woken screen, drops straight back to night mode instead of waiting
     *  out [WAKE_OVERRIDE_DURATION_MS]; while the sensor says ACTIVE, shows night mode until the next tap. */
    private fun toggleNightMode() {
        if (AppSettings.isForcedNightMode(this)) return
        if (wakeOverrideActive) {
            wakeOverrideJob?.cancel()
            wakeOverrideActive = false
        } else if (AppState.uiState.value.lightMode == LightMode.ACTIVE) {
            manualNightActive = true
            screenPowerController.apply(LightMode.QUIET)
        } else {
            return
        }
        if (!manualNightActive) screenPowerController.apply(AppState.uiState.value.lightMode)
        syncNightOverlay(AppState.uiState.value)
    }

    private fun startWakeOverride() {
        wakeOverrideActive = true
        screenPowerController.apply(LightMode.ACTIVE)
        syncNightOverlay(AppState.uiState.value)
        wakeOverrideJob?.cancel()
        wakeOverrideJob = lifecycleScope.launch {
            delay(WAKE_OVERRIDE_DURATION_MS)
            wakeOverrideActive = false
            screenPowerController.apply(AppState.uiState.value.lightMode)
            syncNightOverlay(AppState.uiState.value)
        }
    }

    /** Shows the night layout while the light sensor says QUIET and no tap-to-wake override is
     *  active, hides it otherwise. While showing, a once-a-minute loop keeps the clock current;
     *  weather changes re-render it right away (detected by object identity, since this runs on
     *  every AppState tick). */
    private fun syncNightOverlay(state: UiState) {
        val forced = AppSettings.isForcedNightMode(this)
        val shouldShow = forced || manualNightActive || (state.lightMode == LightMode.QUIET && !wakeOverrideActive)
        if (!shouldShow) {
            nightRefreshJob?.cancel()
            nightRefreshJob = null
            nightModePanel.hide()
            applySystemBarInsetPadding(nightModePanel.root)
            nightRenderedForecast = null
            nightRenderedWeather = null
            return
        }
        nightModePanel.show()
        if (nightRefreshJob == null) {
            nightRefreshJob = lifecycleScope.launch {
                while (true) {
                    renderNightOverlay()
                    delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
                }
            }
        } else if (state.weatherForecast !== nightRenderedForecast || state.currentWeather !== nightRenderedWeather) {
            lifecycleScope.launch { renderNightOverlay() }
        }
    }

    private suspend fun renderNightOverlay() {
        val state = AppState.uiState.value
        nightRenderedForecast = state.weatherForecast
        nightRenderedWeather = state.currentWeather
        val now = System.currentTimeMillis()
        val pastPoints = withContext(Dispatchers.IO) {
            weatherMetricsHistoryStore.getHistorySince(now - TimeUnit.HOURS.toMillis(NightModePanel.WINDOW_HOURS.toLong()))
        }
        nightModePanel.render(AppState.uiState.value, pastPoints, now)
    }

    /** Alerts are about right now, so the icon shows even while a past/forecast day is being
     *  viewed. Ended alerts are dropped here too, between the service's 5-minute polls. */
    private fun bindAlerts(state: UiState) {
        val now = System.currentTimeMillis()
        val active = state.weatherAlerts.filter { it.isActive(now) }
        alertPanel.bind(active, state.alertsUpdatedAtMillis, state.alertsSource)
        if (active.isEmpty() && alertPanel.isOpen) closeReportPanel()
    }

    private fun openAlertPanel() {
        alertPanel.open()
        onReportPanelOpened()
    }

    /** Weather-icon tap: the daily forecast narratives, scrolled to the day the weather panel is
     *  showing. Only wxdata supplies narratives, so with Open-Meteo (empty list) this does
     *  nothing - as it does for past days and Past cards, which have no forecast text. */
    private fun openForecastNarrativePanel() {
        if (viewingPastPoint != null || viewingDayOffset < 0) return
        val forecast = latestForecast ?: return
        val narratives = forecast.dailyNarratives
        if (narratives.isEmpty()) return
        val viewedDayMillis = startOfDay(System.currentTimeMillis()) + viewingDayOffset * DAY_MILLIS
        val selected = narratives.indexOfFirst { isSameDay(it.dateMillis, viewedDayMillis) }
        narrativeAdapter.submit(narratives, selected)
        reportPanel.show(
            ReportPanel.Content.FORECAST_NARRATIVE,
            title = getString(R.string.narrative_panel_title),
            source = getString(
                R.string.report_panel_source,
                getString(R.string.narrative_panel_source_name),
                hourMinuteFormat.format(Date(forecast.fetchedAtMillis))
            ),
            adapter = narrativeAdapter,
            scrollToPosition = selected
        )
        onReportPanelOpened()
    }

    private fun onReportPanelOpened() {
        // Phone: weatherBlock may be partly scrolled off the top by the expanded sensor list.
        binding.weatherScroll?.smoothScrollTo(0, 0)
        scheduleReportPanelClose()
    }

    private fun closeReportPanel() {
        reportPanelCloseJob?.cancel()
        reportPanelCloseJob = null
        reportPanel.close()
    }

    private fun scheduleReportPanelClose() {
        reportPanelCloseJob?.cancel()
        reportPanelCloseJob = lifecycleScope.launch {
            delay(REPORT_PANEL_TIMEOUT_MS)
            reportPanelCloseJob = null
            reportPanel.close()
        }
    }

    /** Day/night bar for whichever day the weather panel is showing, with the red "now" tick
     *  only when that's today. Sun times are computed on the device for the home location, so
     *  this is cheap enough for every clock tick. */
    private fun updateDayTimeline() {
        val now = System.currentTimeMillis()
        val dayMillis = viewedTimelineDayMillis()
        val home = HomeLocation.current(this)
        binding.dayTimelineBar.bind(
            SunCalculator.sunTimes(home.latitude, home.longitude, dayMillis),
            nowMillis = now.takeIf { isSameDay(dayMillis, now) }
        )
    }

    /** The day the timeline bar (and its Sun & Moon popup) describes: the viewed past point's
     *  time, else mid-day of the viewed day, so a DST shift can't push it onto a neighboring day. */
    private fun viewedTimelineDayMillis(): Long = viewingPastPoint?.timestampMillis
        ?: (startOfDay(System.currentTimeMillis()) + viewingDayOffset * DAY_MILLIS + DAY_MILLIS / 2)

    /** Tooltip-style bubble above the weather source badge naming the active source;
     *  dismisses itself after [SOURCE_TOOLTIP_MS] or on a tap outside it. */
    private fun showWeatherSourceTooltip() {
        val name = when (WeatherSourceConfig.getActiveSource(this)) {
            WeatherSourceId.OPEN_METEO -> getString(R.string.weather_source_tooltip_open_meteo)
            WeatherSourceId.WXDATA -> getString(R.string.weather_source_tooltip_wxdata)
        }
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (6 * density).toInt()
        val label = TextView(this).apply {
            text = name
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setPadding(padH, padV, padH, padV)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6202124.toInt())
                cornerRadius = 8 * density
                setStroke((1 * density).toInt(), 0x80FFFFFF.toInt())
            }
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popup = android.widget.PopupWindow(label, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
        }
        val anchor = binding.weatherSourceBadge
        // Right-aligned with the badge, just above it.
        popup.showAsDropDown(anchor, anchor.width - label.measuredWidth, -(anchor.height + label.measuredHeight + padV))
        label.postDelayed({ if (popup.isShowing) popup.dismiss() }, SOURCE_TOOLTIP_MS)
    }

    private fun isOnView(view: View, rawX: Float, rawY: Float, verticalSlopPx: Float = 0f, horizontalSlopPx: Float = 0f): Boolean {
        if (view.visibility != View.VISIBLE || view.width == 0) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] - horizontalSlopPx && rawX < loc[0] + view.width + horizontalSlopPx &&
            rawY >= loc[1] - verticalSlopPx && rawY < loc[1] + view.height + verticalSlopPx
    }

    private fun showNewsArticle(item: NewsItem) {
        activeSensorHistoryId = null
        showInfoPanel(InfoPanelView.ARTICLE)
        articlePanel.load(item)
    }

    private fun closeArticle() {
        articlePanel.close()
        showInfoPanel(InfoPanelView.NEWS)
    }

    private fun visibleSensors(sensors: List<SensorReading>): List<SensorReading> {
        val hiddenIds = AppSettings.getHiddenSensorIds(this)
        return sensors
            .filter { it.id !in hiddenIds }
            .map { sensor ->
                val label = AppSettings.getSensorLabel(this, sensor.id)
                if (label != null) sensor.copy(roomName = label) else sensor
            }
    }

    /** Pads [view] by the system bars on all four sides, added on top of its existing padding. */
    private fun applySystemBarInsetPadding(view: View) {
        val baseLeft = view.paddingLeft
        val baseTop = view.paddingTop
        val baseRight = view.paddingRight
        val baseBottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(baseLeft + bars.left, baseTop + bars.top, baseRight + bars.right, baseBottom + bars.bottom)
            insets
        }
    }

    // Not gated to STARTED: the light-triggered "wake the screen" action must
    // apply its window flags even while the activity is merely STOPPED
    // (screen off but not destroyed), otherwise the tablet never wakes back up.
    private fun observeState() {
        lifecycleScope.launch {
            AppState.uiState.collect { state ->
                if (!wakeOverrideActive && !manualNightActive) {
                    screenPowerController.apply(state.lightMode)
                }
                syncRainHold(state)
                handleLightModeTransition(state.lightMode)
                syncNightOverlay(state)
                binding.currentLuxText.text = state.currentLux?.let { "${it.roundToInt()} lux" } ?: "-- lux"
                sensorAdapter.submit(visibleSensors(state.sensors))
                sensorsUpdatedAtMillis = state.sensorsUpdatedAtMillis
                updateSensorsTitle()
                newsPanel.onStateUpdated(state.newsItemsBySource)
                latestForecast = state.weatherForecast
                refreshOpenPanelIfNeeded()

                if (viewingDayOffset == 0) {
                    bindLiveWeather(state)
                }
                bindAlerts(state)

                val error = state.lastError
                binding.sensorErrorText.text = error?.let { "Sensor error: $it" }
                binding.sensorErrorText.visibility = if (error != null) View.VISIBLE else View.GONE

                binding.infoPanelTabBar.root.setBackgroundColor(
                    getColor(if (state.networkReachable) R.color.bg_panel_bottom else R.color.red)
                )
                updateWeatherDateTimeBackground(state)

                // Green while a Play Store update is waiting (Settings shows the banner + link).
                // Otherwise red stays until the Errors panel is opened and cleared, independent of
                // whether the live network/weather problem that caused them has since recovered -
                // so a transient failure isn't lost the moment the date/time bar goes back to normal.
                binding.settingsButton.imageTintList = ColorStateList.valueOf(
                    getColor(
                        when {
                            state.availableUpdateVersionCode != null -> R.color.update_available
                            state.errorLog.isNotEmpty() -> R.color.red_dark
                            else -> R.color.text_secondary
                        }
                    )
                )
            }
        }
    }

    /**
     * Forces the info panel to News and starts the 5-minute tab auto-cycle whenever the room
     * light wakes the tablet from QUIET; stops the cycle on the way back to QUIET so a later
     * wake always starts a fresh rotation instead of resuming a stale one.
     *
     * Both directions are skipped while [autoCycleResumeJob] is running: a light-sensor blip
     * (e.g. a hand shadowing the sensor while tapping the screen) can flip the mode to QUIET
     * and back to ACTIVE within seconds, and without this guard that flip would blow away an
     * in-progress tap-pause and jump the tab back to News mid-interaction.
     */
    private fun handleLightModeTransition(newMode: LightMode) {
        val previousMode = lastLightMode
        lastLightMode = newMode
        if (previousMode == LightMode.QUIET && newMode == LightMode.ACTIVE) {
            // syncRainHold runs first in the same state tick and may already have pinned the
            // radar on a light wake; forcing News here would count as a manual change and
            // dismiss the hold.
            if (autoCycleResumeJob == null && !rainHoldActive) {
                applyIdlePanel()
            }
        } else if (newMode == LightMode.QUIET && autoCycleResumeJob == null) {
            stopAutoCycle()
        }
    }

    /** Keeps the radar showing while rain (>= [RAIN_HOLD_PCT]% in the next 24h, or >= [RAIN_HOLD_PCT]%
     *  this hour, or any nonzero current precipitation inches) is forecast/observed and
     *  nobody is using the screen; reverts to News + auto-cycle once the forecast goes dry.
     *  Runs on every AppState tick. */
    private fun syncRainHold(state: UiState) {
        if (state.weatherForecast == null && state.currentWeather == null) return
        val now = System.currentTimeMillis()
        val hourly = state.weatherForecast?.hourly.orEmpty()
        val forecastRain = hourly.any {
            it.timeMillis in now..(now + TimeUnit.HOURS.toMillis(24)) && (it.precipitationChancePct ?: 0) >= RAIN_HOLD_PCT
        }
        // "Current" percent = the hourly entry in effect now (latest one that has already started).
        val currentEntry = hourly.filter { it.timeMillis <= now && now - it.timeMillis < TimeUnit.HOURS.toMillis(1) }
            .maxByOrNull { it.timeMillis }
        val currentRain = (currentEntry?.precipitationChancePct ?: 0) >= RAIN_HOLD_PCT ||
            (state.currentWeather?.precipitationIn ?: 0.0) > 0.0
        val rainLikely = forecastRain || currentRain
        val night = state.lightMode == LightMode.QUIET
        if (night) {
            rainHoldActive = false
            return
        }
        if (!rainLikely) {
            rainHoldDismissed = false
            if (rainHoldActive) {
                rainHoldActive = false
                rainHoldSwitching = true
                applyIdlePanel()
                rainHoldSwitching = false
            }
            return
        }
        val idle = now - lastInteractionMillis >= RAIN_HOLD_IDLE_MS
        if (!rainHoldActive && !rainHoldDismissed && idle) {
            rainHoldActive = true
            stopAutoCycle()
            resetWeatherToNow()
            rainHoldSwitching = true
            selectTab(InfoPanelView.RADAR)
            rainHoldSwitching = false
        }
    }

    private fun idleConfig() = "${AppSettings.getIdlePanel(this)}|${AppSettings.getIdleSubPanel(this)}"

    /** Shows the Settings > Idle Panel choice. Cycle starts on News and rotates the top tabs;
     *  every other choice stops any rotation and shows its panel (and sub-tab) until a tap. */
    private fun applyIdlePanel() {
        resetWeatherToNow()
        val subKey = AppSettings.getIdleSubPanel(this)
        when (AppSettings.getIdlePanel(this)) {
            IdlePanel.CYCLE -> {
                selectTab(InfoPanelView.NEWS)
                startAutoCycle()
            }
            IdlePanel.NEWS -> {
                stopAutoCycle()
                selectTab(InfoPanelView.NEWS)
                newsPanel.selectSubPanel(subKey)
            }
            IdlePanel.WEATHER -> {
                stopAutoCycle()
                selectTab(InfoPanelView.FORECAST)
                forecastPanel.selectRange(
                    when (subKey) {
                        IdleSubPanelKeys.WEATHER_PAST -> ForecastRange.PAST
                        IdleSubPanelKeys.WEATHER_HOURLY -> ForecastRange.HOURLY
                        IdleSubPanelKeys.WEATHER_RAIN -> ForecastRange.RAIN
                        else -> ForecastRange.DAILY
                    }
                )
            }
            IdlePanel.SENSOR -> {
                stopAutoCycle()
                selectTab(InfoPanelView.SENSOR_GRAPHS)
            }
            IdlePanel.MAP -> {
                stopAutoCycle()
                selectTab(InfoPanelView.RADAR)
                radarPanel.selectLayer(subKey)
            }
        }
    }

    private fun startAutoCycle() {
        autoCycleJob?.cancel()
        autoCycleJob = lifecycleScope.launch {
            var index = 0
            while (true) {
                delay(AUTO_CYCLE_INTERVAL_MS)
                index = (index + 1) % AUTO_CYCLE_TABS.size
                selectTab(AUTO_CYCLE_TABS[index])
            }
        }
    }

    private fun stopAutoCycle() {
        autoCycleJob?.cancel()
        autoCycleJob = null
        autoCycleResumeJob?.cancel()
        autoCycleResumeJob = null
    }

    /** Pauses the auto-cycle in response to a tap anywhere on screen ([onUserInteraction]),
     *  then restarts it after [AUTO_CYCLE_PAUSE_MS] of no further taps. */
    private fun pauseAutoCycle() {
        autoCycleJob?.cancel()
        autoCycleJob = null
        autoCycleResumeJob?.cancel()
        autoCycleResumeJob = lifecycleScope.launch {
            delay(AUTO_CYCLE_PAUSE_MS)
            autoCycleResumeJob = null
            if (AppSettings.getIdlePanel(this@MainActivity) == IdlePanel.CYCLE) {
                resetWeatherToNow()
                startAutoCycle()
            } else {
                applyIdlePanel()
            }
        }
    }

    /** Re-renders whichever chart-based panel is currently open, so its data doesn't go
     *  stale while left visible. News/Forecast already self-refresh via [observeState] above. */
    private fun refreshOpenPanelIfNeeded() {
        when (currentInfoPanel) {
            InfoPanelView.SENSOR_GRAPHS -> refreshSensorGraphs()
            InfoPanelView.SENSOR_CHART -> activeSensorHistoryId?.let { refreshSensorChart(it) }
            InfoPanelView.FORECAST -> refreshForecastPanel()
            InfoPanelView.RIVERS -> refreshRiverGraphs()
            InfoPanelView.NEST -> refreshNestPanel(force = false)
            else -> Unit
        }
    }

    private fun bindLiveWeather(state: UiState) {
        val conditions = state.currentWeather
        // A raw exception message (e.g. a connect-timeout string) must never land in this
        // 44sp display - stale data is treated the same as no data rather than shown as if live.
        val isStale = conditions != null &&
            System.currentTimeMillis() - conditions.observedAtMillis > STALE_WEATHER_THRESHOLD_MS
        val liveConditions = conditions.takeUnless { isStale }

        // No live reading (never loaded, or stale past the threshold above): rather than a
        // status message crammed into this 44sp display (it doesn't fit and reads as a
        // truncated fragment), hide the temperature entirely and swap the icon for the
        // "Not Available" art - same fallback already used for an unrecognized condition code.
        binding.currentTempText.visibility = if (liveConditions != null) View.VISIBLE else View.GONE
        binding.tempTrendText.visibility = if (liveConditions != null) View.VISIBLE else View.GONE
        binding.tempTrend4hText.visibility = if (liveConditions != null) View.VISIBLE else View.GONE
        binding.currentTempText.text = liveConditions?.temperatureF?.roundToInt()?.let { "$it°F" } ?: ""
        binding.tempTrendText.text = if (liveConditions != null) formatSignedDelta(state.tempTrendNextHourF, "°F/+1hr") else ""
        binding.tempTrend4hText.text = if (liveConditions != null) formatSignedDelta(state.tempTrendNext4HourF, "°F/+4hr") else ""

        // No live reading (never loaded, or stale past the threshold above): hide the whole
        // data grid instead of filling it with "--" placeholders - a wall of dashes reads as
        // data that's technically present but empty, when what's actually true is "unavailable."
        binding.weatherDetailsGrid.visibility = if (liveConditions != null) View.VISIBLE else View.GONE
        if (liveConditions != null) {
            binding.weatherIcon.setWeatherIcon(liveConditions.iconKey, liveConditions.observedAtMillis)
            setWeatherBackground(liveConditions.iconKey, liveConditions.windSpeedMph)
            binding.conditionValueText.text = liveConditions.conditionText
            binding.humidityValueText.text = liveConditions.humidityPct?.roundToInt()?.let { "$it%" } ?: "--"
            setWindSpeedDirectionRowVisible(true)
            setWindSpeed(liveConditions.windSpeedMph)
            binding.windDirectionValueText.text = formatWindDirection(liveConditions.windDirectionDeg)
            setPrecipitation(liveConditions.precipitationIn, System.currentTimeMillis())
            binding.pressureValueText.text = formatPressure(liveConditions.pressureInHg, state.pressureTrend6hInHg)
        } else {
            binding.weatherIcon.setWeatherIcon(WX_NONE, System.currentTimeMillis())
        }

        val extremes = state.dailyExtremes
        binding.tempHighValueText.text = formatExtreme(extremes.tempHighF, "°F")
        binding.tempLowValueText.text = formatExtreme(extremes.tempLowF, "°F")
        binding.windHighValueText.text = formatExtreme(extremes.windHighMph, " mph")
        binding.windLowValueText.text = formatExtreme(extremes.windLowMph, " mph")

        val historicalAverage = state.historicalTempAverage
        updateLastYearLabel()
        bindLastYearRow(historicalAverage?.avgLowF, historicalAverage?.avgHighF)
    }

    /**
     * The lyMax/lyMinValueText fields mean different things depending on the active weather
     * source: Open-Meteo backs them with last year's real observed average
     * ([com.landenlabs.homewx.weather.openmeteo.OpenMeteoWeatherProvider.getHistoricalDailyAverage]),
     * while WxData backs them with a 10-30 year NCDC climate normal for the same calendar days
     * ([com.landenlabs.homewx.weather.wxdata.WxDataWeatherProvider.getHistoricalDailyAverage]) -
     * different statistics, so the label switches to stay honest about which one is showing.
     */
    private fun updateLastYearLabel() {
        val isNormal = WeatherSourceConfig.getActiveSource(this) == WeatherSourceId.WXDATA
        if (binding.lyMaxLabelText != null) {
            binding.lyMaxLabelText?.setText(if (isNormal) R.string.wx_lbl_normal_max else R.string.wx_lbl_ly_max)
            binding.lyMinLabelText.setText(if (isNormal) R.string.wx_lbl_normal_min else R.string.wx_lbl_ly_min)
        } else {
            binding.lyMinLabelText.setText(if (isNormal) R.string.wx_lbl_normal else R.string.wx_lbl_ly)
        }
    }

    /**
     * Portrait/sw720dp-land's 4-column grid has separate lyMinLabelText/lyMaxLabelText rows
     * (see [updateLastYearLabel]) so min and max show side by side already; the single-column
     * landscape layouts drop the max row entirely and fold both values into lyMinValueText as
     * "<min>/<max>" instead - lyMaxValueText is null there (view absent from that layout).
     */
    private fun bindLastYearRow(lowF: Double?, highF: Double?) {
        val lowText = lowF?.roundToInt()?.let { "$it°F" } ?: "--"
        val highText = highF?.roundToInt()?.let { "$it°F" } ?: "--"
        if (binding.lyMaxValueText != null) {
            binding.lyMinValueText.text = lowText
            binding.lyMaxValueText?.text = highText
        } else {
            binding.lyMinValueText.text = if (lowF == null && highF == null) "--" else "$lowText/$highText"
        }
    }

    /** Current wind speed/direction only means something for an actual observation (live or a
     *  past point) - a forecast day has no single "current" wind, just the low/high/average
     *  already shown elsewhere, so [bindForecastWeather] hides this row instead of filling it
     *  with an average speed and an always-"--" direction. */
    private fun setWindSpeedDirectionRowVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        binding.windSpeedLabelText.visibility = visibility
        binding.windSpeedValueText.visibility = visibility
        binding.windDirectionLabelText.visibility = visibility
        binding.windDirectionValueText.visibility = visibility
    }

    private fun bindSnapshotWeather(snapshot: DailySnapshot) {
        // [bindLiveWeather] hides this grid when there's no live reading - undo that here since
        // a snapshot always has at least placeholder values worth showing.
        binding.weatherDetailsGrid.visibility = View.VISIBLE
        binding.weatherIcon.setWeatherIcon(snapshot.iconKey, snapshot.dayStartMillis)
        setWeatherBackground(snapshot.iconKey ?: WX_NONE, snapshot.windSpeedMph)
        binding.currentTempText.text = snapshot.tempF?.roundToInt()?.let { "$it°F" } ?: "--"
        binding.tempTrendText.text = ""
        binding.conditionValueText.text = snapshot.conditionText ?: "--"
        binding.humidityValueText.text = snapshot.humidityPct?.roundToInt()?.let { "$it%" } ?: "--"
        setWindSpeedDirectionRowVisible(true)
        setWindSpeed(snapshot.windSpeedMph)
        binding.windDirectionValueText.text = formatWindDirection(snapshot.windDirectionDeg)
        setPrecipitation(snapshot.precipitationIn, snapshot.dayStartMillis)
        binding.pressureValueText.text = snapshot.pressureInHg?.let { "%.2f in".format(it) } ?: "--"
        binding.tempHighValueText.text = formatExtreme(toExtreme(snapshot.tempHighF, snapshot.tempHighAtMillis), "°F")
        binding.tempLowValueText.text = formatExtreme(toExtreme(snapshot.tempLowF, snapshot.tempLowAtMillis), "°F")
        binding.windHighValueText.text = formatExtreme(toExtreme(snapshot.windHighMph, snapshot.windHighAtMillis), " mph")
        binding.windLowValueText.text = formatExtreme(toExtreme(snapshot.windLowMph, snapshot.windLowAtMillis), " mph")
        updateLastYearLabel()
        bindLastYearRow(snapshot.lyAvgLowF, snapshot.lyAvgHighF)
    }

    /** Only the weather provider's own forecast fields are used here - no sensor override, unlike [bindLiveWeather]. */
    private fun bindForecastWeather(entry: DailyForecastEntry) {
        // See [bindSnapshotWeather] - same undo of [bindLiveWeather]'s no-data grid hiding.
        binding.weatherDetailsGrid.visibility = View.VISIBLE
        binding.weatherIcon.setWeatherIcon(entry.iconKey, entry.dateMillis)
        setWeatherBackground(entry.iconKey, windSpeedMph = null)
        binding.currentTempText.text = entry.highF?.roundToInt()?.let { "$it°F" } ?: "--"
        binding.tempTrendText.text = entry.lowF?.roundToInt()?.let { "Low $it°F" } ?: ""
        binding.conditionValueText.text = entry.conditionText
        binding.humidityValueText.text = entry.humidityAvgPct?.roundToInt()?.let { "$it%" } ?: "--"
        setWindSpeedDirectionRowVisible(false)
        // With a time (WxData): "60% (3pm)", matching the current-conditions extremes' style.
        // Without one (Open-Meteo, which has no per-hour timestamp for this): plain "60%".
        binding.precipitationValueText.text = toExtreme(entry.precipitationChancePct?.toDouble(), entry.precipitationChanceAtMillis)
            ?.let { formatExtreme(it, "%") }
            ?: entry.precipitationChancePct?.let { "$it%" } ?: "--"
        binding.precipitationValueText.setTypeface(null, Typeface.NORMAL)
        binding.pressureValueText.text = entry.pressureAtNoonInHg?.let { "%.2f in".format(it) } ?: "--"
        binding.tempHighValueText.text = entry.highF?.roundToInt()?.let { "$it°F" } ?: "--"
        binding.tempLowValueText.text = entry.lowF?.roundToInt()?.let { "$it°F" } ?: "--"
        binding.windHighValueText.text = toExtreme(entry.windMaxMph, entry.windMaxAtMillis)
            ?.let { formatExtreme(it, " mph") }
            ?: entry.windMaxMph?.roundToInt()?.let { "$it mph" } ?: "--"
        binding.windLowValueText.text = entry.windMinMph?.roundToInt()?.let { "$it mph" } ?: "--"
        updateLastYearLabel()
        bindLastYearRow(entry.normalLowF, entry.normalHighF)
    }

    /** A tapped "Past" card - [WeatherMetricsPoint] only carries temp/wind/precip/pressure/icon
     *  (recorded per-poll history, not a full conditions snapshot), so condition/humidity/wind
     *  direction and the high-low/normal rows - none of which this data has - show "--" rather
     *  than something misleading. */
    private fun bindPastPoint(point: WeatherMetricsPoint) {
        // See [bindSnapshotWeather] - same undo of [bindLiveWeather]'s no-data grid hiding.
        binding.weatherDetailsGrid.visibility = View.VISIBLE
        binding.weatherIcon.setWeatherIcon(point.iconKey, point.timestampMillis)
        setWeatherBackground(point.iconKey ?: WX_NONE, point.windSpeedMph)
        binding.currentTempText.text = point.temperatureF?.roundToInt()?.let { "$it°F" } ?: "--"
        binding.tempTrendText.text = ""
        binding.tempTrend4hText.text = ""
        binding.conditionValueText.text = "--"
        binding.humidityValueText.text = "--"
        setWindSpeedDirectionRowVisible(true)
        setWindSpeed(point.windSpeedMph)
        binding.windDirectionValueText.text = "--"
        setPrecipitation(point.precipitationIn, point.timestampMillis)
        binding.pressureValueText.text = point.pressureInHg?.let { "%.2f in".format(it) } ?: "--"
        binding.tempHighValueText.text = "--"
        binding.tempLowValueText.text = "--"
        binding.windHighValueText.text = "--"
        binding.windLowValueText.text = "--"
        updateLastYearLabel()
        bindLastYearRow(null, null)
    }

    private fun toExtreme(value: Double?, atMillis: Long?): DailyExtreme? =
        if (value != null && atMillis != null) DailyExtreme(value, atMillis) else null

    private fun forecastEntryForOffset(offsetDays: Int): DailyForecastEntry? {
        val targetDayMillis = startOfDay(System.currentTimeMillis()) + offsetDays * DAY_MILLIS
        return latestForecast?.daily?.firstOrNull { isSameDay(it.dateMillis, targetDayMillis) }
    }

    private fun goToOlderDay() {
        cancelForecastPreviewRevert()
        viewingPastPoint = null
        viewingDayOffset -= 1
        loadViewedDay()
    }

    private fun goToNewerDay() {
        val nextOffset = viewingDayOffset + 1
        if (nextOffset > 0 && forecastEntryForOffset(nextOffset) == null) {
            Toast.makeText(this, "No forecast data available", Toast.LENGTH_SHORT).show()
            return
        }
        cancelForecastPreviewRevert()
        viewingPastPoint = null
        viewingDayOffset = nextOffset
        loadViewedDay()
    }

    /** A "Daily" card tapped in the forecast panel - reuses the same [viewingDayOffset]/
     *  [loadViewedDay] plumbing swiping the weather panel uses, so it renders identically to
     *  swiping to that day, but additionally arms the 10-minute auto-revert since (unlike a
     *  swipe) a card tap is a passing "peek" rather than deliberate day-by-day navigation. */
    private fun showTappedForecastDay(entry: DailyForecastEntry) {
        viewingPastPoint = null
        viewingDayOffset = ((startOfDay(entry.dateMillis) - startOfDay(System.currentTimeMillis())) / DAY_MILLIS).toInt()
        loadViewedDay()
        scheduleForecastPreviewRevert()
    }

    /** A "Past" card tapped in the forecast panel - a specific recorded instant, not a whole
     *  calendar day, so it's shown via [viewingPastPoint] instead of [viewingDayOffset]. Same
     *  auto-revert as [showTappedForecastDay]. */
    private fun showTappedPastPoint(point: WeatherMetricsPoint) {
        viewingDayOffset = 0
        viewingPastPoint = point
        bindPastPoint(point)
        binding.weatherDateTimeText.text = "${weatherDateTimeFormat.format(Date(point.timestampMillis))} (recorded)"
        updateWeatherDateTimeBackground()
        updateDayTimeline()
        scheduleForecastPreviewRevert()
    }

    /** (Re)starts the countdown back to live weather; [onUserInteraction] calls this again on
     *  every touch anywhere in the app while it's running, so it only actually fires after
     *  [FORECAST_PREVIEW_TIMEOUT_MS] with no interaction at all. */
    private fun scheduleForecastPreviewRevert() {
        forecastPreviewRevertJob?.cancel()
        forecastPreviewRevertJob = lifecycleScope.launch {
            delay(FORECAST_PREVIEW_TIMEOUT_MS)
            forecastPreviewRevertJob = null
            viewingPastPoint = null
            viewingDayOffset = 0
            loadViewedDay()
        }
    }

    /** Part of every idle action: drops any swiped-to past/forecast day or tapped Past/Daily
     *  preview so the weather panel shows live "now" weather again. No-op when already live. */
    private fun resetWeatherToNow() {
        cancelForecastPreviewRevert()
        if (viewingDayOffset == 0 && viewingPastPoint == null) return
        viewingPastPoint = null
        viewingDayOffset = 0
        loadViewedDay()
    }

    private fun cancelForecastPreviewRevert() {
        forecastPreviewRevertJob?.cancel()
        forecastPreviewRevertJob = null
    }

    private fun loadViewedDay() {
        if (viewingDayOffset == 0) {
            bindLiveWeather(AppState.uiState.value)
            binding.weatherDateTimeText.text = weatherDateTimeFormat.format(Date())
            updateWeatherDateTimeBackground()
            updateDayTimeline()
            return
        }
        val dayMillis = startOfDay(System.currentTimeMillis()) + viewingDayOffset * DAY_MILLIS
        if (viewingDayOffset > 0) {
            val entry = forecastEntryForOffset(viewingDayOffset)
            if (entry == null) {
                Toast.makeText(this, "No forecast data available", Toast.LENGTH_SHORT).show()
                viewingDayOffset -= 1
                return
            }
            bindForecastWeather(entry)
            binding.weatherDateTimeText.text = "${historicalDayFormat.format(Date(dayMillis))} (forecast)"
            updateWeatherDateTimeBackground()
            updateDayTimeline()
            return
        }
        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) { dailySnapshotStore.getSnapshot(dayMillis) }
            if (snapshot == null) {
                // Nothing saved that far back yet - bounce back to the nearest day that has data.
                Toast.makeText(this@MainActivity, "No saved data for that day yet", Toast.LENGTH_SHORT).show()
                viewingDayOffset += 1
                return@launch
            }
            bindSnapshotWeather(snapshot)
            binding.weatherDateTimeText.text = historicalDayFormat.format(Date(dayMillis))
            updateWeatherDateTimeBackground()
            updateDayTimeline()
        }
    }

    /** Red overrides the current/forecast/past mode color whenever the device is offline or the
     *  most recent fetch failed on any of the network-backed endpoints (weather, sensors, or
     *  rivers if enabled), so the title row itself flags the problem instead of only the
     *  (larger, easier-to-miss) tab bar - and instead of dumping the raw error into the weather
     *  display. Every one of these fields is cleared back to null on that endpoint's very next
     *  successful poll (see HomeWxMonitorService), so this reverts to the normal background on
     *  its own the moment everything is healthy again - no separate "recovered" step needed. */
    private fun updateWeatherDateTimeBackground(state: UiState = AppState.uiState.value) {
        val riversFailing = RiverGaugeSettings.isEnabled(this) && state.riverError != null
        val networkFailing = !state.networkReachable ||
            state.weatherError != null ||
            state.lastError != null ||
            riversFailing
        val colorRes = if (networkFailing) {
            R.color.red
        } else when {
            viewingPastPoint != null -> R.color.weather_title_bg_past
            viewingDayOffset > 0 -> R.color.weather_title_bg_forecast
            viewingDayOffset < 0 -> R.color.weather_title_bg_past
            else -> R.color.weather_title_bg_current
        }
        binding.weatherDateTimeText.setBackgroundColor(getColor(colorRes))
    }

    private fun formatSignedDelta(delta: Double?, unit: String): String =
        delta?.roundToInt()?.let { "%+d%s".format(it, unit) } ?: ""

    private fun formatWindDirection(degrees: Double?): String {
        if (degrees == null) return "--"
        val directions = listOf(
            "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"
        )
        val index = ((degrees / 22.5) + 0.5).toInt().mod(directions.size)
        return "${directions[index]} (${degrees.roundToInt()}°)"
    }

    private fun formatPressure(pressureInHg: Double?, trend6hInHg: Double?): CharSequence {
        val pressure = pressureInHg?.let { "%.2f in".format(it) } ?: "--"
        val trend = trend6hInHg?.let { " (%+.2f)".format(it) }.orEmpty()
        return shrinkParenthetical("$pressure$trend")
    }

    private fun formatExtreme(extreme: DailyExtreme?, unit: String): CharSequence {
        if (extreme == null) return "--"
        val hour = hourOnlyFormat.format(Date(extreme.atMillis))
        return shrinkParenthetical("${extreme.value.roundToInt()}$unit ($hour)")
    }

    /** Wind speed emphasis: bold from 10 mph, bold + light red from 20 mph. */
    private fun setWindSpeed(mph: Double?) {
        val tv = binding.windSpeedValueText
        tv.text = mph?.roundToInt()?.let { "$it mph" } ?: "--"
        tv.setTypeface(null, if (mph != null && mph > 10) Typeface.BOLD else Typeface.NORMAL)
        tv.setTextColor(ContextCompat.getColor(this, if (mph != null && mph >= 20) R.color.wind_strong else R.color.text_primary))
    }

    /** Measured precipitation amounts (not the forecast-chance fallback) are bold when non-zero. */
    private fun setPrecipitation(precipitationIn: Double?, forDayMillis: Long) {
        val tv = binding.precipitationValueText
        tv.text = formatPrecipitation(precipitationIn, forDayMillis)
        tv.setTypeface(null, if (precipitationIn != null && precipitationIn > 0) Typeface.BOLD else Typeface.NORMAL)
    }

    /** Rain actually falling is more informative than a forecast guess, so a non-zero measured
     *  amount wins; otherwise neither provider exposes a real "chance right now", so this falls
     *  back to the highest hourly chance of rain forecast for [forDayMillis]'s calendar day. */
    private fun formatPrecipitation(precipitationIn: Double?, forDayMillis: Long): String {
        if (precipitationIn != null && precipitationIn > 0) return "%.2f in".format(precipitationIn)
        val maxChancePct = latestForecast?.hourly
            ?.filter { isSameDay(it.timeMillis, forDayMillis) }
            ?.mapNotNull { it.precipitationChancePct }
            ?.maxOrNull()
        return maxChancePct?.let { "$it%" } ?: "--"
    }

    /** Renders a trailing "(...)" annotation at 75% of the surrounding text size. */
    private fun shrinkParenthetical(text: String): CharSequence {
        val start = text.indexOf('(')
        val end = text.indexOf(')', start.coerceAtLeast(0))
        if (start == -1 || end == -1) return text
        return SpannableString(text).apply {
            setSpan(RelativeSizeSpan(0.75f), start, end + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun showInfoPanel(panel: InfoPanelView) {
        if (rainHoldActive && !rainHoldSwitching && panel != InfoPanelView.RADAR) {
            // Someone manually changed the panel: release the hold and don't re-enter it until
            // the forecast has gone dry once.
            rainHoldActive = false
            rainHoldDismissed = true
        }
        val previousInfoPanel = currentInfoPanel
        currentInfoPanel = panel
        newsPanel.root.visibility = if (panel == InfoPanelView.NEWS) View.VISIBLE else View.GONE
        sensorChartPanel.root.visibility = if (panel == InfoPanelView.SENSOR_CHART) View.VISIBLE else View.GONE
        articlePanel.root.visibility = if (panel == InfoPanelView.ARTICLE) View.VISIBLE else View.GONE
        forecastPanel.root.visibility = if (panel == InfoPanelView.FORECAST) View.VISIBLE else View.GONE
        sensorGraphsPanel.root.visibility = if (panel == InfoPanelView.SENSOR_GRAPHS) View.VISIBLE else View.GONE
        radarPanel.root.visibility = if (panel == InfoPanelView.RADAR) View.VISIBLE else View.GONE
        riverGraphsPanel.root.visibility = if (panel == InfoPanelView.RIVERS) View.VISIBLE else View.GONE
        nestPanel.root.visibility = if (panel == InfoPanelView.NEST) View.VISIBLE else View.GONE
        if (panel != InfoPanelView.RADAR) radarPanel.stopAnimation()
        when (panel) {
            InfoPanelView.FORECAST -> forecastPanel.resetGraphView()
            InfoPanelView.SENSOR_CHART -> sensorChartPanel.resetView()
            InfoPanelView.SENSOR_GRAPHS -> sensorGraphsPanel.resetView()
            InfoPanelView.RIVERS -> riverGraphsPanel.resetView()
            InfoPanelView.NEST -> nestPanel.resetView()
            // Only on actually opening the map, not a re-select while it's already showing.
            InfoPanelView.RADAR -> if (previousInfoPanel != InfoPanelView.RADAR) radarPanel.showLayerPicker()
            else -> Unit
        }
        updateTabSelection(panel)
    }

    /** Tints whichever of the five tab bar icons matches [panel]; SENSOR_CHART/ARTICLE aren't
     *  tabs, so none of the five show selected while either of those is showing. */
    private fun updateTabSelection(panel: InfoPanelView) {
        val selectedColor = getColor(R.color.accent_cool)
        val unselectedColor = getColor(R.color.text_secondary)
        binding.infoPanelTabBar.newsTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.NEWS) selectedColor else unselectedColor)
        binding.infoPanelTabBar.forecastTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.FORECAST) selectedColor else unselectedColor)
        binding.infoPanelTabBar.sensorGraphsTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.SENSOR_GRAPHS) selectedColor else unselectedColor)
        binding.infoPanelTabBar.radarTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.RADAR) selectedColor else unselectedColor)
        binding.infoPanelTabBar.riversTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.RIVERS) selectedColor else unselectedColor)
        binding.infoPanelTabBar.nestTabButton.imageTintList =
            ColorStateList.valueOf(if (panel == InfoPanelView.NEST) selectedColor else unselectedColor)
    }

    /** Switches the info panel to [panel]. Tab-bar taps pause the auto-cycle via [onUserInteraction]
     *  rather than this function - it's also called by the auto-cycle timer itself. */
    private fun selectTab(panel: InfoPanelView) {
        activeSensorHistoryId = null
        showInfoPanel(panel)
        when (panel) {
            InfoPanelView.SENSOR_GRAPHS -> refreshSensorGraphs()
            InfoPanelView.FORECAST -> refreshForecastPanel()
            InfoPanelView.RADAR -> radarPanel.refresh()
            InfoPanelView.RIVERS -> refreshRiverGraphs()
            InfoPanelView.NEST -> refreshNestPanel(force = true)
            else -> Unit
        }
    }

    private fun showSensorHistory(reading: SensorReading) {
        if (currentInfoPanel == InfoPanelView.SENSOR_CHART && activeSensorHistoryId == reading.id) {
            // Tapping the same row again closes the chart and returns to the news panel.
            activeSensorHistoryId = null
            showInfoPanel(InfoPanelView.NEWS)
            return
        }
        activeSensorHistoryId = reading.id
        showInfoPanel(InfoPanelView.SENSOR_CHART)
        refreshSensorChart(reading.id)
    }

    private fun refreshSensorChart(sensorId: String) {
        // Live values (and the room name, in case it's since changed in Settings) refresh
        // synchronously from the current state; the history plot needs an async DB read.
        visibleSensors(AppState.uiState.value.sensors).firstOrNull { it.id == sensorId }?.let { reading ->
            sensorChartPanel.setSensor(reading.roomName, reading.tempF, reading.humidityPct)
        }
        lifecycleScope.launch {
            val sinceMillis = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(48)
            val history = withContext(Dispatchers.IO) {
                sensorHistoryStore.getHistorySince(sensorId, sinceMillis)
            }
            // The sensor may no longer be the active one if the user already switched to a
            // different sensor (or closed the chart) before this returned.
            if (activeSensorHistoryId == sensorId) {
                val tempPoints = history.mapNotNull { point -> point.tempF?.let { point.timestampMillis to it } }
                val humidityPoints = history.mapNotNull { point -> point.humidityPct?.let { point.timestampMillis to it } }
                sensorChartPanel.render(tempPoints, humidityPoints)
            }
        }
    }

    /** Forecast panel's "Past" range shows the same recorded weather-metrics history the old
     *  top-level graphs tab used to - fetched here regardless of which of its 3 sub-tabs is
     *  currently showing, same as [latestForecast] already is. Older days beyond the short-term
     *  detail buffer are backfilled from the permanent one-sample-per-day archive, so "Past" isn't
     *  limited to the last 48h even though the fine-grained buffer is. */
    private fun refreshForecastPanel() {
        val forecast = latestForecast ?: return
        lifecycleScope.launch {
            val sinceMillis = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(48)
            val todayStart = startOfDay(System.currentTimeMillis())
            val pastPoints = withContext(Dispatchers.IO) {
                val dailyPoints = weatherMetricsHistoryStore.getDailyHistoryBefore(sinceMillis)
                val recentPoints = weatherMetricsHistoryStore.getHistorySince(sinceMillis)
                dailyPoints + recentPoints
            }
            // The last 7 recorded days - the Daily table's past rows (see buildDailyTableRows).
            val recentDailySnapshots = withContext(Dispatchers.IO) {
                listOf(7L, 6L, 5L, 4L, 3L, 2L, 1L).mapNotNull { daysAgo -> dailySnapshotStore.getSnapshot(todayStart - daysAgo * DAY_MILLIS) }
            }
            if (currentInfoPanel != InfoPanelView.FORECAST) return@launch
            forecastPanel.render(forecast, pastPoints, recentDailySnapshots)
        }
    }

    /** One temperature chart per sensor currently shown in the SENSORS list (i.e. not hidden
     *  via settings) - mirrors [visibleSensors]'s filtering so the graphs match the list. */
    private fun refreshSensorGraphs() {
        val sensors = visibleSensors(AppState.uiState.value.sensors)
        sensorGraphsPanel.setSensors(sensors)
        lifecycleScope.launch {
            // Fetches everything the store has retained (not just 48h) - SensorGraphsPanel does
            // its own client-side trim to the radio-selected period, and needs the full history
            // on hand to know whether more than 48h exists at all.
            sensors.forEach { sensor ->
                val history = withContext(Dispatchers.IO) {
                    sensorHistoryStore.getHistorySince(sensor.id, 0L)
                }
                val tempPoints = history.mapNotNull { point -> point.tempF?.let { point.timestampMillis to it } }
                val humidityPoints = history.mapNotNull { point -> point.humidityPct?.let { point.timestampMillis to it } }
                if (currentInfoPanel != InfoPanelView.SENSOR_GRAPHS) return@launch
                sensorGraphsPanel.render(sensor.id, tempPoints, humidityPoints)
            }
        }
    }

    /** One chart per currently-selected river gauge (Settings > Rivers), mirroring
     *  [refreshSensorGraphs]. Current values come from [AppState] (already in memory); history
     *  needs an async DB read per gauge. */
    private fun refreshRiverGraphs() {
        // Feature switched off counts as "no gauges" - the panel then shows its setup message.
        val selected = if (RiverGaugeSettings.isEnabled(this)) RiverGaugeSettings.getSelectedGauges(this) else emptyList()
        val gauges = selected.map { gauge ->
            RiverGaugeSettings.getGaugeLabel(this, gauge.siteId)?.let { gauge.copy(name = it) } ?: gauge
        }
        riverGraphsPanel.setGauges(gauges, AppState.uiState.value.riverReadings)
        lifecycleScope.launch {
            val sinceMillis = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(48)
            gauges.forEach { gauge ->
                val history = withContext(Dispatchers.IO) {
                    riverHistoryStore.getHistorySince(gauge.siteId, sinceMillis)
                }
                val levelPoints = history.mapNotNull { point -> point.gageHeightFt?.let { point.timestampMillis to it } }
                val flowPoints = history.mapNotNull { point -> point.dischargeCfs?.let { point.timestampMillis to it } }
                if (currentInfoPanel != InfoPanelView.RIVERS) return@launch
                riverGraphsPanel.render(gauge.siteId, levelPoints, flowPoints)
            }
        }
    }

    /** Nest tab: the first thermostat's live reading from [AppState] plus its full recorded history
     *  (async DB read). [force] = tab just opened; otherwise only redraws when a new poll landed. */
    private fun refreshNestPanel(force: Boolean) {
        val state = AppState.uiState.value
        val pollKey = state.nestUpdatedAtMillis to state.nestError
        if (!force && nestRenderedFor == pollKey) return
        nestRenderedFor = pollKey
        val thermostat = state.nestThermostats.firstOrNull()
        lifecycleScope.launch {
            val samples = withContext(Dispatchers.IO) {
                // Before this run's first poll there is no live reading yet - fall back to the
                // device recorded most recently so the chart still shows history.
                val deviceName = thermostat?.name ?: nestHistoryStore.getLatestDeviceName()
                deviceName?.let { nestHistoryStore.getHistorySince(it, 0L) } ?: emptyList()
            }
            if (currentInfoPanel != InfoPanelView.NEST) return@launch
            nestPanel.render(thermostat, samples, state.currentWeather?.feelsLikeF, state.nestError)
        }
    }

    private fun startClock() {
        lifecycleScope.launch {
            while (true) {
                if (viewingDayOffset == 0) {
                    binding.weatherDateTimeText.text = weatherDateTimeFormat.format(Date())
                }
                updateDayTimeline()
                updateSensorsTitle()
                delay(30_000L)
            }
        }
    }

    /** Sets the weather panel's background for a condition: one of the user's own images for it
     *  (see [UserBackgroundImages]) when a folder is configured and has a match, else the built-in
     *  photo. Called on every state tick, so it does nothing when the right image is already up. */
    private fun setWeatherBackground(iconKey: String, windSpeedMph: Double?) {
        lastBackgroundIconKey = iconKey
        lastBackgroundWindMph = windSpeedMph
        val background = weatherBackground(iconKey, windSpeedMph)
        val userImage = userBackgrounds.pick(background, System.currentTimeMillis())
        if (userImage == null) {
            backgroundLoadJob?.cancel()
            loadingBackground = null
            if (shownBackground != background.res) {
                binding.weatherBackgroundImage.setImageResource(background.res)
                shownBackground = background.res
            }
            return
        }
        if (userImage == shownBackground || userImage == loadingBackground) return
        backgroundLoadJob?.cancel()
        loadingBackground = userImage
        backgroundLoadJob = lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { userBackgrounds.decode(userImage, BACKGROUND_MAX_PX) }
            loadingBackground = null
            if (bitmap != null) {
                binding.weatherBackgroundImage.setImageBitmap(bitmap)
                shownBackground = userImage
            } else {
                // Unreadable (deleted, or access revoked): stop using it and show the next choice.
                userBackgrounds.drop(userImage)
                setWeatherBackground(iconKey, windSpeedMph)
            }
        }
    }

    /** Opens Settings with the weather panel's current size, which its background-images Help
     *  link puts on the help page (Settings can't measure a view in this activity). */
    private fun openSettings() {
        val panel = binding.weatherBackgroundImage
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_PANEL_WIDTH, panel.width)
                .putExtra(SettingsActivity.EXTRA_PANEL_HEIGHT, panel.height)
                .putExtra(
                    SettingsActivity.EXTRA_PANEL_LANDSCAPE,
                    resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                )
        )
    }

    /** Re-reads the folder chosen in Settings (files may have been added or removed) and re-applies
     *  the current background. */
    private fun reloadUserBackgrounds() {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { userBackgrounds.reload(AppSettings.getBackgroundFolder(this@MainActivity)) }
            lastBackgroundIconKey?.let { setWeatherBackground(it, lastBackgroundWindMph) }
        }
    }

    /** Shows or hides the sensor rows to match the saved state. On tablets the weather image
     *  grows into / gives up the freed space. On phones (layouts with [ActivityMainBinding.weatherScroll])
     *  with [animate] set (a tap on the SENSORS header), expanding scrolls down so the rows push
     *  the weather image up, and collapsing scrolls the image back down before the rows go. */
    private fun applySensorsCollapsed(animate: Boolean = false) {
        val collapsed = AppSettings.isSensorsCollapsed(this)
        val rows = binding.sensorRecyclerView
        val scroll = binding.weatherScroll
        val content = binding.weatherScrollContent
        pendingSensorRowsHide?.let { rows.removeCallbacks(it) }
        pendingSensorRowsHide = null
        if (!animate || scroll == null || content == null) {
            rows.visibility = if (collapsed) View.GONE else View.VISIBLE
        } else if (collapsed) {
            // Scroll first, hide after: dropping the rows straight away would shrink the content
            // to fit the viewport and snap the image back down with no motion.
            scroll.smoothScrollTo(0, 0, SENSOR_SCROLL_MS)
            val hide = Runnable {
                rows.visibility = View.GONE
                pendingSensorRowsHide = null
            }
            pendingSensorRowsHide = hide
            rows.postDelayed(hide, SENSOR_SCROLL_MS.toLong())
        } else {
            rows.visibility = View.VISIBLE
            // Max scroll once the rows are laid out - smoothScrollTo clamps to it anyway.
            content.doOnNextLayout { scroll.smoothScrollTo(0, it.height, SENSOR_SCROLL_MS) }
        }
        updateSensorsTitle()
    }

    /** Pending "hide the sensor rows" from a phone collapse, waiting on its scroll-down animation. */
    private var pendingSensorRowsHide: Runnable? = null

    /** Phone layouts only (no-op on tablets, whose layouts have no weatherScroll): keeps
     *  weatherBlock at least as tall as the scroll area minus the sensor header (divider,
     *  SENSORS title, error line), so with the rows collapsed the weather block fills the pane
     *  exactly as the tablet layout's image does, and expanded rows add scrollable height below
     *  it instead of squeezing it. */
    private fun setupPhoneWeatherScroll() {
        val scroll = binding.weatherScroll ?: return
        val content = binding.weatherScrollContent ?: return
        val block = binding.weatherBlock ?: return
        fun View.outerHeight(): Int {
            if (visibility == View.GONE) return 0
            val lp = layoutParams as ViewGroup.MarginLayoutParams
            return height + lp.topMargin + lp.bottomMargin
        }
        val fit = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val header = binding.topDivider.outerHeight() + binding.sensorsTitleText.outerHeight() +
                binding.sensorErrorText.outerHeight()
            val wanted = (scroll.height - header).coerceAtLeast(0)
            // Posted: changing minHeight requests a layout, which isn't allowed mid-layout pass.
            if (scroll.height > 0 && block.minHeight != wanted) scroll.post { block.minHeight = wanted }
        }
        scroll.addOnLayoutChangeListener(fit)
        content.addOnLayoutChangeListener(fit)
    }

    private fun updateSensorsTitle() {
        val updatedAt = sensorsUpdatedAtMillis
        val suffix = if (updatedAt == null) {
            ""
        } else {
            val elapsedMinutes = (System.currentTimeMillis() - updatedAt) / 60_000L
            if (elapsedMinutes < 1) " (just now)" else " ($elapsedMinutes min ago)"
        }
        val chevron = if (AppSettings.isSensorsCollapsed(this)) "▸" else "▾"
        binding.sensorsTitleText.text = "SENSORS$suffix  $chevron"
    }

    companion object {
        /** Longest side, in pixels, a user background is decoded to - larger photos are scaled down. */
        private const val BACKGROUND_MAX_PX = 2048
        /** Phone sensor expand/collapse scroll animation length. */
        private const val SENSOR_SCROLL_MS = 300
        private const val SWIPE_THRESHOLD_PX = 80
        /** Extra touch height above and below the thin day/night bar for its Sun & Moon popup. */
        private const val DAY_TIMELINE_TAP_SLOP_DP = 14
        private const val BADGE_TAP_SLOP_DP = 10
        private const val SOURCE_TOOLTIP_MS = 3_000L
        private const val BATTERY_SHOW_BELOW_PERCENT = 50
        private const val BATTERY_RED_BELOW_PERCENT = 25
        private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        private const val STALE_WEATHER_THRESHOLD_MS = 60 * 60 * 1000L
        private const val WAKE_OVERRIDE_DURATION_MS = 5 * 60 * 1000L
        private const val FORECAST_PREVIEW_TIMEOUT_MS = 10 * 60 * 1000L
        private const val REPORT_PANEL_TIMEOUT_MS = 3 * 60 * 1000L
        private const val RAIN_HOLD_PCT = 50
        private const val RAIN_HOLD_IDLE_MS = 60 * 1000L
        private const val AUTO_CYCLE_INTERVAL_MS = 5 * 60 * 1000L
        private const val AUTO_CYCLE_PAUSE_MS = 10 * 60 * 1000L
        private val AUTO_CYCLE_TABS = listOf(
            InfoPanelView.NEWS, InfoPanelView.FORECAST, InfoPanelView.SENSOR_GRAPHS
        )
    }
}

/** Which of the mutually-exclusive views is showing in the info panel. NEWS/FORECAST/
 *  SENSOR_GRAPHS/RADAR are the four tab bar destinations; SENSOR_CHART/ARTICLE are reached other
 *  ways (tapping a sensor row / a news item) and leave the tab bar showing nothing selected. */
private enum class InfoPanelView { NEWS, SENSOR_CHART, ARTICLE, FORECAST, SENSOR_GRAPHS, RADAR, RIVERS, NEST }
