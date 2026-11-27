// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * ON-DEVICE live test: runs NestApiClient on a phone/tablet/emulator against the real Google
 * Smart Device Management API, so it exercises the device's network stack, the real
 * org.json and the BuildConfig credentials baked into the debug APK.
 *
 * Needs NEST_PROJECT_ID / NEST_CLIENT_ID / NEST_CLIENT_SECRET / NEST_REFRESH_TOKEN in
 * local.properties - only the wxdata debug build carries them (see docs/setup-nest.md). Without
 * them (e.g. the standard flavor) the test is skipped, not failed.
 *
 * Run (device connected):
 *   ./gradlew :app:connectedWxdataDebugAndroidTest \
 *       -Pandroid.testInstrumentationRunnerArguments.class=com.landenlabs.homewx.data.NestApiClientDeviceTest
 * Output:  adb logcat -s NestDeviceTest
 *
 * SDM quota is roughly 5 requests/minute, so the test makes a single devices.list call.
 */
@RunWith(AndroidJUnit4::class)
class NestApiClientDeviceTest {

    @Test
    fun readsThermostatTemperatureAndRunState() {
        val client = NestApiClient()
        assumeTrue("Nest credentials not set in local.properties - skipping", client.isConfigured)

        // Network is not allowed on the main thread; the instrumentation thread is fine.
        val thermostats = client.listThermostats()
        assertTrue("No thermostat returned for this project/home", thermostats.isNotEmpty())

        for (t in thermostats) {
            Log.i(TAG, "Thermostat '${t.displayName}' (${t.name})")
            Log.i(TAG, "  online     : ${t.online}")
            Log.i(TAG, "  house temp : ${t.temperatureF.fmtF()}")
            Log.i(TAG, "  heat target: ${t.setpointHeatF.fmtF()}")
            Log.i(TAG, "  cool target: ${t.setpointCoolF.fmtF()}")
            Log.i(TAG, "  mode       : ${t.mode}")
            Log.i(TAG, "  run state  : ${t.hvacStatus}")
        }

        val t = thermostats.first()
        assertTrue("Thermostat is offline", t.online)
        assertNotNull("House temperature missing", t.temperatureF)
        assertTrue("House temperature implausible: ${t.temperatureF}", t.temperatureF!! in 20.0..120.0)
        assertTrue("Run state unknown", t.hvacStatus != NestHvacStatus.UNKNOWN)
    }

    private fun Double?.fmtF(): String = if (this == null) "n/a" else String.format("%.1f°F", this)

    companion object {
        private const val TAG = "NestDeviceTest"
    }
}
