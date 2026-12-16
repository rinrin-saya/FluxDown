package com.fluxdown.app.service

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat

internal const val EXTRA_COMPLETED_DOWNLOAD = "fluxdown.completedDownload"

/** Opens the captured file target without creating or foregrounding HomeActivity. */
class CompletedNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DownloadNotifier.dismissCompletedNotification(this, intent)
        val target = IntentCompat.getParcelableExtra(intent, EXTRA_TARGET, Intent::class.java)
        if (target != null) startDownloadNotificationTarget(this, target)
        finish()
    }

    companion object {
        private const val EXTRA_TARGET = "fluxdown.completedTarget"

        internal fun pending(
            context: Context, target: Intent, code: Int, identity: Uri, action: String,
            tag: String, id: Int,
        ): PendingIntent {
            val request = Intent(context, CompletedNotificationActivity::class.java)
                .setAction(action).setData(identity)
                .putExtra(EXTRA_TARGET, target)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_TAG, tag)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(context, code, request,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
