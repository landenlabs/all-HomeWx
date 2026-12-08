// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.model

import com.landenlabs.homewx.alerts.WeatherAlert
import com.landenlabs.homewx.data.NestThermostat
import com.landenlabs.homewx.news.NewsItem
import com.landenlabs.homewx.news.NewsSource
import com.landenlabs.homewx.rivers.GaugeReading
import com.landenlabs.homewx.weather.CurrentConditions
import com.landenlabs.homewx.weather.DailyExtremes
import com.landenlabs.homewx.weather.HistoricalTempAverage
import com.landenlabs.homewx.weather.WeatherForecast

data class SensorReading(
    val id: String,
    val roomName: String,
    val tempF: Double?,
    val humidityPct: Double?,
    val online: Boolean,
    val updatedAtMillis: Long,
    val error: String? = null,
    val tempTrend1hF: Double? = null,
    val humidityTrend1hPct: Double? = null,
    val lastSuccessAtMillis: Long? = null,
    val failureCountToday: Int = 0
)

enum class LightMode { ACTIVE, QUIET }

data class UiState(
    val sensors: List<SensorReading> = emptyList(),
    val sensorsUpdatedAtMillis: Long? = null,
    val lightMode: LightMode = LightMode.ACTIVE,
    val currentLux: Float? = null,
    val currentWeather: CurrentConditions? = null,
    val weatherForecast: WeatherForecast? = null,
    val tempTrendNextHourF: Double? = null,
    val tempTrendNext4HourF: Double? = null,
    val pressureTrend6hInHg: Double? = null,
    val dailyExtremes: DailyExtremes = DailyExtremes(),
    val historicalTempAverage: HistoricalTempAverage? = null,
    val weatherError: String? = null,
    val lastError: String? = null,
    val newsItemsBySource: Map<NewsSource, List<NewsItem>> = emptyMap(),
    val networkReachable: Boolean = true,
    val riverReadings: Map<String, GaugeReading> = emptyMap(),
    val riverReadingsUpdatedAtMillis: Long? = null,
    val riverError: String? = null,
    /** Active watches/warnings for the home location, most severe first; see AlertRepository. */
    val weatherAlerts: List<WeatherAlert> = emptyList(),
    val alertsUpdatedAtMillis: Long? = null,
    val alertsSource: String? = null,
    /** Google Nest thermostats (wxdata flavor only); see HomeWxMonitorService's Nest poller. */
    val nestThermostats: List<NestThermostat> = emptyList(),
    val nestUpdatedAtMillis: Long? = null,
    val nestError: String? = null,
    val errorLog: List<AppErrorEntry> = emptyList(),
    /** Play Store versionCode newer than the installed one, or null; see AppUpdateChecker. */
    val availableUpdateVersionCode: Int? = null
)
