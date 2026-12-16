package com.fluxdown.app.service

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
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

/** Keep native Live Updates, with a monochrome card glyph and default-level island artwork. */
internal fun applyDownloadNotificationIcon(builder: NotificationCompat.Builder, context: Context) {
    val hyperOs = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
        listOf("xiaomi", "redmi", "poco").any { Build.BRAND.equals(it, ignoreCase = true) }
    if (hyperOs && Build.VERSION.SDK_INT >= 36) {
        // Standard templates apply iconLevel; the island loads the resource at its default level.
        builder.setSmallIcon(R.drawable.ic_live_download, 1)
    } else {
        builder.setSmallIcon(if (hyperOs) R.mipmap.ic_launcher else R.drawable.ic_stat_app)
    }
    builder
        .setLargeIcon(null as Icon?)
        .addExtras(android.os.Bundle().apply {
            putParcelable("miui.appIcon", Icon.createWithResource(context, R.mipmap.ic_launcher))
            putBoolean("miui.isGrayscaleIcon", false)
        })
}
