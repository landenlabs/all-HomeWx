// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.TimeUnit

/** One recorded thermostat poll. [hvacStatus] holds from this sample until the next one. */
data class NestSample(
    val timestampMillis: Long,
    val online: Boolean,
    val temperatureF: Double?,
    /** Heat/cool targets actually in force (Eco values while Eco is on) - see [NestThermostat.effectiveHeatF]. */
    val heatSetpointF: Double?,
    val coolSetpointF: Double?,
    val mode: NestThermostatMode,
    val hvacStatus: NestHvacStatus,
    val ecoActive: Boolean,
    /** Outside "feels like" (wind chill when cold, heat index when hot) from the weather provider
     *  at poll time; null when there was no fresh weather reading, or for rows recorded before v2. */
    val outdoorFeelsF: Double? = null,
    /** Outside air temperature at poll time - the Govee sensor's when Settings' temperature-sensor
     *  override is on, else the weather provider's; null without a fresh reading or before v3. */
    val outdoorTempF: Double? = null,
    /** Outside wind speed (weather provider) at poll time; null without a fresh reading or before v3. */
    val windSpeedMph: Double? = null
)

/** Outside conditions stored with each Nest poll. */
data class NestOutdoor(val feelsLikeF: Double?, val temperatureF: Double?, val windSpeedMph: Double?) {
    companion object {
        val NONE = NestOutdoor(null, null, null)
    }
}

/**
 * Plain SQLite time series of Nest thermostat polls - the SDM API has no history, so the strip
 * chart and the hourly run-time table are built entirely from these samples. Polled every 3
 * minutes (~480 rows/day per thermostat); keeps [RETENTION_DAYS], pruned on each write.
 */
class NestHistoryStore(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_DEVICE TEXT NOT NULL,
                $COL_TIMESTAMP INTEGER NOT NULL,
                $COL_ONLINE INTEGER NOT NULL,
                $COL_TEMP_F REAL,
                $COL_HEAT_F REAL,
                $COL_COOL_F REAL,
                $COL_MODE TEXT NOT NULL,
                $COL_HVAC TEXT NOT NULL,
                $COL_ECO INTEGER NOT NULL,
                $COL_OUTDOOR_FEELS_F REAL,
                $COL_OUTDOOR_TEMP_F REAL,
                $COL_WIND_SPEED_MPH REAL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_nest_device_time ON $TABLE ($COL_DEVICE, $COL_TIMESTAMP)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2 added the outside feels-like column; keep the recorded history.
        if (oldVersion < 2) db.execSQL("ALTER TABLE $TABLE ADD COLUMN $COL_OUTDOOR_FEELS_F REAL")
        // v3 added outside temperature and wind speed.
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN $COL_OUTDOOR_TEMP_F REAL")
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN $COL_WIND_SPEED_MPH REAL")
        }
    }

    fun record(thermostat: NestThermostat, timestampMillis: Long, outdoor: NestOutdoor) {
        writableDatabase.insert(
            TABLE,
            null,
            ContentValues().apply {
                put(COL_DEVICE, thermostat.name)
                put(COL_TIMESTAMP, timestampMillis)
                put(COL_ONLINE, if (thermostat.online) 1 else 0)
                put(COL_TEMP_F, thermostat.temperatureF)
                put(COL_HEAT_F, thermostat.effectiveHeatF)
                put(COL_COOL_F, thermostat.effectiveCoolF)
                put(COL_MODE, thermostat.mode.name)
                put(COL_HVAC, thermostat.hvacStatus.name)
                put(COL_ECO, if (thermostat.ecoActive) 1 else 0)
                put(COL_OUTDOOR_FEELS_F, outdoor.feelsLikeF)
                put(COL_OUTDOOR_TEMP_F, outdoor.temperatureF)
                put(COL_WIND_SPEED_MPH, outdoor.windSpeedMph)
            }
        )
        pruneOlderThanRetention()
    }

    /** Ascending by time. */
    fun getHistorySince(deviceName: String, sinceMillis: Long): List<NestSample> {
        val samples = mutableListOf<NestSample>()
        readableDatabase.query(
            TABLE,
            arrayOf(COL_TIMESTAMP, COL_ONLINE, COL_TEMP_F, COL_HEAT_F, COL_COOL_F, COL_MODE, COL_HVAC, COL_ECO, COL_OUTDOOR_FEELS_F,
                COL_OUTDOOR_TEMP_F, COL_WIND_SPEED_MPH),
            "$COL_DEVICE = ? AND $COL_TIMESTAMP >= ?",
            arrayOf(deviceName, sinceMillis.toString()),
            null, null,
            "$COL_TIMESTAMP ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                samples.add(
                    NestSample(
                        timestampMillis = cursor.getLong(0),
                        online = cursor.getInt(1) != 0,
                        temperatureF = cursor.doubleOrNull(2),
                        heatSetpointF = cursor.doubleOrNull(3),
                        coolSetpointF = cursor.doubleOrNull(4),
                        mode = enumValues<NestThermostatMode>().firstOrNull { it.name == cursor.getString(5) }
                            ?: NestThermostatMode.UNKNOWN,
                        hvacStatus = enumValues<NestHvacStatus>().firstOrNull { it.name == cursor.getString(6) }
                            ?: NestHvacStatus.UNKNOWN,
                        ecoActive = cursor.getInt(7) != 0,
                        outdoorFeelsF = cursor.doubleOrNull(8),
                        outdoorTempF = cursor.doubleOrNull(9),
                        windSpeedMph = cursor.doubleOrNull(10)
                    )
                )
            }
        }
        return samples
    }

    /** Every thermostat with samples at or after [sinceMillis]. */
    fun getDeviceNames(sinceMillis: Long = 0L): List<String> =
        readableDatabase.query(
            true, TABLE, arrayOf(COL_DEVICE), "$COL_TIMESTAMP >= ?", arrayOf(sinceMillis.toString()),
            null, null, COL_DEVICE, null
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /** Device with the newest sample - used before the first live poll of this app run. */
    fun getLatestDeviceName(): String? {
        readableDatabase.query(TABLE, arrayOf(COL_DEVICE), null, null, null, null, "$COL_TIMESTAMP DESC", "1").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun Cursor.doubleOrNull(index: Int): Double? = if (isNull(index)) null else getDouble(index)

    private fun pruneOlderThanRetention() {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RETENTION_DAYS)
        writableDatabase.delete(TABLE, "$COL_TIMESTAMP < ?", arrayOf(cutoff.toString()))
    }

    companion object {
        private const val DB_NAME = "homewx_nest_history.db"
        private const val DB_VERSION = 3
        internal const val TABLE = "nest_sample"
        private const val COL_ID = "id"
        private const val COL_DEVICE = "device_name"
        private const val COL_TIMESTAMP = "timestamp_millis"
        private const val COL_ONLINE = "online"
        private const val COL_TEMP_F = "temp_f"
        private const val COL_HEAT_F = "heat_setpoint_f"
        private const val COL_COOL_F = "cool_setpoint_f"
        private const val COL_MODE = "mode"
        private const val COL_HVAC = "hvac_status"
        private const val COL_ECO = "eco"
        private const val COL_OUTDOOR_FEELS_F = "outdoor_feels_f"
        private const val COL_OUTDOOR_TEMP_F = "outdoor_temp_f"
        private const val COL_WIND_SPEED_MPH = "wind_speed_mph"
        const val RETENTION_DAYS = 30L
    }
}
