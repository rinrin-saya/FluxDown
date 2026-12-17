package com.fluxdown.app.service

/** Ordered presentation choice; permission failures follow the same path as missing capabilities. */
internal enum class DownloadNotificationStyle { SuperIsland, LiveActivity, Ordinary }

internal fun downloadNotificationStyle(island: Boolean, methodReady: Boolean, liveActivity: Boolean): DownloadNotificationStyle = when {
    island && methodReady -> DownloadNotificationStyle.SuperIsland
    liveActivity -> DownloadNotificationStyle.LiveActivity
    else -> DownloadNotificationStyle.Ordinary
}
