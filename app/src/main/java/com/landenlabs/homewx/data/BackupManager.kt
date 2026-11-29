// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.landenlabs.homewx.BuildConfig
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Export/import of all history tables (one CSV each) plus the settings prefs (settings.json)
 * as a single zip, so history survives an applicationId change - a new id gets a fresh private
 * data dir, and this is the only way across. Import merges: rows already present (same natural
 * key) are skipped, so it's safe to run twice or after the new app has recorded its own data.
 */
object BackupManager {

    data class ImportResult(val rowsAdded: Int, val rowsSkipped: Int, val settingsRestored: Int)

    /** A table to round-trip: [keyColumns] is the natural key used to skip rows that already exist;
     *  [skipColumns] are surrogate autoincrement ids that must not be exported. [timeColumn] is the
     *  epoch-millis column [exportCsvFiles] filters a time range on.
     *
     *  [schemaVersion] is the version of the table's exported CSV columns, recorded in the zip and
     *  Drive manifests. Bump it when the columns change. Rules: new columns go at the end, existing
     *  ones are never renamed, reordered or changed in meaning/units - readers match columns by
     *  header name, so an added column breaks nothing. A breaking change also needs a new Drive
     *  file name (DriveSync) so old readers fail loudly instead of misreading. */
    private class TableSpec(
        val name: String,
        val keyColumns: List<String>,
        val timeColumn: String,
        val schemaVersion: Int = 1,
        val nameColumn: NameColumn? = null,
        val skipColumns: Set<String> = setOf("id"),
        val open: (Context) -> SQLiteDatabase
    ) {
        val csvFile get() = "$name.csv"
    }

    /** An export-only column appended after the table's own columns: a readable name for the row's
     *  [idColumn] (sensor MAC, USGS site number), looked up when exporting. It is not in the
     *  database, so import drops it (see importTable) and keeps matching rows by id. */
    private class NameColumn(val column: String, val idColumn: String, val names: (Context) -> Map<String, String>)

    /** Settings > Sensors label, else the room name Govee reports (live list; blank for a sensor
     *  no longer on the account and never labeled). */
    private fun sensorNames(context: Context): Map<String, String> {
        val live = com.landenlabs.homewx.state.AppState.uiState.value.sensors.associate { it.id to it.roomName }
        val ids = live.keys + SensorHistoryStore(context).use { it.getSensorIds() }
        return ids.associateWith { id ->
            com.landenlabs.homewx.settings.AppSettings.getSensorLabel(context, id)?.takeIf { it.isNotBlank() } ?: live[id].orEmpty()
        }.filterValues { it.isNotEmpty() }
    }

    /** Settings > Rivers label, else the USGS site name saved with the selected gauge. */
    private fun riverNames(context: Context): Map<String, String> {
        val selected = com.landenlabs.homewx.rivers.RiverGaugeSettings.getSelectedGauges(context).associate { it.siteId to it.name }
        val ids = selected.keys + RiverHistoryStore(context).use { it.getSiteIds() }
        return ids.associateWith { id ->
            com.landenlabs.homewx.rivers.RiverGaugeSettings.getGaugeLabel(context, id)?.takeIf { it.isNotBlank() } ?: selected[id].orEmpty()
        }.filterValues { it.isNotEmpty() }
    }

    private val tables = listOf(
        // schema 2: + sensor_name / site_name (export-only, from Settings).
        TableSpec(
            SensorHistoryStore.TABLE, listOf("sensor_id", "timestamp_millis"), "timestamp_millis", schemaVersion = 2,
            nameColumn = NameColumn("sensor_name", "sensor_id", ::sensorNames)
        ) { SensorHistoryStore(it).writableDatabase },
        TableSpec(
            RiverHistoryStore.TABLE, listOf("site_id", "timestamp_millis"), "timestamp_millis", schemaVersion = 2,
            nameColumn = NameColumn("site_name", "site_id", ::riverNames)
        ) { RiverHistoryStore(it).writableDatabase },
        TableSpec(WeatherMetricsHistoryStore.TABLE, listOf("timestamp_millis"), "timestamp_millis") { WeatherMetricsHistoryStore(it).writableDatabase },
        TableSpec(WeatherMetricsHistoryStore.DAILY_TABLE, listOf("day_start_millis"), "day_start_millis") { WeatherMetricsHistoryStore(it).writableDatabase },
        TableSpec(DailySnapshotStore.TABLE, listOf("day_start_millis"), "day_start_millis") { DailySnapshotStore(it).writableDatabase },
        // Nest is wxdata-only, but the table simply stays empty in the standard flavor.
        // schema 2: + outdoor_temp_f, wind_speed_mph (DB v3).
        TableSpec(NestHistoryStore.TABLE, listOf("device_name", "timestamp_millis"), "timestamp_millis", schemaVersion = 2) { NestHistoryStore(it).writableDatabase }
    )

    /** One plain CSV per table, for sharing / Drive upload (not for [import], which wants the zip). */
    class CsvExport(val tableName: String, val schemaVersion: Int, val rowCount: Int, val content: ByteArray)

    /**
     * Each table's rows with [timeColumn][TableSpec.timeColumn] in [fromMillis, toMillis) as CSV
     * (header + rows, same columns as the zip export). Tables with no rows in the range are left
     * out. A null range exports everything. Also adds the derived [NestHourlyCsv] (hourly run
     * minutes + averages) when there are Nest samples.
     */
    fun exportCsvFiles(context: Context, fromMillis: Long? = null, toMillis: Long? = null): List<CsvExport> {
        val exports = tables.mapNotNull { spec ->
            val out = java.io.ByteArrayOutputStream()
            val writer = out.bufferedWriter()
            val names = spec.nameColumn?.names?.invoke(context).orEmpty()
            val count = spec.open(context).use { writeCsv(it, spec, writer, fromMillis, toMillis, names) }
            writer.flush()
            if (count > 0) CsvExport(spec.name, spec.schemaVersion, count, out.toByteArray()) else null
        }
        return exports + listOfNotNull(nestHourly(context, fromMillis, toMillis))
    }

    private fun nestHourly(context: Context, fromMillis: Long?, toMillis: Long?): CsvExport? {
        // Start one max-gap early so the sample in force at fromMillis carries into the first hour.
        val since = fromMillis?.let { it - 2 * NestRunTimeline.DEFAULT_POLL_INTERVAL_MILLIS } ?: 0L
        val byDevice = NestHistoryStore(context).use { store ->
            store.getDeviceNames(since).associateWith { device ->
                store.getHistorySince(device, since).filter { toMillis == null || it.timestampMillis < toMillis }
            }
        }
        val (count, csv) = NestHourlyCsv.build(byDevice, fromMillis, toMillis, System.currentTimeMillis())
        return if (count > 0) CsvExport(NestHourlyCsv.TABLE, NestHourlyCsv.SCHEMA_VERSION, count, csv.toByteArray()) else null
    }

    private const val SETTINGS_FILE = "settings.json"
    private const val MANIFEST_FILE = "manifest.json"
    private const val PREFS_NAME = "homewx_settings"
    private const val FORMAT_VERSION = 1

    fun export(context: Context, out: OutputStream): Int {
        var rows = 0
        ZipOutputStream(out.buffered()).use { zip ->
            val counts = JSONObject()
            val schemas = JSONObject()
            for (spec in tables) {
                val names = spec.nameColumn?.names?.invoke(context).orEmpty()
                val count = spec.open(context).use { writeTable(it, spec, zip, names) }
                counts.put(spec.name, count)
                schemas.put(spec.name, spec.schemaVersion)
                rows += count
            }
            zip.putNextEntry(ZipEntry(SETTINGS_FILE))
            zip.write(settingsToJson(context).toString(2).toByteArray())
            zip.closeEntry()

            val manifest = JSONObject()
                .put("formatVersion", FORMAT_VERSION)
                .put("sourcePackage", context.packageName)
                .put("sourceVersion", BuildConfig.VERSION_NAME)
                .put("exportedAtMillis", System.currentTimeMillis())
                .put("rowCounts", counts)
                .put("tableSchemas", schemas)
            zip.putNextEntry(ZipEntry(MANIFEST_FILE))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
        }
        return rows
    }

    fun import(context: Context, input: InputStream): ImportResult {
        // Read every entry up front so a corrupt/non-HomeWx zip fails before anything is written.
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
            }
        }
        val manifest = entries[MANIFEST_FILE]?.let { JSONObject(String(it)) }
            ?: throw IllegalArgumentException("Not a HomeWx export (no $MANIFEST_FILE)")
        require(manifest.optInt("formatVersion") <= FORMAT_VERSION) {
            "Export is from a newer version of the app"
        }

        var added = 0
        var skipped = 0
        for (spec in tables) {
            val csv = entries[spec.csvFile] ?: continue
            val (a, s) = spec.open(context).use { importTable(it, spec, String(csv)) }
            added += a
            skipped += s
        }
        val restored = entries[SETTINGS_FILE]?.let { restoreSettings(context, JSONObject(String(it))) } ?: 0
        return ImportResult(added, skipped, restored)
    }

    private fun writeTable(db: SQLiteDatabase, spec: TableSpec, zip: ZipOutputStream, names: Map<String, String>): Int {
        zip.putNextEntry(ZipEntry(spec.csvFile))
        val writer = zip.bufferedWriter()
        val count = writeCsv(db, spec, writer, null, null, names)
        writer.flush() // not close() - that would close the zip itself
        zip.closeEntry()
        return count
    }

    private fun writeCsv(
        db: SQLiteDatabase,
        spec: TableSpec,
        writer: java.io.Writer,
        fromMillis: Long?,
        toMillis: Long?,
        names: Map<String, String> = emptyMap()
    ): Int {
        val where = listOfNotNull(
            fromMillis?.let { "${spec.timeColumn} >= $it" },
            toMillis?.let { "${spec.timeColumn} < $it" }
        )
        val sql = "SELECT * FROM ${spec.name}" +
            (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) +
            " ORDER BY ${spec.timeColumn}"
        var count = 0
        db.rawQuery(sql, null).use { cursor ->
            val columns = cursor.columnNames.filter { it !in spec.skipColumns }
            val nameColumn = spec.nameColumn
            val header = if (nameColumn != null) columns + nameColumn.column else columns
            writer.write(header.joinToString(",") + "\n")
            val idIndex = nameColumn?.let { cursor.getColumnIndexOrThrow(it.idColumn) }
            while (cursor.moveToNext()) {
                val fields = columns.map { Csv.field(cursor.getString(cursor.getColumnIndexOrThrow(it))) }.toMutableList()
                if (idIndex != null) fields += Csv.field(names[cursor.getString(idIndex)])
                writer.write(fields.joinToString(",") + "\n")
                count++
            }
        }
        return count
    }

    private fun importTable(db: SQLiteDatabase, spec: TableSpec, csv: String): Pair<Int, Int> {
        val rows = Csv.parse(csv)
        if (rows.isEmpty()) return 0 to 0
        val header = rows.first()
        // Columns this database doesn't have (an export from a newer app whose table gained
        // columns) are dropped rather than failing every row's insert.
        val known = db.rawQuery("PRAGMA table_info(${spec.name})", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
        }
        val existing = db.compileStatement(
            "SELECT COUNT(*) FROM ${spec.name} WHERE " + spec.keyColumns.joinToString(" AND ") { "$it = ?" }
        )
        var added = 0
        var skipped = 0
        db.beginTransaction()
        try {
            for (row in rows.drop(1)) {
                if (row.size != header.size) { skipped++; continue }
                val byColumn = header.zip(row).toMap().filterKeys { it in known }
                spec.keyColumns.forEachIndexed { i, col -> existing.bindString(i + 1, byColumn[col] ?: "") }
                if (existing.simpleQueryForLong() > 0) { skipped++; continue }
                val values = ContentValues()
                for ((col, value) in byColumn) {
                    // Empty field = SQL NULL; bound as text, SQLite's column affinity converts it back to INTEGER/REAL.
                    if (value.isEmpty()) values.putNull(col) else values.put(col, value)
                }
                if (db.insert(spec.name, null, values) >= 0) added++ else skipped++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added to skipped
    }

    private fun settingsToJson(context: Context): JSONObject {
        val json = JSONObject()
        for ((key, value) in context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all) {
            val entry = when (value) {
                is Boolean -> JSONObject().put("t", "bool").put("v", value)
                is Int -> JSONObject().put("t", "int").put("v", value)
                is Long -> JSONObject().put("t", "long").put("v", value)
                is Float -> JSONObject().put("t", "float").put("v", value.toDouble())
                is String -> JSONObject().put("t", "string").put("v", value)
                is Set<*> -> JSONObject().put("t", "stringSet").put("v", org.json.JSONArray(value.map { it.toString() }))
                else -> continue
            }
            json.put(key, entry)
        }
        return json
    }

    private fun restoreSettings(context: Context, json: JSONObject): Int {
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        var count = 0
        for (key in json.keys()) {
            val entry = json.getJSONObject(key)
            when (entry.getString("t")) {
                "bool" -> editor.putBoolean(key, entry.getBoolean("v"))
                "int" -> editor.putInt(key, entry.getInt("v"))
                "long" -> editor.putLong(key, entry.getLong("v"))
                "float" -> editor.putFloat(key, entry.getDouble("v").toFloat())
                "string" -> editor.putString(key, entry.getString("v"))
                "stringSet" -> {
                    val array = entry.getJSONArray("v")
                    editor.putStringSet(key, (0 until array.length()).map { array.getString(it) }.toSet())
                }
                else -> continue
            }
            count++
        }
        editor.commit()
        return count
    }
}
