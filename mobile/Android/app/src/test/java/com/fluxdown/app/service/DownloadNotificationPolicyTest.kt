package com.fluxdown.app.service

import com.fluxdown.app.data.NotificationStyleChoice
import com.fluxdown.core.format.FileSizeUnits
import com.fluxdown.core.format.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNotificationPolicyTest {
    @Test fun automaticSelectionRetainsXiaomiThenLiveActivityPriority() {
        for (live in listOf(false, true)) {
            assertEquals(DownloadNotificationStyle.SuperIsland, downloadNotificationStyle(null, true, true, live))
        }
        for (island in listOf(false, true)) {
            for (ready in listOf(false, true)) {
                if (island && ready) continue
                assertEquals(DownloadNotificationStyle.LiveActivity, downloadNotificationStyle(null, island, ready, true))
                assertEquals(DownloadNotificationStyle.Ordinary, downloadNotificationStyle(null, island, ready, false))
            }
        }
    }

    @Test fun standardChoiceAlwaysUsesOrdinaryNotifications() {
        assertEquals(
            DownloadNotificationStyle.Ordinary,
            downloadNotificationStyle(NotificationStyleChoice.Standard, islandAvailable = true, methodReady = true, liveActivityAvailable = true),
        )
        assertFalse(shouldUseLiveActivity(NotificationStyleChoice.Standard, DownloadNotificationStyle.Ordinary, true))
    }

    @Test fun liveActivityChoiceFallsBackToOrdinaryWhenUnavailable() {
        assertEquals(
            DownloadNotificationStyle.LiveActivity,
            downloadNotificationStyle(NotificationStyleChoice.LiveActivity, islandAvailable = true, methodReady = true, liveActivityAvailable = true),
        )
        assertEquals(
            DownloadNotificationStyle.Ordinary,
            downloadNotificationStyle(NotificationStyleChoice.LiveActivity, islandAvailable = true, methodReady = true, liveActivityAvailable = false),
        )
    }

    @Test fun superIslandChoiceFallsBackToLiveActivityThenOrdinary() {
        assertEquals(
            DownloadNotificationStyle.SuperIsland,
            downloadNotificationStyle(NotificationStyleChoice.SuperIsland, islandAvailable = true, methodReady = true, liveActivityAvailable = true),
        )
        assertEquals(
            DownloadNotificationStyle.LiveActivity,
            downloadNotificationStyle(NotificationStyleChoice.SuperIsland, islandAvailable = false, methodReady = true, liveActivityAvailable = true),
        )
        assertEquals(
            DownloadNotificationStyle.Ordinary,
            downloadNotificationStyle(NotificationStyleChoice.SuperIsland, islandAvailable = true, methodReady = false, liveActivityAvailable = false),
        )
    }

    @Test fun islandDoesNotCompeteWithNativeLiveActivity() {
        assertFalse(shouldUseLiveActivity(null, DownloadNotificationStyle.SuperIsland, true))
        assertFalse(shouldUseLiveActivity(NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.SuperIsland, true))
        assertTrue(shouldUseLiveActivity(NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.LiveActivity, true))
        assertFalse(shouldUseLiveActivity(NotificationStyleChoice.LiveActivity, DownloadNotificationStyle.Ordinary, false))
    }

    @Test fun pausingRetainsOnlySuperIslandCards() {
        for (status in com.fluxdown.core.model.TaskStatus.entries) {
            assertEquals(status == com.fluxdown.core.model.TaskStatus.Paused, retainPausedIsland(status, true))
            assertFalse(retainPausedIsland(status, false))
        }
        assertFalse(retainPausedIsland(null, true))
    }

    @Test fun primaryIslandActionFollowsTaskState() {
        assertEquals(IslandActionStyle.Pause, islandActionStyle(0, completed = false, paused = false))
        assertEquals(IslandActionStyle.Resume, islandActionStyle(0, completed = false, paused = true))
        assertEquals(IslandActionStyle.Open, islandActionStyle(0, completed = true, paused = false))
        assertEquals(IslandActionStyle.Default, islandActionStyle(1, completed = false, paused = true))
        assertEquals(IslandActionStyle.Default, islandActionStyle(1, completed = true, paused = false))
    }

    @Test fun bigIslandOnlyForcesFullProgressOnCompletion() {
        for (progress in listOf(null, 0, 31, 100)) {
            assertEquals(progress, islandRightProgress(completed = false, progress = progress))
            assertEquals(100, islandRightProgress(completed = true, progress = progress))
        }
    }

    @Test fun collapsedSpeedUsesASingleDotWithoutChangingPrecisionOrUnits() {
        for (units in FileSizeUnits.entries) {
            val kb = if (units == FileSizeUnits.Iec) "KiB/s" else "KB/s"
            val mb = if (units == FileSizeUnits.Iec) "MiB/s" else "MB/s"
            for ((bps, expected) in listOf(
                1_536L to "1﹒50 $kb", 2_048L to "2﹒00 $kb",
                1_646_264L to "1﹒57 $mb", 20_971_520L to "20﹒0 $mb",
                21_076_378L to "20﹒1 $mb", 314_368L to "307 $kb", 438_272L to "428 $kb",
            )) {
                val raw = checkNotNull(Format.speed(bps, units)).toString()
                assertEquals(expected, islandLeftLabel(false, "archive.zip", raw))
                assertEquals(expected.replace('\uFE52', '.'), raw)
            }
        }
    }

    @Test fun collapsedSpeedLeavesStatusAndFallbackTitlesAlone() {
        val file = "archive.1.57.zip"
        assertEquals("0 B/s", islandLeftLabel(false, file, Format.speedOrZero(0).toString()))
        assertEquals("Paused...", islandLeftLabel(false, file, "Paused..."))
        assertEquals("Paused 1.57", islandLeftLabel(false, file, "Paused 1.57"))
        assertEquals(file, islandLeftLabel(false, file, null))
        assertEquals(file, islandLeftLabel(true, file, "1.57 MB/s"))
        assertEquals("1.57 MB/s", islandLeftLabel(true, "1.57 MB/s", null))
    }

    @Test fun superIslandCompletionOmitsShareButOtherStylesKeepIt() {
        assertFalse(completedNotificationIncludesShare(DownloadNotificationStyle.SuperIsland))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.LiveActivity))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.Ordinary))
    }
}
