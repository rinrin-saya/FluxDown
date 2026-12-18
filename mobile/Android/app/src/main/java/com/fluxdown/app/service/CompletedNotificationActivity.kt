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
        // This invisible caller must not take system-bar focus during the handoff to the reader.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        super.onCreate(savedInstanceState)
        DownloadNotifier.dismissCompletedNotification(this, intent)
        if (savedInstanceState != null) return
        if (intent.action == NotificationIntents.ACTION_DISMISS_COMPLETED) {
            finish()
            return
        }
        val target = IntentCompat.getParcelableExtra(intent, EXTRA_TARGET, Intent::class.java)
        if (target == null) {
            finish()
            return
        }
        val launched = launchReader(target) ||
            (target.action == Intent.ACTION_VIEW && target.data?.let {
                launchReader(com.fluxdown.app.actions.fileViewIntent(it))
            } == true)
        if (!launched) finish()
    }

    private fun launchReader(target: Intent): Boolean = try {
        // Keep the transparent caller alive while the external reader holds its URI grant.
        @Suppress("DEPRECATION")
        startActivityForResult(completedTargetForResult(target), REQUEST_FILE)
        true
    } catch (e: android.content.ActivityNotFoundException) {
        android.util.Log.i("FluxDown", "notification action has no handler: " + e.javaClass.simpleName)
        false
    } catch (e: SecurityException) {
        android.util.Log.w("FluxDown", "notification action refused: " + e.javaClass.simpleName)
        false
    }

    @Deprecated("Activity result callback retained for the transparent file opener")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_FILE) finish()
    }

    companion object {
        private const val REQUEST_FILE = 1
        private const val EXTRA_TARGET = "fluxdown.completedTarget"

        internal fun pending(
            context: Context, target: Intent, code: Int, identity: Uri, action: String,
            tag: String, id: Int,
        ): PendingIntent {
            val request = Intent(context, CompletedNotificationActivity::class.java)
                .setAction(action).setData(identity)
                .putExtra(EXTRA_TARGET, target)
                .apply { clipData = target.clipData ?: target.data?.let { android.content.ClipData.newRawUri(null, it) } }
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_TAG, tag)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(context, code, request,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        internal fun dismissPending(
            context: Context, code: Int, identity: Uri, tag: String, id: Int,
        ): PendingIntent {
            val request = Intent(context, CompletedNotificationActivity::class.java)
                .setAction(NotificationIntents.ACTION_DISMISS_COMPLETED)
                .setData(identity)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_TAG, tag)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(context, code, request,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}

/** NEW_TASK would detach the external reader and deliver its result before it reads the file. */
internal fun completedTargetForResult(target: Intent): Intent = Intent(target).apply {
    flags = flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
    if (data?.scheme == "content") {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (clipData == null) clipData = android.content.ClipData.newRawUri(null, data)
    }
    if (action == Intent.ACTION_CHOOSER) {
        IntentCompat.getParcelableExtra(this, Intent.EXTRA_INTENT, Intent::class.java)?.let {
            putExtra(Intent.EXTRA_INTENT, completedTargetForResult(it))
        }
    }
}
