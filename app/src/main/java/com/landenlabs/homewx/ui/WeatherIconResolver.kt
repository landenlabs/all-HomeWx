// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.landenlabs.homewx.R
import com.landenlabs.homewx.settings.AppSettings
import com.landenlabs.homewx.weather.MoonCalculator
import com.landenlabs.homewx.weather.MoonPhase

/**
 * TWC icon code (0-47) -> drawable. Several codes can point at the same image, and a target may
 * be a plain bitmap (wx_icon_NNd) or an `<animated-vector>` (wxa_*) - [setWeatherIcon] starts the
 * animation when it is one. Night keys use the same table, drawn over the moon's current phase -
 * see [weatherIconLayers].
 *
 * Codes with no dedicated art point at the closest code that has one (visual/semantic
 * similarity; e.g. a "Mostly Cloudy" day was saved as iconKey="wx_icon_27n" and used to fall
 * back to "Not Available" even though 27 is very common). Rare/severe codes with no reasonable
 * substitute (tornado, hurricane, ...) point at 44 "Not Available". Codes missing from the
 * table also fall back to 44.
 */
/*
private val ICON_CODE_DRAWABLES: HashMap<Int, Int> = hashMapOf(
    0 to R.drawable.wx_icon_44d,   // Tornado
    1 to R.drawable.wx_icon_44d,   // Tropical Storm
    2 to R.drawable.wx_icon_44d,   // Hurricane
    3 to R.drawable.wx_icon_04d,   // Strong Storms -> Thunderstorms
    4 to R.drawable.wx_icon_04d,   // Thunderstorms
    5 to R.drawable.wx_icon_16d,   // Rain/Snow -> Snow
    6 to R.drawable.wx_icon_10d,   // Rain/Sleet -> Freezing Rain
    7 to R.drawable.wx_icon_16d,   // Wintry Mix -> Snow
    8 to R.drawable.wx_icon_08d,   // Freezing Drizzle
    9 to R.drawable.wx_icon_09d,   // Drizzle
    10 to R.drawable.wx_icon_10d,  // Freezing Rain
    11 to R.drawable.wx_icon_11d,  // Showers
    12 to R.drawable.wx_icon_12d,  // Rain
    13 to R.drawable.wx_icon_13d,  // Flurries
    14 to R.drawable.wx_icon_14d,  // Snow Showers
    15 to R.drawable.wx_icon_16d,  // Blowing/Drifting Snow -> Snow
    16 to R.drawable.wx_icon_16d,  // Snow
    17 to R.drawable.wx_icon_04d,  // Hail -> Thunderstorms
    18 to R.drawable.wx_icon_10d,  // Sleet -> Freezing Rain
    19 to R.drawable.wx_icon_20d,  // Blowing Dust/Sandstorm -> Foggy
    20 to R.drawable.wx_icon_20d,  // Foggy
    21 to R.drawable.wx_icon_20d,  // Haze -> Foggy
    22 to R.drawable.wx_icon_20d,  // Smoke -> Foggy
    23 to R.drawable.wx_icon_44d,  // Breezy
    24 to R.drawable.wx_icon_44d,  // Windy
    25 to R.drawable.wx_icon_16d,  // Frigid/Ice Crystals -> Snow
    26 to R.drawable.wx_icon_26d,  // Cloudy
    27 to R.drawable.wx_icon_26d,  // Mostly Cloudy (Night) -> Cloudy
    28 to R.drawable.wx_icon_26d,  // Mostly Cloudy (Day) -> Cloudy
    29 to R.drawable.wx_icon_29d,  // Partly Cloudy (Night)
    30 to R.drawable.wx_icon_30d,  // Partly Cloudy (Day)
    31 to R.drawable.wx_icon_31d,  // Clear (Night)
    32 to R.drawable.f,  // Sunny
    33 to R.drawable.wx_icon_33d,  // Fair/Mostly Clear (Night)
    34 to R.drawable.wx_icon_34d,  // Fair/Mostly Sunny (Day)
    35 to R.drawable.wx_icon_12d,  // Mixed Rain/Hail -> Rain
    36 to R.drawable.wx_icon_32d,  // Hot -> Sunny
    37 to R.drawable.wx_icon_04d,  // Isolated Thunderstorms -> Thunderstorms
    38 to R.drawable.wx_icon_04d,  // Scattered Thunderstorms -> Thunderstorms
    39 to R.drawable.wx_icon_11d,  // Scattered Showers (Day) -> Showers
    40 to R.drawable.wx_icon_40d,  // Heavy Rain
    41 to R.drawable.wx_icon_14d,  // Scattered Snow Showers (Day) -> Snow Showers
    42 to R.drawable.wx_icon_42d,  // Heavy Snow
    43 to R.drawable.wx_icon_42d,  // Blizzard -> Heavy Snow
    44 to R.drawable.wx_icon_44d,  // Not Available
    45 to R.drawable.wx_icon_11d,  // Scattered Showers (Night) -> Showers
    46 to R.drawable.wx_icon_14d,  // Scattered Snow Showers (Night) -> Snow Showers
    47 to R.drawable.wx_icon_04d   // Scattered Thunderstorms (Night) -> Thunderstorms
)
*/

private val ICON_CODE_DRAWABLES: HashMap<Int, Int> = hashMapOf(
    0 to R.drawable.wxa_tstorm,   // Tornado
    1 to R.drawable.wxa_tstorm,   // Tropical Storm
    2 to R.drawable.wxa_tstorm,   // Hurricane
    3 to R.drawable.wxa_tstorm,   // Strong Storms -> Thunderstorms
    4 to R.drawable.wxa_tstorm,   // Thunderstorms
    5 to R.drawable.wxa_snow,     // Rain/Snow -> Snow
    6 to R.drawable.wxa_snow,     // Rain/Sleet -> Freezing Rain
    7 to R.drawable.wxa_snow,     // Wintry Mix -> Snow
    8 to R.drawable.wxa_snow,     // Freezing Drizzle
    9  to R.drawable.wxa_drizzle, // Drizzle
    10 to R.drawable.wxa_rain,    // Freezing Rain
    11 to R.drawable.wxa_rain,    // Showers
    12 to R.drawable.wxa_rain3,   // Rain
    13 to R.drawable.wxa_snow,    // Flurries
    14 to R.drawable.wxa_snow,    // Snow Showers
    15 to R.drawable.wxa_snow,    // Blowing/Drifting Snow -> Snow
    16 to R.drawable.wxa_snow,    // Snow
    17 to R.drawable.wxa_snow,    // Hail -> Thunderstorms
    18 to R.drawable.wxa_snow,    // Sleet -> Freezing Rain
    19 to R.drawable.wxa_windy,   // Blowing Dust/Sandstorm -> Foggy
    20 to R.drawable.wx_icon_20d, // Foggy
    21 to R.drawable.wx_icon_20d, // Haze -> Foggy
    22 to R.drawable.wx_icon_20d, // Smoke -> Foggy
    23 to R.drawable.wxa_windy,   // Breezy
    24 to R.drawable.wxa_windy,   // Windy
    25 to R.drawable.wx_icon_16d, // Frigid/Ice Crystals -> Snow
    26 to R.drawable.wxa_cloudy,  // Cloudy
    27 to R.drawable.wxa_cloudy,  // Mostly Cloudy (Night) -> Cloudy
    28 to R.drawable.wxa_cloudy,  // Mostly Cloudy (Day) -> Cloudy
    29 to R.drawable.wxa_cloudy,  // Partly Cloudy (Night)
    30 to R.drawable.wxa_cloudy,  // Partly Cloudy (Day)
    31 to R.drawable.wxa_sunny,   // Clear (Night)
    32 to R.drawable.wxa_sunny,   // Sunny
    33 to R.drawable.wxa_sunny,   // Fair/Mostly Clear (Night)
    34 to R.drawable.wx_icon_34d, // Fair/Mostly Sunny (Day)
    35 to R.drawable.wx_icon_12d, // Mixed Rain/Hail -> Rain
    36 to R.drawable.wxa_sunny,   // Hot -> Sunny
    37 to R.drawable.wxa_tstorm,  // Isolated Thunderstorms -> Thunderstorms
    38 to R.drawable.wxa_tstorm,  // Scattered Thunderstorms -> Thunderstorms
    39 to R.drawable.wxa_rain,    // Scattered Showers (Day) -> Showers
    40 to R.drawable.wxa_rain_wind,  // Heavy Rain
    41 to R.drawable.wxa_snow,    // Scattered Snow Showers (Day) -> Snow Showers
    42 to R.drawable.wxa_snow,    // Heavy Snow
    43 to R.drawable.wxa_blizzard,// Blizzard -> Heavy Snow
    44 to R.drawable.wx_icon_44d, // Not Available
    45 to R.drawable.wxa_rain,    // Scattered Showers (Night) -> Showers
    46 to R.drawable.wxa_rain3,   // Scattered Snow Showers (Night) -> Snow Showers
    47 to R.drawable.wxa_tstorm   // Scattered Thunderstorms (Night) -> Thunderstorms
)

/** Art that is just a sun: at night it is left out and the moon phase shows on its own. */
private val SUN_DRAWABLES = setOf(R.drawable.wxa_sunny, R.drawable.wx_icon_34d)

/** TWC icon codes that only exist for night, so they mean night even without an "n" suffix. */
private val NIGHT_ONLY_ICON_CODES = setOf(27, 29, 31, 33, 45, 46, 47)

private val NO_ICON_RES = R.drawable.wx_icon_44d

/** Moon behind every night icon when moon phases are switched off in Settings. */
private val STATIC_MOON_RES = R.drawable.wx_icon_31n

/** What to draw for a condition: [weatherRes] over [moonRes]. By day there is no moon; on a clear
 *  night there is only the moon. */
data class WeatherIconLayers(@DrawableRes val weatherRes: Int?, @DrawableRes val moonRes: Int?)

/**
 * Resolves a [com.landenlabs.homewx.weather.CurrentConditions.iconKey] (e.g. "wx_icon_30d") to
 * its drawables, falling back to the "Not Available" icon (never over a moon). At night the
 * weather art goes over the moon's phase at [atMillis] - the time the condition is for, so a
 * forecast shows that night's moon - or over a fixed crescent when [useMoonPhases] is off
 * ([AppSettings.isMoonPhasesEnabled]).
 *
 * Day vs night comes from the key itself: both providers already encode it per reading
 * (Open-Meteo `is_day`, wxdata `dayOrNight`) as the trailing d/n and as TWC night codes, and
 * it's persisted with history rows - so the icon always agrees with the provider's condition.
 */
fun weatherIconLayers(iconKey: String?, atMillis: Long, useMoonPhases: Boolean): WeatherIconLayers {
    val code = iconKey?.let { iconCode(it) }
    val weatherRes = ICON_CODE_DRAWABLES[code] ?: NO_ICON_RES
    if (iconKey == null || code == null || weatherRes == NO_ICON_RES || !isNightIconKey(iconKey, code)) {
        return WeatherIconLayers(weatherRes, moonRes = null)
    }
    val moonRes =
        if (useMoonPhases) moonPhaseRes(MoonCalculator.illumination(atMillis).moonPhase) else STATIC_MOON_RES
    return WeatherIconLayers(weatherRes.takeUnless { it in SUN_DRAWABLES }, moonRes)
}

/** Moon art is the northern hemisphere view (lit side right while waxing). */
@DrawableRes
private fun moonPhaseRes(phase: MoonPhase): Int = when (phase) {
    MoonPhase.NEW -> R.drawable.wx_moon_new
    MoonPhase.WAXING_CRESCENT -> R.drawable.wx_moon_waxing_crescent
    MoonPhase.FIRST_QUARTER -> R.drawable.wx_moon_first_quarter
    MoonPhase.WAXING_GIBBOUS -> R.drawable.wx_moon_waxing_gibbous
    MoonPhase.FULL -> R.drawable.wx_moon_full
    MoonPhase.WANING_GIBBOUS -> R.drawable.wx_moon_waning_gibbous
    MoonPhase.LAST_QUARTER -> R.drawable.wx_moon_last_quarter
    MoonPhase.WANING_CRESCENT -> R.drawable.wx_moon_waning_crescent
}

/** Loads [layers] as one drawable, bottom (moon) to top (weather). */
fun loadWeatherIcon(context: Context, layers: WeatherIconLayers): Drawable? {
    val drawables = listOfNotNull(layers.moonRes, layers.weatherRes)
        .mapNotNull { ContextCompat.getDrawable(context, it) }
    return if (drawables.size > 1) LayerDrawable(drawables.toTypedArray()) else drawables.firstOrNull()
}

/** The animated part of a weather icon: itself, or the weather layer on top of a moon
 *  (LayerDrawable doesn't start its children). */
private fun Drawable.weatherAnimation(): Animatable? =
    (if (this is LayerDrawable) getDrawable(numberOfLayers - 1) else this) as? Animatable

private fun isNightIconKey(iconKey: String, code: Int): Boolean =
    code in NIGHT_ONLY_ICON_CODES || iconKey.endsWith("n")

/**
 * Shows the weather icon for [iconKey] at [atMillis] (which picks the moon phase, see
 * [weatherIconLayers]); if the weather art is an animated-vector it is started.
 * Re-binding the same icon (the weather panel re-renders on every state update) is a no-op so
 * a running animation isn't reset each time.
 */
fun ImageView.setWeatherIcon(iconKey: String?, atMillis: Long) {
    val layers = weatherIconLayers(iconKey, atMillis, AppSettings.isMoonPhasesEnabled(context))
    if (getTag(R.id.weather_icon_res) != layers || drawable == null) {
        setImageDrawable(loadWeatherIcon(context, layers))
        setTag(R.id.weather_icon_res, layers)
    }
    drawable?.weatherAnimation()?.takeUnless { it.isRunning }?.start()
}

private const val ICON_PREFIX = "wx_icon_"

/** iconKey for the "Not Available" icon (R.drawable.wx_icon_44d), used when no condition is known. */
const val WX_NONE = "wx_icon_44d"

/** Drawables were renamed wx_sun_NN[d|n] -> wx_icon_NN[d|n]; iconKeys already persisted in the
 *  weather history DB (and exported CSVs) still carry the old prefix, so map them forward. */
private const val LEGACY_ICON_PREFIX = "wx_sun_"

private fun normalizeIconKey(iconKey: String): String =
    if (iconKey.startsWith(LEGACY_ICON_PREFIX)) ICON_PREFIX + iconKey.removePrefix(LEGACY_ICON_PREFIX)
    else iconKey

/** "wx_icon_30d" -> 30 (the trailing d/n is dropped). */
private fun iconCode(iconKey: String): Int? =
    normalizeIconKey(iconKey).removePrefix(ICON_PREFIX).dropLast(1).toIntOrNull()

private val PRECIPITATION_ICON_CODES = setOf(4, 8, 9, 10, 11, 12, 13, 14, 16, 40, 42)
private val CLEAR_ICON_CODES = setOf(31, 32, 33, 34)
private const val WINDY_THRESHOLD_MPH = 20.0

/** The four weather backgrounds. [key] is the name used in user-supplied files:
 *  `wx_bg_<key>[_anything].jpg|png|webp` - see [UserBackgroundImages]. */
enum class WeatherBackground(val key: String, val res: Int) {
    CLEAR("clear", R.drawable.wx_bg_clear),
    CLOUDY("cloudy", R.drawable.wx_bg_cloudy),
    RAINY("rainy", R.drawable.wx_bg_rainy),
    WINDY("windy", R.drawable.wx_bg_windy)
}

/**
 * Picks which background the weather panel shows from the current condition's
 * icon code plus wind speed - there's no WMO code for "windy", so wind speed is its own
 * signal. Precipitation (rain or snow) always wins; wind wins over clear/cloudy otherwise.
 */
fun weatherBackground(iconKey: String, windSpeedMph: Double?): WeatherBackground {
    val iconCode = iconCode(iconKey)
    return when {
        iconCode in PRECIPITATION_ICON_CODES -> WeatherBackground.RAINY
        windSpeedMph != null && windSpeedMph >= WINDY_THRESHOLD_MPH -> WeatherBackground.WINDY
        iconCode in CLEAR_ICON_CODES -> WeatherBackground.CLEAR
        else -> WeatherBackground.CLOUDY
    }
}
