package com.fluxdown.app.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.test.AndroidTestCase
import androidx.core.app.NotificationCompat
import com.fluxdown.app.HomeActivity
import com.fluxdown.app.R
import com.fluxdown.app.data.DeviceSettings
import com.fluxdown.app.i18n.str
import com.fluxdown.core.format.Format
import com.fluxdown.core.model.HlsFragmentProgress
import com.fluxdown.core.model.HostRef
import com.fluxdown.core.model.Task
import com.fluxdown.core.model.TaskStatus
import com.fluxdown.core.store.Transfer
import java.io.File

/** Run on API 36+ for Live Updates and on an older device for the ordinary notification fallback. */
class TaskProgressNotificationTest : AndroidTestCase() {
    private val rankAtMs = 1_700_000_000_000L

    fun testProgressCardKeepsContentIntentsAndStableRanking() {
        val transfer = transfer()
        val notification = build(transfer)
        assertEquals(transfer.fileName, NotificationCompat.getContentTitle(notification).toString())
        assertEquals("25%", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        val body = NotificationCompat.getContentText(notification).toString()
        assertTrue(body.contains(context.str(R.string.mobileDlNotifSpeed, "speed" to Format.speedOrZero(5).toString())))
        assertTrue(body.contains(context.str(
            R.string.mobileDlNotifRemaining, "time" to context.str(R.string.etaSeconds, "n" to 15),
        )))
        assertNotNull(notification.contentIntent)
        assertNotNull(notification.deleteIntent)
        assertEquals(0, NotificationCompat.getActionCount(notification))
        assertEquals(R.drawable.ic_stat_app, notification.smallIcon.resId)
        assertEquals(rankAtMs, notification.`when`)
        assertEquals(rankAtMs, build(transfer.copy(downloadedBytes = 75)).`when`)
        assertFalse(NotificationCompat.getShowWhen(notification))
        assertTrue(NotificationCompat.getOnlyAlertOnce(notification))
        assertEquals(Notification.CATEGORY_PROGRESS, notification.category)
        if (Build.VERSION.SDK_INT >= 36) {
            assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
            assertTrue(NotificationCompat.getOngoing(notification))
            assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
            assertEquals("25%", NotificationCompat.getShortCriticalText(notification))
            assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
        } else {
            assertFalse(NotificationCompat.isRequestPromotedOngoing(notification))
            assertFalse(NotificationCompat.getOngoing(notification))
            assertEquals(250, notification.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(1000, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        }
    }

    fun testUnknownSizeDoesNotInventPercentageOrEta() {
        val notification = build(transfer().copy(totalBytes = 0))
        assertNull(NotificationCompat.getShortCriticalText(notification))
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(2, NotificationCompat.getContentText(notification).toString().split(" · ").size)
        if (Build.VERSION.SDK_INT >= 36) {
            assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
        }
    }

    fun testHlsUsesFragmentProgressAndDoesNotInventByteEta() {
        val notification = build(transfer().copy(hlsFragments = HlsFragmentProgress(50, 100)))
        assertEquals("50%", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
        assertTrue(NotificationCompat.getContentText(notification).toString().contains(
            context.str(R.string.hlsFragmentProgress, "done" to 50, "total" to 100),
        ))
        assertEquals(2, NotificationCompat.getContentText(notification).toString().split(" · ").size)
        if (Build.VERSION.SDK_INT >= 36) {
            assertEquals("50%", NotificationCompat.getShortCriticalText(notification))
        }
    }

    fun testPreparingDoesNotRequestPromotionAndEmptyFileNameHasTitle() {
        val notification = build(transfer().copy(fileName = "", status = TaskStatus.Preparing))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(notification))
        assertFalse(NotificationCompat.getOngoing(notification))
        assertTrue(NotificationCompat.getContentTitle(notification).toString().isNotEmpty())
    }

    fun testInProgressCardsHaveNoActionsEvenWhenCompletionActionsAreEnabled() {
        val settings = DeviceSettings.of(context)
        val previous = settings.notifyActions
        try {
            settings.updateNotifyActions(true)
            for (transfer in listOf(
                transfer(),
                transfer().copy(totalBytes = 0),
                transfer().copy(hlsFragments = HlsFragmentProgress(50, 100)),
                transfer().copy(status = TaskStatus.Preparing),
            )) {
                val notification = build(transfer)
                assertEquals(0, NotificationCompat.getActionCount(notification))
                assertNotNull(notification.contentIntent)
                assertNotNull(notification.deleteIntent)
            }
        } finally {
            settings.updateNotifyActions(previous)
        }
    }

    fun testCompletedCardUsesFullProgressAndEndsLivePromotion() {
        val notification = completed()
        assertEquals(context.str(R.string.downloadCompleted), NotificationCompat.getContentTitle(notification).toString())
        assertEquals("archive.zip", NotificationCompat.getContentText(notification).toString())
        assertCompleted(notification)
    }

    fun testBatchedCompletionUsesTheSameFinalTemplate() {
        val title = context.str(R.string.mobileNotifCompletedSummary, "n" to 3)
        val notification = DownloadNotifier.buildCompletedNotification(
            context, title, "one.zip, two.zip, three.zip", HostRef.Local.ID,
            taskId = "", task = null, code = 9044, withActions = true,
        )
        assertEquals(title, NotificationCompat.getContentTitle(notification).toString())
        assertEquals("one.zip, two.zip, three.zip", NotificationCompat.getContentText(notification).toString())
        assertEquals(0, NotificationCompat.getActionCount(notification))
        assertCompleted(notification)
    }

    fun testCompletedFileActionsStillRespectThePreference() {
        val file = File.createTempFile("completed-progress-", ".zip", context.filesDir)
        try {
            val task = Task(
                taskId = "completed-progress", url = "https://example.com/archive.zip", originUrl = "",
                fileName = file.name, saveDir = file.parent.orEmpty(), status = TaskStatus.Completed,
                downloadedBytes = 1, totalBytes = 1,
            )
            val enabled = completed(task, withActions = true)
            assertEquals(2, NotificationCompat.getActionCount(enabled))
            assertEquals(context.str(R.string.mobileNotifActionOpen), enabled.actions[0].title.toString())
            assertEquals(context.str(R.string.mobileNotifActionShare), enabled.actions[1].title.toString())
            assertEquals(0, NotificationCompat.getActionCount(completed(task, withActions = false)))
            assertEquals(0, NotificationCompat.getActionCount(completed(task.copy(fileMissing = true), withActions = true)))
            assertEquals(0, NotificationCompat.getActionCount(completed(task.copy(isDirectory = true), withActions = true)))
            assertCompleted(enabled)
        } finally {
            assertTrue(file.delete())
        }
    }

    private fun completed(task: Task? = null, withActions: Boolean = false): Notification =
        DownloadNotifier.buildCompletedNotification(
            context, context.str(R.string.downloadCompleted), "archive.zip", HostRef.Local.ID,
            taskId = task?.taskId ?: "completed-progress", task = task, code = 9045, withActions = withActions,
        )

    private fun assertCompleted(notification: Notification) {
        assertEquals(R.drawable.ic_stat_app, notification.smallIcon.resId)
        assertNotNull(notification.contentIntent)
        assertFalse(NotificationCompat.getOngoing(notification))
        assertFalse(NotificationCompat.isRequestPromotedOngoing(notification))
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(0, notification.flags and Notification.FLAG_FOREGROUND_SERVICE)
        assertEquals(Notification.CATEGORY_STATUS, notification.category)
        assertNull(NotificationCompat.getShortCriticalText(notification))
        if (Build.VERSION.SDK_INT >= 36) {
            assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertEquals(PROGRESS_MAX, notification.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(PROGRESS_MAX, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
            assertEquals("100%", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
            assertFalse(NotificationCompat.hasPromotableCharacteristics(notification))
        } else {
            assertNull(notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        }
    }

    private fun build(transfer: Transfer): Notification {
        val open = PendingIntent.getActivity(
            context, 9042, Intent(context, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val dismiss = PendingIntent.getBroadcast(
            context, 9042, Intent("com.fluxdown.app.test.DISMISS").setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return buildTaskProgressNotification(context, transfer, rankAtMs, open, dismiss)
    }

    private fun transfer() = Transfer("test-live-update", "archive.zip", 25, 100, 5, TaskStatus.Downloading)
}
