// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.weather

data class GeoLocation(
    val latitude: Double,
    val longitude: Double,
    val label: String
)

data class CurrentConditions(
    val temperatureF: Double?,
    val feelsLikeF: Double?,
    val humidityPct: Double?,
    val windSpeedMph: Double?,
    val windDirectionDeg: Double?,
    val precipitationIn: Double?,
    val pressureInHg: Double?,
    val conditionText: String,
    /** Drawable resource name (no extension) in res/drawable-nodpi, e.g. "wx_icon_30d". */
    val iconKey: String,
    val observedAtMillis: Long
)

data class HourlyForecastEntry(
    val timeMillis: Long,
    val temperatureF: Double?,
    val windSpeedMph: Double?,
    val precipitationChancePct: Int?,
    val pressureInHg: Double?,
    val conditionText: String,
    /** Drawable resource name (no extension) in res/drawable-nodpi, e.g. "wx_icon_30d". */
    val iconKey: String
)

data class DailyForecastEntry(
    val dateMillis: Long,
    val highF: Double?,
    val lowF: Double?,
    val windMaxMph: Double?,
    val precipitationChancePct: Int?,
    val conditionText: String,
    /** Drawable resource name (no extension) in res/drawable-nodpi, e.g. "wx_icon_30d". */
    val iconKey: String,
    /** The rest of these are only populated by [com.landenlabs.homewx.weather.wxdata.WxDataWeatherProvider],
     *  which derives the whole daily entry from a day's worth of hourly samples - Open-Meteo's
     *  daily API has no humidity/pressure fields and doesn't report when an extreme occurred,
     *  so these stay null there. */
    val windMaxAtMillis: Long? = null,
    val windMinMph: Double? = null,
    val windAvgMph: Double? = null,
    val humidityAvgPct: Double? = null,
    val precipitationChanceAtMillis: Long? = null,
    val pressureAtNoonInHg: Double? = null,
    /** Climate-normal high/low for this calendar day (10-30yr NCDC average), from
     *  [com.wsi.wxdata.WxAlmanacDailyFetcher] - see [com.landenlabs.homewx.MainActivity]'s
     *  source-dependent "Normal max/min" label. */
    val normalHighF: Double? = null,
    val normalLowF: Double? = null
)

data class WeatherForecast(
    val hourly: List<HourlyForecastEntry>,
    val daily: List<DailyForecastEntry>,
    /** Prose forecast per day, today first. Only [com.landenlabs.homewx.weather.wxdata.WxDataWeatherProvider]
     *  fills this (from `WxDailyForecast.narrative`) - Open-Meteo has no text forecast, so it
     *  stays empty there, which is also what keeps the weather icon's tap-to-read inert. */
    val dailyNarratives: List<DailyNarrative> = emptyList(),
    /** When this forecast was built, i.e. fetched - shown as the narrative report's "updated" time. */
    val fetchedAtMillis: Long = System.currentTimeMillis()
)

/** One day's forecast narrative, e.g. "Partly cloudy. Highs in the low 40s and lows in the upper 20s." */
data class DailyNarrative(
    /** Any instant within the forecast's local calendar day - match with [isSameDay]. */
    val dateMillis: Long,
    val text: String
)

/** Average of daily highs/lows across a multi-day historical window (e.g. same week last year). */
data class HistoricalTempAverage(
    val avgHighF: Double,
    val avgLowF: Double,
    val sampleDays: Int
)

class WeatherProviderException(message: String, cause: Throwable? = null) : Exception(message, cause)
