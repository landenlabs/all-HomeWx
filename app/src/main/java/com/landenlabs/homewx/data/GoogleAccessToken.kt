// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** The three OAuth values needed to mint Google access tokens from a long-lived refresh token. */
data class GoogleOAuthCredentials(val clientId: String, val clientSecret: String, val refreshToken: String) {
    val isComplete: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank() && refreshToken.isNotBlank()
}

/**
 * Caches a one-hour Google OAuth2 access token, refreshing it from the refresh token on demand.
 * Shared by [NestApiClient] (SDM scope) and [DriveApiClient] (drive.file scope) - each holds its own
 * instance because each refresh token carries a different scope. A change of credentials (saved in
 * Settings) drops the cached token. Blocking; call from a background dispatcher.
 */
class GoogleAccessToken(private val client: OkHttpClient, private val label: String) {

    private var token: String? = null
    private var expiresAtMillis = 0L
    private var tokenFor: GoogleOAuthCredentials? = null

    @Synchronized
    fun get(creds: GoogleOAuthCredentials): String {
        val cached = token
        if (cached != null && tokenFor == creds && System.currentTimeMillis() < expiresAtMillis) return cached

        val form = FormBody.Builder()
            .add("client_id", creds.clientId)
            .add("client_secret", creds.clientSecret)
            .add("refresh_token", creds.refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        val request = Request.Builder().url(TOKEN_URL).post(form).build()

        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw GoogleAuthException("$label token refresh failed: HTTP ${response.code} ${body.take(300)}")
            }
            val json = JSONObject(body)
            val fresh = json.getString("access_token")
            // Refresh a minute early so a call never races the expiry.
            val lifetimeSec = json.optLong("expires_in", 3600L)
            token = fresh
            tokenFor = creds
            expiresAtMillis = System.currentTimeMillis() + (lifetimeSec - 60L) * 1000L
            return fresh
        }
    }

    /** Call on an HTTP 401 so the next [get] mints a new token. */
    @Synchronized
    fun invalidate() {
        token = null
    }

    companion object {
        private const val TOKEN_URL = "https://www.googleapis.com/oauth2/v4/token"
    }
}

class GoogleAuthException(message: String) : Exception(message)
