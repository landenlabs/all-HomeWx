// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import android.content.Context
import androidx.core.content.edit
import com.landenlabs.homewx.BuildConfig
import com.landenlabs.homewx.settings.CredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Daily upload of the history tables to Google Drive as dated CSV files (wxdata flavor only,
 * [BuildConfig.HAS_DRIVE]):
 *
 *     My Drive / HomeWx / Kitchen / 2026-11-28 / manifest.json
 *                                                sensor_reading_2026-11-28.csv
 *                                                nest_sample_2026-11-28.csv ...
 *
 * "Kitchen" is the per-device folder name ([deviceFolderName]) - several tablets can share one
 * Google account without overwriting each other. Renaming it in Settings renames the existing
 * Drive folder rather than starting a new one. Each file holds one local calendar day of one
 * table; manifest.json records each table's [BackupManager] schema version, so the file names
 * stay stable when a table only gains columns (a breaking change would version the file name). Days are uploaded once complete; a
 * watermark (last uploaded day) makes it catch up after the tablet was off, up to
 * [MAX_CATCHUP_DAYS] back (sensor/river history only keeps 7 days anyway). Re-uploading a day
 * replaces its files, so runs are idempotent. Triggered hourly by HomeWxMonitorService and by
 * Settings > Backup > Upload now (which also sends today-so-far without advancing the watermark;
 * tomorrow's run replaces that partial file with the full day).
 */
object DriveSync {

    data class Result(val daysUploaded: Int, val filesUploaded: Int, val rowsUploaded: Int)

    private const val PREFS_NAME = "homewx_drive_sync"
    private const val KEY_LAST_DAY_START = "last_uploaded_day_start"
    private const val KEY_LAST_SUCCESS_MILLIS = "last_success_millis"
    private const val KEY_LAST_ERROR = "last_error"
    // Kept across resetState(): the name belongs to the device, not to the Drive account.
    private const val KEY_DEVICE_FOLDER_NAME = "device_folder_name"
    // The Drive folder id last used and the name it had, so a rename can rename it in place.
    private const val KEY_DEVICE_FOLDER_ID = "device_folder_id"
    private const val KEY_DEVICE_FOLDER_ID_NAME = "device_folder_id_name"
    // Kept across resetState() too: pausing is a device choice, not tied to the account.
    private const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
    private const val MANIFEST_FILE = "manifest.json"
    private const val MAX_NAME_LENGTH = 60
    const val ROOT_FOLDER = "HomeWx"
    const val MAX_CATCHUP_DAYS = 7

    /** A day counts as complete this long after its midnight, so the last polls before midnight
     *  (Nest every 3 min, Govee up to its Quiet-mode cadence) have been recorded. */
    private const val SETTLE_MILLIS = 20L * 60L * 1000L

    // Service and Settings can both trigger a run; serialize so find-or-create can't race into
    // duplicate folders/files.
    private val mutex = Mutex()
    @Volatile private var client: DriveApiClient? = null

    fun isEnabled(context: Context): Boolean = BuildConfig.HAS_DRIVE && CredentialStore.hasDrive(context)

    /** The scheduled (hourly-checked) upload's on/off switch. Off only pauses it: the watermark is
     *  kept, so turning it back on catches up the missed days (up to [MAX_CATCHUP_DAYS]). */
    fun isScheduleEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SCHEDULE_ENABLED, true)

    fun setScheduleEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit { putBoolean(KEY_SCHEDULE_ENABLED, enabled) }

    fun lastSuccessMillis(context: Context): Long = prefs(context).getLong(KEY_LAST_SUCCESS_MILLIS, 0L)

    fun lastError(context: Context): String? = prefs(context).getString(KEY_LAST_ERROR, null)

    /** True when at least one complete day is waiting to be uploaded. */
    fun hasPending(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean =
        pendingDayStarts(lastUploadedDayStart(context), nowMillis).isNotEmpty()

    /** Uploads every pending complete day, then (if [includeToday]) today so far. Records the
     *  outcome for the Settings status line; rethrows on failure so callers can log it. */
    suspend fun upload(context: Context, includeToday: Boolean, nowMillis: Long = System.currentTimeMillis()): Result =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                try {
                    val result = uploadLocked(appContext, includeToday, nowMillis)
                    prefs(appContext).edit {
                        putLong(KEY_LAST_SUCCESS_MILLIS, System.currentTimeMillis())
                        remove(KEY_LAST_ERROR)
                    }
                    result
                } catch (e: Exception) {
                    prefs(appContext).edit { putString(KEY_LAST_ERROR, e.message ?: e.javaClass.simpleName) }
                    throw e
                }
            }
        }

    /** Forget the watermark, status and folder id, e.g. after switching to a different Drive
     *  account, so the next run re-uploads the last [MAX_CATCHUP_DAYS] days. The device folder
     *  name is kept. */
    fun resetState(context: Context) = prefs(context).edit {
        listOf(KEY_LAST_DAY_START, KEY_LAST_SUCCESS_MILLIS, KEY_LAST_ERROR, KEY_DEVICE_FOLDER_ID, KEY_DEVICE_FOLDER_ID_NAME)
            .forEach(::remove)
    }

    /** This device's folder under [ROOT_FOLDER]: the name typed in Settings, else [defaultDeviceFolderName]. */
    fun deviceFolderName(context: Context): String =
        prefs(context).getString(KEY_DEVICE_FOLDER_NAME, null) ?: defaultDeviceFolderName(context)

    /** Saves the name ([sanitizeFolderName]d); blank goes back to the default. Lives in this
     *  prefs file, not AppSettings, so BackupManager's settings export can't copy it to another
     *  device and make two devices share a folder. */
    fun setDeviceFolderName(context: Context, name: String) = prefs(context).edit {
        val clean = sanitizeFolderName(name)
        if (clean.isEmpty()) remove(KEY_DEVICE_FOLDER_NAME) else putString(KEY_DEVICE_FOLDER_NAME, clean)
    }

    /** The Android device name (Settings > About > Device name), else manufacturer + model.
     *  Samsung defaults the device name to the model, so identical tablets need a typed name. */
    fun defaultDeviceFolderName(context: Context): String {
        val deviceName = try {
            android.provider.Settings.Global.getString(context.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        } catch (e: Exception) {
            null
        }
        val model = android.os.Build.MODEL.orEmpty()
        val manufacturer = android.os.Build.MANUFACTURER.orEmpty()
        val fallback = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
        return sanitizeFolderName(deviceName.orEmpty()).ifEmpty { sanitizeFolderName(fallback) }.ifEmpty { "Device" }
    }

    /** Drive allows almost anything in a name; '/' is replaced only so the path reads unambiguously. */
    internal fun sanitizeFolderName(name: String): String =
        name.replace('/', '-').replace(Regex("\\s+"), " ").trim().take(MAX_NAME_LENGTH).trim()

    private fun uploadLocked(context: Context, includeToday: Boolean, nowMillis: Long): Result {
        val drive = client ?: DriveApiClient { CredentialStore.getDriveCredentials(context) }.also { client = it }
        if (!drive.isConfigured) throw DriveApiException("Google Drive credentials not configured")

        var days = 0
        var files = 0
        var rows = 0
        var deviceFolderId: String? = null
        fun uploadDay(dayStart: Long) {
            val exports = BackupManager.exportCsvFiles(context, dayStart, nextDayStart(dayStart))
            if (exports.isEmpty()) return
            days++
            val parent = deviceFolderId ?: resolveDeviceFolder(context, drive).also { deviceFolderId = it }
            val label = dayLabel(dayStart)
            val dayFolder = drive.findOrCreateFolder(label, parent)
            for (export in exports) {
                drive.upsertFile("${export.tableName}_$label.csv", dayFolder, "text/csv", export.content)
                files++
                rows += export.rowCount
            }
            drive.upsertFile(MANIFEST_FILE, dayFolder, "application/json", dayManifest(context, dayStart, exports).toByteArray())
        }

        for (dayStart in pendingDayStarts(lastUploadedDayStart(context), nowMillis)) {
            uploadDay(dayStart)
            // Advance per day, so a failure part-way keeps the days already sent.
            prefs(context).edit { putLong(KEY_LAST_DAY_START, dayStart) }
        }
        if (includeToday) {
            uploadDay(dayStartOf(nowMillis))
        }
        return Result(days, files, rows)
    }

    /** HomeWx/<device> folder id. If the name changed since the last upload, renames the old
     *  folder in place (unless a folder with the new name already exists - then that one is used,
     *  e.g. a reinstall picking its old name back up). */
    private fun resolveDeviceFolder(context: Context, drive: DriveApiClient): String {
        val root = drive.findOrCreateFolder(ROOT_FOLDER, null)
        val name = deviceFolderName(context)
        val prefs = prefs(context)
        val oldId = prefs.getString(KEY_DEVICE_FOLDER_ID, null)
        val oldName = prefs.getString(KEY_DEVICE_FOLDER_ID_NAME, null)
        val id = if (oldId != null && oldName != null && oldName != name && drive.findFolder(name, root) == null &&
            drive.rename(oldId, name)
        ) {
            oldId
        } else {
            drive.findOrCreateFolder(name, root)
        }
        prefs.edit {
            putString(KEY_DEVICE_FOLDER_ID, id)
            putString(KEY_DEVICE_FOLDER_ID_NAME, name)
        }
        return id
    }

    private fun dayManifest(context: Context, dayStart: Long, exports: List<BackupManager.CsvExport>): String {
        val tables = org.json.JSONObject()
        for (export in exports) {
            tables.put(export.tableName, org.json.JSONObject()
                .put("schema", export.schemaVersion)
                .put("rows", export.rowCount)
                .put("file", "${export.tableName}_${dayLabel(dayStart)}.csv"))
        }
        val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return org.json.JSONObject()
            .put("device", deviceFolderName(context))
            .put("day", dayLabel(dayStart))
            .put("dayStartMillis", dayStart)
            .put("timeZone", TimeZone.getDefault().id)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("uploaded", utc.format(Date()))
            .put("tables", tables)
            .toString(2)
    }

    private fun lastUploadedDayStart(context: Context): Long? =
        prefs(context).getLong(KEY_LAST_DAY_START, -1L).takeIf { it >= 0 }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Local-midnight starts of the complete days still to upload, oldest first: every day after
     * [lastUploadedDayStart] (or the last [maxDays] days when nothing was uploaded yet) whose end
     * is at least [SETTLE_MILLIS] in the past. Capped to the [maxDays] most recent.
     */
    internal fun pendingDayStarts(
        lastUploadedDayStart: Long?,
        nowMillis: Long,
        maxDays: Int = MAX_CATCHUP_DAYS,
        zone: TimeZone = TimeZone.getDefault()
    ): List<Long> {
        val days = ArrayList<Long>()
        // Walk back from the most recent complete day.
        var day = dayStartOf(nowMillis - SETTLE_MILLIS, zone)
        day = addDays(day, -1, zone)
        while (days.size < maxDays && (lastUploadedDayStart == null || day > lastUploadedDayStart)) {
            days.add(day)
            day = addDays(day, -1, zone)
        }
        return days.reversed()
    }

    internal fun dayStartOf(millis: Long, zone: TimeZone = TimeZone.getDefault()): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    /** Calendar arithmetic, not +24h, so DST days (23 h / 25 h) land on midnight. */
    private fun addDays(dayStart: Long, delta: Int, zone: TimeZone = TimeZone.getDefault()): Long =
        Calendar.getInstance(zone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, delta)
        }.timeInMillis

    internal fun nextDayStart(dayStart: Long, zone: TimeZone = TimeZone.getDefault()): Long = addDays(dayStart, 1, zone)

    private fun dayLabel(dayStart: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dayStart))
}
