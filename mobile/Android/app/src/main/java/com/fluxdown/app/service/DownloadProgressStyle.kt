package com.fluxdown.app.service

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.app.NotificationCompat
import com.fluxdown.app.R

internal const val PROGRESS_MAX = 1000

/** Shared native template for an active download and its completed result on Android 16+. */
internal fun applyDownloadProgressStyle(builder: NotificationCompat.Builder, fraction: Float?, ongoing: Boolean) {
    builder.setOngoing(ongoing)
        .setRequestPromotedOngoing(ongoing)
        .setShortCriticalText(if (ongoing && fraction != null) "${(fraction * 100).toInt()}%" else null)
    if (usesHyperOsDownloadTemplate) {
        // Keep Live Update eligibility while avoiding HyperOS's segmented-template icon rendering.
        builder.setStyle(null)
            .setColorized(true)
            .setProgress(PROGRESS_MAX, fraction?.let { (it * PROGRESS_MAX).toInt() } ?: 0, fraction == null)
        return
    }
    val style = NotificationCompat.ProgressStyle()
    if (fraction == null) {
        style.setProgressIndeterminate(true)
    } else {
        style.addProgressSegment(NotificationCompat.ProgressStyle.Segment(PROGRESS_MAX).setColor(NotificationTint))
            .setProgress((fraction * PROGRESS_MAX).toInt())
    }
    builder.setStyle(style)
}

/** HyperOS Live Updates also read smallIcon for the card and chip; largeIcon occupies the trailing slot. */
internal fun applyDownloadNotificationIcon(builder: NotificationCompat.Builder, context: Context) {
    builder.setSmallIcon(if (usesHyperOsDownloadTemplate) R.mipmap.ic_launcher else R.drawable.ic_stat_app)
        .setLargeIcon(null as Icon?)
        .addExtras(android.os.Bundle().apply {
            putParcelable("miui.appIcon", Icon.createWithResource(context, R.mipmap.ic_launcher))
            putBoolean("miui.isGrayscaleIcon", false)
        })
}

private val usesHyperOsDownloadTemplate: Boolean
    get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
        listOf("xiaomi", "redmi", "poco").any { Build.BRAND.equals(it, ignoreCase = true) }
