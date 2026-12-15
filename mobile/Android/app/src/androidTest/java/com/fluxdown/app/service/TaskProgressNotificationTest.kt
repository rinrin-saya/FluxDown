package com.fluxdown.app.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.test.AndroidTestCase
import androidx.core.app.NotificationCompat
import com.fluxdown.app.HomeActivity
import com.fluxdown.app.R
import com.fluxdown.app.i18n.str
import com.fluxdown.core.format.Format
import com.fluxdown.core.model.HlsFragmentProgress
import com.fluxdown.core.model.TaskStatus
import com.fluxdown.core.store.Transfer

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
        assertEquals(2, notification.actions.size)
        assertEquals(context.str(R.string.mobileNotifActionOpen), notification.actions[0].title.toString())
        assertEquals(context.str(R.string.mobileNotifActionShare), notification.actions[1].title.toString())
        assertNotNull(notification.actions[0].actionIntent)
        assertNotNull(notification.actions[1].actionIntent)
        assertFalse(notification.actions[0].actionIntent == notification.actions[1].actionIntent)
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

    fun testActionsCanBeDisabledWithoutLosingProgress() {
        val notification = build(transfer(), withActions = false)
        assertEquals(0, NotificationCompat.getActionCount(notification))
        assertEquals("25%", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
    }

    private fun build(transfer: Transfer, withActions: Boolean = true): Notification {
        val open = PendingIntent.getActivity(
            context, 9042, Intent(context, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val dismiss = PendingIntent.getBroadcast(
            context, 9042, Intent("com.fluxdown.app.test.DISMISS").setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val openFile = PendingIntent.getActivity(
            context, 9042, Intent(context, HomeActivity::class.java).setAction(NotificationIntents.ACTION_OPEN_FILE),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val share = PendingIntent.getActivity(
            context, 9042, Intent(context, HomeActivity::class.java).setAction(NotificationIntents.ACTION_SHARE),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return buildTaskProgressNotification(context, transfer, rankAtMs, open, dismiss, openFile, share, withActions)
    }

    private fun transfer() = Transfer("test-live-update", "archive.zip", 25, 100, 5, TaskStatus.Downloading)
}
