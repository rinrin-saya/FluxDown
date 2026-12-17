package com.fluxdown.app.service

import com.fluxdown.app.data.NotificationStyleChoice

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
internal fun retainPausedIsland(status: com.fluxdown.core.model.TaskStatus?, island: Boolean): Boolean =
    island && status == com.fluxdown.core.model.TaskStatus.Paused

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

// speedText can also carry a localized pause message. Only adapt a numeric download rate.
private val decimalIslandSpeed = Regex("""[0-9]+\.[0-9]+ [A-Za-z]+/s""")

internal fun islandLeftLabel(completed: Boolean, title: String, speedText: String?): String {
    if (completed || speedText == null) return title
    // Some island text views draw an ASCII decimal point like a colon. Use SMALL FULL STOP
    // for this label only, keeping the formatter's precision, trailing zeros and unit.
    return if (decimalIslandSpeed.matches(speedText)) speedText.replace('.', '\uFE52') else speedText
}
