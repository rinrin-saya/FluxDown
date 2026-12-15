package com.fluxdown.app.service

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.fluxdown.app.actions.fileViewIntent
import com.fluxdown.app.actions.mimeForFile
import com.fluxdown.core.model.HostRef
import com.fluxdown.core.model.Task
import com.fluxdown.core.model.TaskStatus
import java.io.File

internal data class DownloadFileIntents(val open: Intent, val share: Intent)

/** Use the same completed-file checks for completion notifications and live-notification taps. */
internal fun completedDownloadFileIntents(context: Context, hostId: String, task: Task): DownloadFileIntents? {
    if (hostId != HostRef.Local.ID || task.status != TaskStatus.Completed || task.fileName.isEmpty()) return null
    if (task.fileMissing || task.isDirectory) return null
    val file = File(task.saveDir, task.fileName)
    val uri = try {
        if (!file.isFile) return null
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    } catch (e: IllegalArgumentException) {
        return null
    } catch (e: SecurityException) {
        return null
    }
    val mime = mimeForFile(file.name)
    val view = fileViewIntent(uri, mime) { it.resolveActivity(context.packageManager) != null }
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(task.fileName, uri) }
    val chooser = Intent.createChooser(send, task.fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return DownloadFileIntents(view, chooser)
}

/** A null target routes to task details. Never open or share bytes from an incomplete download. */
internal fun downloadNotificationTargetIntent(context: Context, hostId: String, task: Task?, share: Boolean): Intent? {
    if (hostId != HostRef.Local.ID || task == null) return null
    if (task.status == TaskStatus.Completed) {
        val intents = completedDownloadFileIntents(context, hostId, task) ?: return null
        return if (share) intents.share else intents.open
    }
    if (!share) return null
    val source = task.shareUrl
    if (source.isBlank() || listOf("torrent-file:", "blob:", "data:").any { source.trimStart().startsWith(it, ignoreCase = true) }) return null
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, source)
    return Intent.createChooser(send, task.fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun startDownloadNotificationTarget(context: Context, intent: Intent): Boolean {
    fun start(target: Intent): Boolean = try {
        context.startActivity(target)
        true
    } catch (e: ActivityNotFoundException) {
        Log.i("FluxDown", "notification action has no handler: "+e.javaClass.simpleName)
        false
    } catch (e: SecurityException) {
        Log.w("FluxDown", "notification action refused: "+e.javaClass.simpleName)
        false
    }
    if (start(intent)) return true
    val uri = intent.data
    return intent.action == Intent.ACTION_VIEW && uri != null && start(fileViewIntent(uri))
}
