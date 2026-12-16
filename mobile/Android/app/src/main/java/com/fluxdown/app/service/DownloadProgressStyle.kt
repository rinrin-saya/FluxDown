package com.fluxdown.app.service

import android.content.Context
import android.graphics.drawable.Icon
import androidx.core.app.NotificationCompat
import com.fluxdown.app.R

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

/** HyperOS reads the leading app icon from extras; largeIcon occupies the trailing slot. */
internal fun applyDownloadNotificationIcon(builder: NotificationCompat.Builder, context: Context) {
    builder.setSmallIcon(R.drawable.ic_stat_app)
        .setLargeIcon(null as Icon?)
        .addExtras(android.os.Bundle().apply {
            putParcelable("miui.appIcon", Icon.createWithResource(context, R.mipmap.ic_launcher))
        })
}
