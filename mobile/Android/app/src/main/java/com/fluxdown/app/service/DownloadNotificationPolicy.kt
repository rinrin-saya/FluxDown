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

/** Keep native Live Updates in automatic mode; an explicit Super Island choice uses them only as fallback. */
internal fun shouldUseLiveActivity(
    preferred: NotificationStyleChoice?,
    resolved: DownloadNotificationStyle,
    liveActivityAvailable: Boolean,
    completed: Boolean = false,
): Boolean = liveActivityAvailable &&
    (preferred == null || resolved == DownloadNotificationStyle.LiveActivity ||
        (completed && preferred == NotificationStyleChoice.SuperIsland && resolved == DownloadNotificationStyle.SuperIsland))

/** Share remains available everywhere except the dedicated Super Island completion card. */
internal fun completedNotificationIncludesShare(style: DownloadNotificationStyle): Boolean =
    style != DownloadNotificationStyle.SuperIsland
