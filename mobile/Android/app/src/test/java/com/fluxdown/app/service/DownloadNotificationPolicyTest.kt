package com.fluxdown.app.service

import com.fluxdown.app.data.NotificationStyleChoice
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

    @Test fun islandFontBindsOncePerTaskAndLayout() {
        val first = nextIslandTextState(null, hasRing = true)
        assertEquals(IslandTextPhase.Initial, first.phase)
        val bound = nextIslandTextState(first, hasRing = true)
        assertEquals(IslandTextPhase.BindNarrow, bound.phase)
        val other = nextIslandTextState(null, hasRing = false)
        assertEquals(IslandTextPhase.Initial, other.phase)
        val stable = nextIslandTextState(bound, hasRing = true)
        assertEquals(IslandTextPhase.Preserve, stable.phase)
        assertEquals(stable, nextIslandTextState(stable, hasRing = true))
        assertEquals(IslandTextPhase.BindNarrow, nextIslandTextState(other, hasRing = false).phase)
        assertEquals(first, nextIslandTextState(other, hasRing = true))
        assertEquals(other, nextIslandTextState(stable, hasRing = false))
    }

    @Test fun superIslandCompletionOmitsShareButOtherStylesKeepIt() {
        assertFalse(completedNotificationIncludesShare(DownloadNotificationStyle.SuperIsland))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.LiveActivity))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.Ordinary))
    }
}
