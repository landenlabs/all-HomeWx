// ----------------------------------------------------------------------
// Copyright (c) 2026 LanDen Labs - Dennis Lang
// https://landenlabs.com
// ----------------------------------------------------------------------

package com.landenlabs.homewx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DriveSyncTest {

    private val zone = TimeZone.getTimeZone("America/New_York")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, minute, 0)
        }.timeInMillis

    @Test
    fun firstRunUploadsLastSevenCompleteDays() {
        val days = DriveSync.pendingDayStarts(null, at(2026, 11, 29, 9), 7, zone)
        assertEquals((22..28).map { at(2026, 11, it) }, days)
    }

    @Test
    fun onlyDaysAfterWatermark() {
        val days = DriveSync.pendingDayStarts(at(2026, 11, 26), at(2026, 11, 29, 9), 7, zone)
        assertEquals(listOf(at(2026, 11, 27), at(2026, 11, 28)), days)
    }

    @Test
    fun upToDateHasNothingPending() {
        assertTrue(DriveSync.pendingDayStarts(at(2026, 11, 28), at(2026, 11, 29, 9), 7, zone).isEmpty())
    }

    @Test
    fun yesterdayWaitsForSettleTimeAfterMidnight() {
        // 00:05 - yesterday's last polls may not be recorded yet, so it isn't complete.
        val early = DriveSync.pendingDayStarts(at(2026, 11, 27), at(2026, 11, 29, 0, 5), 7, zone)
        assertTrue(early.isEmpty())
        val later = DriveSync.pendingDayStarts(at(2026, 11, 27), at(2026, 11, 29, 0, 30), 7, zone)
        assertEquals(listOf(at(2026, 11, 28)), later)
    }

    @Test
    fun longGapIsCappedToMostRecentDays() {
        val days = DriveSync.pendingDayStarts(at(2026, 10, 1), at(2026, 11, 29, 9), 3, zone)
        assertEquals(listOf(at(2026, 11, 26), at(2026, 11, 27), at(2026, 11, 28)), days)
    }

    @Test
    fun dstFallBackDayEndsAtNextMidnight() {
        // 2026-11-01 is the US fall-back day: 25 hours long.
        val start = at(2026, 11, 1)
        assertEquals(at(2026, 11, 2), DriveSync.nextDayStart(start, zone))
        assertEquals(25L * 3600_000L, DriveSync.nextDayStart(start, zone) - start)
        val days = DriveSync.pendingDayStarts(at(2026, 10, 31), at(2026, 11, 2, 9), 7, zone)
        assertEquals(listOf(at(2026, 11, 1)), days)
    }

    @Test
    fun folderNameIsCleanedUp() {
        assertEquals("Kitchen", DriveSync.sanitizeFolderName("  Kitchen  "))
        assertEquals("Galaxy Tab-S9", DriveSync.sanitizeFolderName("Galaxy  Tab/S9"))
        assertEquals("", DriveSync.sanitizeFolderName("   "))
        assertEquals(60, DriveSync.sanitizeFolderName("x".repeat(100)).length)
    }
}
