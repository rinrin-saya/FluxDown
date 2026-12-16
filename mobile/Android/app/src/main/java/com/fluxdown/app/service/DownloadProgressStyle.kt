package com.fluxdown.app.service

import androidx.core.app.NotificationCompat

internal const val PROGRESS_MAX = 1000

/** Shared native template for an active download and its completed result on Android 16+. */
internal fun applyDownloadProgressStyle(builder: NotificationCompat.Builder, fraction: Float?, ongoing: Boolean) {
    val style = NotificationCompat.ProgressStyle()
    if (fraction == null) {
        style.setProgressIndeterminate(true)
    } else {
        style.addProgressSegment(NotificationCompat.ProgressStyle.Segment(PROGRESS_MAX).setColor(NotificationTint))
            .setProgress((fraction * PROGRESS_MAX).toInt())
    }
    builder.setOngoing(ongoing)
        .setRequestPromotedOngoing(ongoing)
        .setShortCriticalText(if (ongoing && fraction != null) "${(fraction * 100).toInt()}%" else null)
        .setStyle(style)
}
