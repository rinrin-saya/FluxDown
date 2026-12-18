package com.fluxdown.app.service

import com.fluxdown.app.data.NotificationStyleChoice
import com.fluxdown.core.format.Format
import com.fluxdown.core.model.HlsFragmentProgress
import com.fluxdown.core.model.TaskStatus
import com.fluxdown.core.store.Connection
import com.fluxdown.core.store.HostState

/** User choice resolved against the device's available notification capabilities. */
internal enum class DownloadNotificationStyle { SuperIsland, LiveActivity, Ordinary }

internal fun downloadNotificationStyle(
    preferred: NotificationStyleChoice?,
    islandAvailable: Boolean,
    methodReady: Boolean,
    liveActivityAvailable: Boolean,
): DownloadNotificationStyle = when {
    preferred == NotificationStyleChoice.Standard -> DownloadNotificationStyle.Ordinary
    preferred == NotificationStyleChoice.LiveActivity ->
        if (liveActivityAvailable) DownloadNotificationStyle.LiveActivity else DownloadNotificationStyle.Ordinary
    (preferred == null || preferred == NotificationStyleChoice.SuperIsland) && islandAvailable && methodReady ->
        DownloadNotificationStyle.SuperIsland
    liveActivityAvailable -> DownloadNotificationStyle.LiveActivity
    else -> DownloadNotificationStyle.Ordinary
}

/** Xiaomi owns both download and completion cards; native promotion is only a fallback. */
internal fun shouldUseLiveActivity(
    preferred: NotificationStyleChoice?,
    resolved: DownloadNotificationStyle,
    liveActivityAvailable: Boolean,
): Boolean = liveActivityAvailable && resolved == DownloadNotificationStyle.LiveActivity &&
    preferred != NotificationStyleChoice.Standard

/** Pausing an existing Xiaomi task retains its card without retaining the download service. */
internal fun retainPausedIsland(status: TaskStatus?, island: Boolean): Boolean =
    island && status == TaskStatus.Paused

internal data class PausedIslandTaskProgress(
    val fileName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val hlsFragments: HlsFragmentProgress?,
)

internal data class PausedIslandTaskKey(
    val taskId: String,
    val status: TaskStatus,
    val progress: PausedIslandTaskProgress?,
)

internal data class PausedIslandSyncKey(
    val connection: Connection,
    val tasksLoading: Boolean,
    val tasks: List<PausedIslandTaskKey>,
)

/** Track bytes only while paused; active progress already has a throttled notification path. */
internal fun pausedIslandSyncKey(state: HostState): PausedIslandSyncKey =
    PausedIslandSyncKey(
        connection = state.connection,
        tasksLoading = state.tasksLoading,
        tasks = state.tasks.map { task ->
            val paused = task.status == TaskStatus.Paused
            PausedIslandTaskKey(
                taskId = task.taskId,
                status = task.status,
                progress = if (paused) PausedIslandTaskProgress(
                    fileName = task.fileName,
                    downloadedBytes = task.downloadedBytes,
                    totalBytes = task.totalBytes,
                    hlsFragments = state.runtime[task.taskId]?.hlsFragments,
                ) else null,
            )
        },
    )

internal data class PausedIslandNotificationContent(val title: String, val details: String)

internal fun pausedIslandNotificationNeedsRefresh(
    alreadyPaused: Boolean,
    previous: PausedIslandNotificationContent?,
    current: PausedIslandNotificationContent,
): Boolean = !alreadyPaused || previous != current

/** Share remains available everywhere except the dedicated Super Island completion card. */
internal fun completedNotificationIncludesShare(style: DownloadNotificationStyle): Boolean =
    style != DownloadNotificationStyle.SuperIsland

internal enum class IslandActionStyle { Default, Pause, Resume, Open }

/** Only the first notification action represents the task's primary control. */
internal fun islandActionStyle(index: Int, completed: Boolean, paused: Boolean): IslandActionStyle = when {
    index != 0 -> IslandActionStyle.Default
    completed -> IslandActionStyle.Open
    paused -> IslandActionStyle.Resume
    else -> IslandActionStyle.Pause
}

/** Completion is definitive even for transfers whose byte count was unknown. */
internal fun islandRightProgress(completed: Boolean, progress: Int?): Int? = if (completed) 100 else progress

/** Preserve the formatter's standard decimal point, fractional precision and units. */
internal fun islandSpeedLabel(bps: Long): String = Format.speedOrZero(bps).toString()
