package com.fluxdown.app.service

import com.fluxdown.app.data.NotificationStyleChoice
import com.fluxdown.core.format.FileSizeUnits
import com.fluxdown.core.format.Format
import com.fluxdown.core.model.Task
import com.fluxdown.core.model.TaskStatus
import com.fluxdown.core.store.Connection
import com.fluxdown.core.store.HostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test fun pausedIslandSurvivesResumeStatesUntilTheActiveNoticeTakesOver() {
        val pausedOrResuming = setOf(TaskStatus.Pending, TaskStatus.Preparing, TaskStatus.Paused)
        for (status in TaskStatus.entries) {
            assertEquals(status in pausedOrResuming, retainPausedIsland(status, true))
            assertEquals(status in pausedOrResuming || status == TaskStatus.Downloading, retainTaskProgressIsland(status, true))
            assertFalse(retainPausedIsland(status, false))
            assertFalse(retainTaskProgressIsland(status, false))
        }
        assertFalse(retainPausedIsland(null, true))
        assertFalse(retainTaskProgressIsland(null, true))
    }

    @Test fun pausedIslandSyncKeyTracksPausedCheckpointsWithoutWatchingActiveTicks() {
        val paused = progressTask(TaskStatus.Paused, 10)
        assertNotEquals(
            pausedIslandSyncKey(localState(paused)),
            pausedIslandSyncKey(localState(paused.copy(downloadedBytes = 25))),
        )

        val active = progressTask(TaskStatus.Downloading, 10)
        assertEquals(
            pausedIslandSyncKey(localState(active)),
            pausedIslandSyncKey(localState(active.copy(downloadedBytes = 25))),
        )
        assertNotEquals(pausedIslandSyncKey(localState(paused)), pausedIslandSyncKey(localState(active)))
    }

    @Test fun pausedIslandNotificationRefreshesOnlyWhenItsDisplayedContentChanges() {
        val previous = PausedIslandNotificationContent("file.bin", "1 MB / 8 MB | 已暂停 | 12%")
        assertFalse(pausedIslandNotificationNeedsRefresh(true, previous, previous))
        assertTrue(
            pausedIslandNotificationNeedsRefresh(true, previous, previous.copy(details = "2 MB / 8 MB | 已暂停 | 25%")),
        )
        assertTrue(pausedIslandNotificationNeedsRefresh(false, null, previous))
    }

    @Test fun primaryIslandActionFollowsTaskState() {
        assertEquals(IslandActionStyle.Pause, islandActionStyle(0, completed = false, paused = false))
        assertEquals(IslandActionStyle.Resume, islandActionStyle(0, completed = false, paused = true))
        assertEquals(IslandActionStyle.Complete, islandActionStyle(0, completed = true, paused = false))
        assertEquals(IslandActionStyle.Open, islandActionStyle(1, completed = true, paused = false))
        assertEquals(IslandActionStyle.Default, islandActionStyle(1, completed = false, paused = true))
        assertEquals(IslandActionStyle.Default, islandActionStyle(2, completed = true, paused = false))
    }

    @Test fun bigIslandOnlyForcesFullProgressOnCompletion() {
        for (progress in listOf(null, 0, 31, 100)) {
            assertEquals(progress, islandRightProgress(completed = false, progress = progress))
            assertEquals(100, islandRightProgress(completed = true, progress = progress))
        }
    }

    @Test fun collapsedSpeedLabelKeepsFractionalPrecisionInTheFormatterUnit() {
        for (units in FileSizeUnits.entries) withUnits(units) {
            val kb = if (units == FileSizeUnits.Iec) "KiB/s" else "KB/s"
            val mb = if (units == FileSizeUnits.Iec) "MiB/s" else "MB/s"
            val tb = if (units == FileSizeUnits.Iec) "TiB/s" else "TB/s"
            for ((bps, expected) in listOf(
                0L to "0 B/s", 1L to "1 B/s", 1_023L to "1023 B/s",
                1_024L to "1.00 $kb", 1_536L to "1.50 $kb", 2_048L to "2.00 $kb",
                314_368L to "307 $kb", 438_272L to "428 $kb",
                1_646_264L to "1.57 $mb", 20_971_520L to "20.0 $mb", 21_076_378L to "20.1 $mb",
                1_099_511_627_776L to "1.00 $tb",
            )) {
                assertEquals(expected, islandSpeedLabel(bps))
            }
        }
    }

    @Test fun collapsedSpeedLabelUsesStandardPunctuationAndKeepsAPositiveRate() {
        val shape = Regex("""[0-9]+(?:[.][0-9]+)? [A-Za-z]+/s""")
        for (units in FileSizeUnits.entries) withUnits(units) {
            for (bps in listOf(
                Long.MIN_VALUE, -1L, 0L, 1L, 512L, 1_023L, 1_024L, 1_536L, 2_048L, 100_000L,
                314_368L, 438_272L, 1_646_264L, 21_076_378L, 1_099_511_627_776L, Long.MAX_VALUE,
            )) {
                val label = islandSpeedLabel(bps)
                assertTrue(label, shape.matches(label))
                assertFalse(label, label.any { it == ':' || it == '\uFE52' || it == '\u00B7' })
                if (bps > 0) assertFalse(label, label.startsWith("0 "))
            }
        }
    }

    @Test fun collapsedSpeedLabelLeavesTheExpandedPrecisionAlone() {
        withUnits(FileSizeUnits.Legacy) {
            assertEquals("1.57 MB/s", Format.speedOrZero(1_646_264L).toString())
            assertEquals("1.57 MB/s", islandSpeedLabel(1_646_264L))
            assertEquals("20.1 MB/s", Format.speedOrZero(21_076_378L).toString())
            assertEquals("20.1 MB/s", islandSpeedLabel(21_076_378L))
        }
    }

    @Test fun superIslandCompletionOmitsShareButOtherStylesKeepIt() {
        assertFalse(completedNotificationIncludesShare(DownloadNotificationStyle.SuperIsland))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.LiveActivity))
        assertTrue(completedNotificationIncludesShare(DownloadNotificationStyle.Ordinary))
    }
    private fun progressTask(status: TaskStatus, downloadedBytes: Long) = Task(
        taskId = "task", url = "https://example.test/file", originUrl = "", fileName = "file.bin", saveDir = "",
        status = status, downloadedBytes = downloadedBytes, totalBytes = 100,
    )

    private fun localState(task: Task) = HostState(connection = Connection.Live, tasks = listOf(task))

    /** The formatter's unit preference is global; restore it so unrelated tests keep their own setting. */
    private fun withUnits(units: FileSizeUnits, block: () -> Unit) {
        val previous = Format.fileSizeUnits
        try {
            Format.setFileSizeUnits(units)
            block()
        } finally {
            Format.setFileSizeUnits(previous)
        }
    }

}
