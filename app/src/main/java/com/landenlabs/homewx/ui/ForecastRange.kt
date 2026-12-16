// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.ui

/** Which slice of data the forecast panel's 2nd tab bar is showing - HOURLY/DAILY read from
 *  [com.landenlabs.homewx.weather.WeatherForecast], PAST from the recorded weather-metrics history, RAIN
 *  from the weekly precipitation totals ([com.landenlabs.homewx.rain.RainRepository]). */
enum class ForecastRange { PAST, HOURLY, DAILY, RAIN }

/** Whether the forecast panel is showing cards, line graphs or a table for the selected [ForecastRange]. */
enum class ForecastPresentation { CARDS, GRAPH, TABLE }

/** Which slice of [ForecastRange.HOURLY]'s data the graph view's strip charts plot - selected via
 *  the radio buttons above them. ALL matches the hourly cards view (every forecast hour from
 *  midnight today on); H24 and H48 are windows centered on "now" like the night-mode graphs -
 *  [windowHours] of recorded past on the left and the same span of forecast on the right
 *  (12+12 for 24hr, 24+24 for 48hr). */
enum class HourlyGraphPeriod(val windowHours: Int?) { ALL(null), H24(12), H48(24) }

/** Which slice of [ForecastRange.DAILY]'s data the graph view's strip charts plot - selected via
 *  the radio buttons above them. ALL matches the daily cards view (every forecast day); NOW
 *  centers on today, blending 2 recorded past days with today's live conditions and the next 2
 *  forecast days; PLUS_3_DAY / PLUS_5_DAY narrow to 3 / 5 days starting today. NOW has no radio
 *  button any more - [ForecastPanel] still uses it internally to build the live "today" row. */
enum class DailyGraphPeriod { ALL, NOW, PLUS_3_DAY, PLUS_5_DAY }

/** Which slice of [ForecastRange.PAST]'s recorded history the graph view's strip charts plot -
 *  selected via the radio buttons above them. [days] trims to the trailing N calendar days; ALL
 *  (null) shows everything recorded. */
enum class PastGraphPeriod(val days: Int?) { DAYS_3(3), DAYS_7(7), DAYS_30(30), ALL(null) }
