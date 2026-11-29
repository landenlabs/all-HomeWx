// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class DriveApiException(message: String) : Exception(message)

/**
 * Minimal Google Drive v3 REST client: find-or-create folders and create-or-replace files.
 * Uses the `drive.file` scope, so it only sees files and folders this app created - searches
 * never touch the rest of the user's Drive. Blocking; call from a background dispatcher.
 * Setup (refresh token): docs/setup-drive.md.
 */
class DriveApiClient(private val credentials: () -> GoogleOAuthCredentials) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val accessToken = GoogleAccessToken(client, "Google Drive")

    val isConfigured: Boolean get() = credentials().isComplete

    /** Id of the folder [name] under [parentId] (null = My Drive root), or null if there is none. */
    fun findFolder(name: String, parentId: String?): String? = findChild(name, parentId, FOLDER_MIME)

    /** Id of the folder [name] under [parentId] (null = My Drive root), creating it if missing. */
    fun findOrCreateFolder(name: String, parentId: String?): String {
        findChild(name, parentId, FOLDER_MIME)?.let { return it }
        val metadata = JSONObject().put("name", name).put("mimeType", FOLDER_MIME)
        if (parentId != null) metadata.put("parents", JSONArray().put(parentId))
        val request = authorized("$API_URL/files?fields=id")
            .post(metadata.toString().toRequestBody(JSON))
            .build()
        return execute(request, "create folder $name").getString("id")
    }

    /** Writes [content] to file [name] in [parentId], replacing the content if it already exists
     *  (so re-uploading a day overwrites rather than duplicating). Returns the file id. */
    fun upsertFile(name: String, parentId: String, mimeType: String, content: ByteArray): String {
        val media = content.toRequestBody(mimeType.toMediaType())
        val existing = findChild(name, parentId, mimeType)
        if (existing != null) {
            val request = authorized("$UPLOAD_URL/files/$existing?uploadType=media&fields=id")
                .patch(media)
                .build()
            return execute(request, "update $name").getString("id")
        }
        val metadata = JSONObject().put("name", name).put("parents", JSONArray().put(parentId))
        val body = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadata.toString().toRequestBody(JSON))
            .addPart(media)
            .build()
        val request = authorized("$UPLOAD_URL/files?uploadType=multipart&fields=id")
            .post(body)
            .build()
        return execute(request, "upload $name").getString("id")
    }

    /** Renames file/folder [id]. False if it no longer exists (deleted or trashed outside the app). */
    fun rename(id: String, newName: String): Boolean {
        val request = authorized("$API_URL/files/$id?fields=id,trashed")
            .patch(JSONObject().put("name", newName).toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (response.code == 404) return false
            if (!response.isSuccessful) {
                if (response.code == 401) accessToken.invalidate()
                throw DriveApiException("Drive rename to $newName failed: HTTP ${response.code} ${body.take(300)}")
            }
            return !JSONObject(body).optBoolean("trashed", false)
        }
    }

    private fun findChild(name: String, parentId: String?, mimeType: String): String? {
        val q = "name = '${escape(name)}' and mimeType = '$mimeType' and trashed = false and " +
            "'${parentId?.let(::escape) ?: "root"}' in parents"
        val url = "$API_URL/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("pageSize", "1")
            .build()
        val request = authorized(url.toString()).get().build()
        val files = execute(request, "search $name").optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    private fun authorized(url: String): Request.Builder {
        val creds = credentials()
        if (!creds.isComplete) throw DriveApiException("Google Drive credentials not configured")
        return Request.Builder().url(url).header("Authorization", "Bearer ${accessToken.get(creds)}")
    }

    private fun execute(request: Request, what: String): JSONObject =
        client.newCall(request).execute().use { response: Response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                if (response.code == 401) accessToken.invalidate()
                throw DriveApiException("Drive $what failed: HTTP ${response.code} ${body.take(300)}")
            }
            JSONObject(body)
        }

    companion object {
        private const val API_URL = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private val JSON = "application/json; charset=UTF-8".toMediaType()

        /** Drive query string literal: backslash and single quote must be escaped. */
        private fun escape(value: String) = value.replace("\\", "\\\\").replace("'", "\\'")
    }
}
