package com.fluxdown.app.service

import android.content.Intent
import android.net.Uri
import android.test.AndroidTestCase
import androidx.core.content.IntentCompat
import com.fluxdown.core.model.HostRef
import com.fluxdown.core.model.Task
import com.fluxdown.core.model.TaskStatus
import java.io.File

class DownloadNotificationActionsTest : AndroidTestCase() {
    fun testDownloadingNeverSharesAPartialOrOldFile() {
        val file = File.createTempFile("notification-partial-", ".zip", context.filesDir)
        try {
            file.writeText("partial")
            val downloading = task(file).copy(status = TaskStatus.Downloading)
            assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, downloading, share = false))
            val send = target(requireNotNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, downloading, share = true)))
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("text/plain", send.type)
            assertEquals(downloading.originUrl, send.getStringExtra(Intent.EXTRA_TEXT))
            assertFalse(send.hasExtra(Intent.EXTRA_STREAM))
        } finally {
            assertTrue(file.delete())
        }
    }

    fun testCompletedFileUsesContentUriAndReadOnlySharing() {
        val file = File.createTempFile("notification-completed-", ".zip", context.filesDir)
        try {
            file.writeText("complete")
            val done = task(file)
            val open = target(requireNotNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, done, share = false)))
            assertEquals(Intent.ACTION_VIEW, open.action)
            assertEquals("content", open.data?.scheme)
            assertReadOnly(open)
            val share = target(requireNotNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, done, share = true)))
            assertEquals(Intent.ACTION_SEND, share.action)
            val uri = IntentCompat.getParcelableExtra(share, Intent.EXTRA_STREAM, Uri::class.java)
            assertNotNull(uri)
            assertEquals(uri, share.clipData?.getItemAt(0)?.uri)
            assertEquals("content", uri?.scheme)
            assertFalse(share.hasExtra(Intent.EXTRA_TEXT))
            assertReadOnly(share)
        } finally {
            assertTrue(file.delete())
        }
    }

    fun testMissingDirectoryAndRemoteFilesRouteToDetails() {
        val missing = task(File(context.filesDir, "not-a-downloaded-file.zip"))
        assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, missing, share = false))
        assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, missing, share = true))
        assertNull(downloadNotificationTargetIntent(context, "remote", missing.copy(status = TaskStatus.Downloading), share = true))
        assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, null, share = true))
        val directory = missing.copy(fileName = context.filesDir.name, saveDir = context.filesDir.parent.orEmpty(), isDirectory = true)
        assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, directory, share = true))
    }

    fun testShareUsesCurrentSourceAndRejectsLocalSentinels() {
        val downloading = task(File(context.filesDir, "a.bin")).copy(status = TaskStatus.Downloading, originUrl = "")
        val send = target(requireNotNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, downloading, share = true)))
        assertEquals(downloading.url, send.getStringExtra(Intent.EXTRA_TEXT))
        for (source in listOf("", "torrent-file://internal", "blob:https://example.com/a", "data:text/plain,secret")) {
            assertNull(downloadNotificationTargetIntent(context, HostRef.Local.ID, downloading.copy(url = source), share = true))
        }
    }

    fun testPendingIntentsDistinguishTaskAndActionWithoutHashingIds() {
        val first = Uri.Builder().scheme("fluxdown").authority("task-progress").appendPath("任务 / one").build()
        val second = Uri.Builder().scheme("fluxdown").authority("task-progress").appendPath("任务 / two").build()
        val open = NotificationIntents.pending(context, HostRef.Local.ID, "任务 / one", 9043, first, NotificationIntents.ACTION_OPEN_FILE)
        val share = NotificationIntents.pending(context, HostRef.Local.ID, "任务 / one", 9043, first, NotificationIntents.ACTION_SHARE)
        val other = NotificationIntents.pending(context, HostRef.Local.ID, "任务 / two", 9043, second, NotificationIntents.ACTION_SHARE)
        try {
            assertFalse(open == share)
            assertFalse(share == other)
        } finally {
            open.cancel()
            share.cancel()
            other.cancel()
        }
    }

    private fun target(intent: Intent): Intent =
        if (intent.action == Intent.ACTION_CHOOSER) {
            requireNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
        } else intent

    private fun assertReadOnly(intent: Intent) {
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    private fun task(file: File) = Task(
        taskId = "notification-test", url = "https://example.com/file.zip", originUrl = "https://example.com/source",
        fileName = file.name, saveDir = file.parent.orEmpty(), status = TaskStatus.Completed,
        downloadedBytes = 100, totalBytes = 100,
    )
}
