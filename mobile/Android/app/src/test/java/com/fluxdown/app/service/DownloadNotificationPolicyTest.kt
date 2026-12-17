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

    @Test fun nativeLiveActivityRemainsCombinedWithTheLegacyAutomaticIslandChoice() {
        assertTrue(shouldUseLiveActivity(null, DownloadNotificationStyle.SuperIsland, true))
        assertFalse(shouldUseLiveActivity(NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.SuperIsland, true))
        assertTrue(shouldUseLiveActivity(NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.LiveActivity, true))
        assertFalse(shouldUseLiveActivity(NotificationStyleChoice.LiveActivity, DownloadNotificationStyle.Ordinary, false))
    }

    @Test fun completedSuperIslandCardUsesLiveActivityWhenSupportedButKeepsIslandFallback() {
        assertFalse(shouldUseLiveActivity(
            NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.SuperIsland, true, completed = false,
        ))
        assertTrue(shouldUseLiveActivity(
            NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.SuperIsland, true, completed = true,
        ))
        assertFalse(shouldUseLiveActivity(
            NotificationStyleChoice.SuperIsland, DownloadNotificationStyle.SuperIsland, false, completed = true,
        ))
    }

    @Test fun superIslandCompletionOmitsShareButOtherStylesKeepIt() {
        assertFalse(completedNotificationIncludesShare(DownloadNotificationStyle.SuperIsland))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.LiveActivity))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.Ordinary))
    }
}
