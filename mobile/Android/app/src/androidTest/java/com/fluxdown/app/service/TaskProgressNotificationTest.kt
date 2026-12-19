package com.fluxdown.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.test.AndroidTestCase
import androidx.core.app.NotificationCompat
import com.fluxdown.app.HomeActivity
import com.fluxdown.app.R
import com.fluxdown.app.data.DeviceSettings
import com.fluxdown.app.data.NotificationStyleChoice
import com.fluxdown.app.i18n.str
import com.fluxdown.core.format.Format
import com.fluxdown.core.model.HlsFragmentProgress
import com.fluxdown.core.model.HostRef
import com.fluxdown.core.model.Task
import com.fluxdown.core.model.TaskStatus
import com.fluxdown.core.store.Transfer
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Run on API 36+ for Live Updates and on an older device for the ordinary notification fallback. */
class TaskProgressNotificationTest : AndroidTestCase() {
    private var previousMethod = "none"
    private var previousStyle: NotificationStyleChoice? = null

    override fun setUp() {
        super.setUp()
        val settings = DeviceSettings.of(context)
        previousMethod = settings.notificationMethod
        previousStyle = settings.notificationStyleChoice
        settings.updateNotificationMethod("none")
        settings.updateNotificationStyleChoice(NotificationStyleChoice.LiveActivity)
    }

    override fun tearDown() {
        val settings = DeviceSettings.of(context)
        settings.updateNotificationMethod(previousMethod)
        settings.updateNotificationStyleChoice(previousStyle)
        super.tearDown()
    }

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
        assertDownloadIcon(notification)
        assertEquals(rankAtMs, notification.`when`)
        assertEquals(rankAtMs, build(transfer.copy(downloadedBytes = 75)).`when`)
        assertFalse(NotificationCompat.getShowWhen(notification))
        assertTrue(NotificationCompat.getOnlyAlertOnce(notification))
        assertEquals(Notification.CATEGORY_PROGRESS, notification.category)
        if (supportsLiveActivity(context)) {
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

    fun testLiveIconRendersLauncherByDefaultAndOnlyArrowAtCardLevel() {
        fun pixels(drawable: android.graphics.drawable.Drawable): android.graphics.Bitmap {
            val bitmap = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, 96, 96)
            drawable.draw(android.graphics.Canvas(bitmap))
            return bitmap
        }
        val launcher = pixels(checkNotNull(context.getDrawable(R.mipmap.ic_launcher)))
        val arrow = pixels(checkNotNull(context.getDrawable(R.drawable.ic_stat_app)))
        val resource = checkNotNull(context.getDrawable(R.drawable.ic_live_download)).mutate()
        assertEquals(0, resource.level)
        assertTrue(launcher.sameAs(pixels(resource)))
        resource.level = 1
        assertTrue(arrow.sameAs(pixels(resource)))
        // Tinting the card must retain the arrow's transparent silhouette, rather than a solid tile.
        resource.setColorFilter(android.graphics.Color.BLACK, android.graphics.PorterDuff.Mode.SRC_ATOP)
        val tinted = pixels(resource)
        assertEquals(0, android.graphics.Color.alpha(tinted.getPixel(0, 0)))
        assertEquals(android.graphics.Color.BLACK, tinted.getPixel(48, 48))
        for (bytes in listOf(0L, 25L, 75L, 100L)) {
            val notification = build(transfer().copy(downloadedBytes = bytes))
            assertDownloadIcon(notification)
            if (supportsLiveActivity(context)) {
                assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
                assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
            }
            val loaded = checkNotNull(notification.smallIcon.loadDrawable(context)).mutate()
            if (notification.smallIcon.resId == R.drawable.ic_live_download) {
                assertEquals(0, loaded.level)
                assertTrue(launcher.sameAs(pixels(loaded)))
                loaded.level = notification.iconLevel
                assertTrue(arrow.sameAs(pixels(loaded)))
            }
        }
    }

    fun testUnknownSizeDoesNotInventPercentageOrEta() {
        val notification = build(transfer().copy(totalBytes = 0))
        assertNull(NotificationCompat.getShortCriticalText(notification))
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(2, NotificationCompat.getContentText(notification).toString().split(" · ").size)
        if (supportsLiveActivity(context)) {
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
        if (supportsLiveActivity(context)) {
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

    fun testSuperIslandOpenActionUsesBrandBlueButtonWithoutColoringCard() {
        val key = "miui.focus.action_fluxdown_open"
        val title = context.str(R.string.mobileNotifActionOpen)
        val action = XiaomiDownloadNotification.actionReference(key, title, IslandActionStyle.Open)
        val blue = String.format(java.util.Locale.ROOT, "#%06X", NotificationTint and 0xFFFFFF)
        assertEquals(2, action.getInt("type"))
        assertEquals(key, action.getString("action"))
        assertTrue(action.getBoolean("clickWithCollapse"))
        assertEquals(title, action.getString("actionTitle"))
        assertEquals(blue, action.getString("actionBgColor"))
        assertEquals(blue, action.getString("actionBgColorDark"))
        assertEquals("#FFFFFF", action.getString("actionTitleColor"))
        assertEquals("#FFFFFF", action.getString("actionTitleColorDark"))
        assertFalse(action.has("bgInfo"))
        assertFalse(action.has("colorBg"))
    }

    fun testNonOpenActionsKeepExistingMIUIActionPayload() {
        val key = "miui.focus.action_fluxdown_pause"
        val plain = XiaomiDownloadNotification.actionReference(key, context.str(R.string.pause), IslandActionStyle.Default)
        assertEquals(0, plain.getInt("type"))
        assertEquals(key, plain.getString("action"))
        assertFalse(plain.has("actionBgColor"))
        assertFalse(plain.has("actionBgColorDark"))
        assertFalse(plain.has("actionTitleColor"))
        assertFalse(plain.has("actionIcon"))
        assertFalse(plain.has("actionIconDark"))

        val action = XiaomiDownloadNotification.actionReference(
            key, context.str(R.string.pause), IslandActionStyle.Pause,
        )
        assertEquals(0, action.getInt("type"))
        assertEquals(key, action.getString("action"))
        assertFalse(action.getBoolean("clickWithCollapse"))
        assertEquals(context.str(R.string.pause), action.getString("actionTitle"))
        assertEquals(XiaomiDownloadNotification.PAUSE_ICON_KEY, action.getString("actionIcon"))
        assertEquals(XiaomiDownloadNotification.PAUSE_ICON_DARK_KEY, action.getString("actionIconDark"))
        assertFalse(action.has("actionBgColor"))
        assertFalse(action.has("actionTitleColor"))
    }

    fun testPausedIslandUsesCircularPlayIconAndKeepsResumeLabel() {
        val key = "miui.focus.action_fluxdown_0"
        val title = context.str(R.string.resume)
        val resume = XiaomiDownloadNotification.actionReference(
            key, title, islandActionStyle(0, completed = false, paused = true),
        )
        val card = XiaomiDownloadNotification.expandedFocusCardContent("funbox.zip", "9 MB / 186 MB", JSONArray().put(resume))
        assertFalse(card.has("textButton"))
        val button = card.getJSONArray("actions").getJSONObject(0)
        assertEquals(0, button.getInt("type"))
        assertEquals(key, button.getString("action"))
        assertEquals(title, button.getString("actionTitle"))
        assertFalse(button.getBoolean("clickWithCollapse"))
        assertFalse(button.has("actionBgColor"))
        val pictures = XiaomiDownloadNotification.islandPictures(context)
        for (field in listOf("actionIcon", "actionIconDark")) {
            val icon = checkNotNull(androidx.core.os.BundleCompat.getParcelable(
                pictures, button.getString(field), android.graphics.drawable.Icon::class.java,
            ))
            assertEquals(R.drawable.ic_island_resume_circle, icon.resId)
        }
        val drawable = checkNotNull(context.getDrawable(R.drawable.ic_island_resume_circle))
        val bitmap = android.graphics.Bitmap.createBitmap(108, 108, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 108, 108)
        drawable.draw(android.graphics.Canvas(bitmap))
        assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(0, 0)))
        assertTrue(android.graphics.Color.alpha(bitmap.getPixel(20, 54)) in 1..254)
        assertEquals(android.graphics.Color.WHITE, bitmap.getPixel(65, 54))
        assertEquals(android.graphics.Color.WHITE, bitmap.getPixel(45, 42))
        assertEquals(bitmap.getPixel(20, 54), bitmap.getPixel(65, 42))
    }

    fun testExpandedSuperIslandUsesChatLayoutAndLauncherIconForBothIslandStates() {
        val detail = "1.01 MB / 3.20 MB | 298 KB/s | 31%"
        val payload = XiaomiDownloadNotification.expandedFocusCardContent(
            "DictsBox-2.2.4-327 (1).zip", detail, JSONArray(),
        )
        val chat = payload.getJSONObject("chatInfo")
        assertEquals(XiaomiDownloadNotification.PICTURE_KEY, chat.getString("picProfile"))
        assertEquals(XiaomiDownloadNotification.PICTURE_KEY, chat.getString("picProfileDark"))
        // 小徽标指向透明资源：只保留左侧大图标。
        assertEquals(XiaomiDownloadNotification.BADGE_KEY, chat.getString("appIconPkg"))
        assertEquals(XiaomiDownloadNotification.BADGE_KEY, chat.getString("appiconPkg"))
        assertEquals("DictsBox-2.2.4-327 (1).zip", chat.getString("title"))
        assertEquals(detail, chat.getString("content"))
        assertFalse(payload.has("baseInfo"))
        assertFalse(payload.has("progressInfo"))
        assertFalse(payload.has("multiProgressInfo"))

        val pictures = XiaomiDownloadNotification.islandPictures(context)
        val icon = androidx.core.os.BundleCompat.getParcelable(
            pictures, XiaomiDownloadNotification.PICTURE_KEY, android.graphics.drawable.Icon::class.java,
        )
        assertNotNull(icon)
        assertEquals(R.mipmap.ic_launcher, checkNotNull(icon).resId)

        val summaryIcon = androidx.core.os.BundleCompat.getParcelable(
            pictures, XiaomiDownloadNotification.SUMMARY_PICTURE_KEY, android.graphics.drawable.Icon::class.java,
        )
        assertNotNull(summaryIcon)
        assertEquals(R.mipmap.ic_launcher, checkNotNull(summaryIcon).resId)

        val badge = androidx.core.os.BundleCompat.getParcelable(
            pictures, XiaomiDownloadNotification.BADGE_KEY, android.graphics.drawable.Icon::class.java,
        )
        assertNotNull(badge)
        assertEquals(R.drawable.ic_island_badge_transparent, checkNotNull(badge).resId)

        val pause = androidx.core.os.BundleCompat.getParcelable(
            pictures, XiaomiDownloadNotification.PAUSE_ICON_KEY, android.graphics.drawable.Icon::class.java,
        )
        val pauseDark = androidx.core.os.BundleCompat.getParcelable(
            pictures, XiaomiDownloadNotification.PAUSE_ICON_DARK_KEY, android.graphics.drawable.Icon::class.java,
        )
        assertNotNull(pause)
        assertNotNull(pauseDark)
        assertEquals(R.drawable.ic_island_pause_circle, checkNotNull(pause).resId)
        assertEquals(R.drawable.ic_island_pause_circle_dark, checkNotNull(pauseDark).resId)
    }

    fun testFocusDetailLineShowsSizeSpeedAndPercentageInScreenshotOrder() {
        val item = transfer().copy(downloadedBytes = 25, totalBytes = 100, speedBps = 2048)
        val expected = listOf(
            Format.bytes(25).toString() + " / " + Format.bytes(100),
            Format.speedOrZero(2048).toString(),
            "25%",
        ).joinToString(" | ")
        assertEquals(expected, focusDownloadDetails(context, item))

        val unknown = transfer().copy(downloadedBytes = 0, totalBytes = 0, speedBps = 0)
        assertTrue(focusDownloadDetails(context, unknown).contains(context.str(R.string.unknownSize)))
    }
    fun testCompletedExpandedCardReusesDownloadLayoutAndKeepsOpenButton() {
        val fileName = "archive.zip"
        val completedDetail = "3.21 MB | 100%"
        val (cardTitle, cardDetails) = XiaomiDownloadNotification.expandedFocusCardText(
            completed = true, title = context.str(R.string.downloadCompleted), body = fileName,
            detailText = null, completedDetailText = completedDetail, percent = "100%",
        )
        assertEquals(fileName, cardTitle)
        assertEquals(completedDetail, cardDetails)

        val (downloadingTitle, downloadingDetails) = XiaomiDownloadNotification.expandedFocusCardText(
            completed = false, title = fileName, body = "1.01 MB / 3.21 MB",
            detailText = "1.01 MB / 3.21 MB | 298 KB/s | 31%", completedDetailText = null, percent = "31%",
        )
        assertEquals(fileName, downloadingTitle)
        assertEquals("1.01 MB / 3.21 MB | 298 KB/s | 31%", downloadingDetails)

        val open = XiaomiDownloadNotification.actionReference(
            "miui.focus.action_fluxdown_open", context.str(R.string.mobileNotifActionOpen), IslandActionStyle.Open,
        )
        assertEquals(2, open.getInt("type"))
        assertFalse(open.has("actionIcon"))
        assertFalse(open.has("actionIconDark"))
    }

    fun testCompletedDetailLineShowsTotalSizeAndFullPercentage() {
        val expected = listOf(
            Format.bytes(100).toString() + " / " + Format.bytes(100),
            "100%",
        ).joinToString(" | ")
        assertEquals(expected, focusCompletedDetails(context, downloaded = 100, total = 100))
        assertTrue(focusCompletedDetails(context, downloaded = 0, total = 0).contains(context.str(R.string.unknownSize)))
    }

    fun testCollapsedSpeedUsesNormalFontAndStatusesKeepTheirTypeface() {
        for (label in listOf("0 B/s", "298 KB/s", "1.57 MB/s", "20.0 MB/s", "1.57 MiB/s")) {
            val downloading = XiaomiDownloadNotification.collapsedIslandLeftText(false, "archive.zip", label)
            assertEquals(label, downloading.getString("title"))
            assertEquals(false, downloading.get("narrowFont"))
            assertEquals(false, downloading.getBoolean("showHighlightColor"))
        }
        val title = "archive.v1.2.zip"
        val paused = context.str(R.string.statusPaused)
        val done = context.str(R.string.downloadCompleted)
        val statuses = listOf(
            XiaomiDownloadNotification.collapsedIslandLeftText(false, title, null) to title,
            XiaomiDownloadNotification.collapsedIslandLeftText(false, title, paused, paused = true) to paused,
            XiaomiDownloadNotification.collapsedIslandLeftText(true, done, null) to done,
            XiaomiDownloadNotification.collapsedIslandLeftText(true, done, "20.0 MB/s") to done,
        )
        for ((text, expected) in statuses) {
            assertEquals(expected, text.getString("title"))
            assertTrue(text.has("narrowFont") && text.isNull("narrowFont"))
            assertEquals(false, text.getBoolean("showHighlightColor"))
        }
    }

    fun testCollapsedIslandKeepsSpeedFontStableAcrossUpdatesAndResume() {
        val paused = context.str(R.string.statusPaused)
        val done = context.str(R.string.downloadCompleted)
        val frames = listOf(
            "307 KB/s" to 14, "307 KB/s" to 14, "428 KB/s" to 14, "1.57 MB/s" to 17,
            paused to 17, "20.0 MB/s" to 22, "1.57 MB/s" to 99, done to 100,
        )
        for ((index, frame) in frames.withIndex()) {
            val (label, progress) = frame
            val completed = index == frames.lastIndex
            val isPaused = index == 4
            val island = XiaomiDownloadNotification.collapsedIslandContent(
                completed, if (completed) done else "archive.zip", if (completed) null else label,
                if (completed) null else progress, paused = isPaused,
            )
            val big = JSONObject(island.toString()).getJSONObject("bigIslandArea")
            val left = big.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
            assertEquals(label, left.getString("title"))
            if (completed || isPaused) {
                assertTrue(left.has("narrowFont") && left.isNull("narrowFont"))
            } else {
                assertEquals(false, left.get("narrowFont"))
            }
            assertFalse(left.has("content"))
            val ring = big.getJSONObject("progressTextInfo")
            val right = ring.getJSONObject("textInfo")
            assertEquals("$progress%", right.getString("title"))
            assertEquals(progress, ring.getJSONObject("progressInfo").getInt("progress"))
            assertTrue(right.has("narrowFont") && right.isNull("narrowFont"))
            assertEquals(false, left.getBoolean("showHighlightColor"))
            assertEquals(false, right.getBoolean("showHighlightColor"))
        }
    }

    fun testCollapsedSpeedKeepsDecimalsAcrossProgressLayoutChanges() {
        val unit = Format.speedOrZero(1_646_264L).unit
        val speed = islandSpeedLabel(1_646_264L)
        assertEquals("1.57 $unit", speed)
        for (progress in listOf(null, 9, 10, null, 99, 100)) {
            val island = XiaomiDownloadNotification.collapsedIslandContent(false, "v1.2.zip", speed, progress)
            val big = JSONObject(island.toString()).getJSONObject("bigIslandArea")
            val left = big.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
            assertEquals("1.57 $unit", left.getString("title"))
            assertEquals(false, left.get("narrowFont"))
            assertFalse(left.has("content"))
            assertEquals(progress != null, big.has("progressTextInfo"))
            if (progress != null) {
                val right = big.getJSONObject("progressTextInfo").getJSONObject("textInfo")
                assertEquals("$progress%", right.getString("title"))
                assertTrue(right.has("narrowFont") && right.isNull("narrowFont"))
            }
        }
        assertEquals("1.57 $unit", focusDownloadSpeed(1_646_264L))
        val details = focusDownloadDetails(context, transfer().copy(speedBps = 1_646_264L))
        assertTrue(details.contains(" | 1.57 $unit | "))
    }

    fun testCompletedBigIslandShowsFullRingAndFinishThenOpenButtons() {
        val title = context.str(R.string.downloadCompleted)
        for (progress in listOf(100, null, 31)) {
            val island = XiaomiDownloadNotification.collapsedIslandContent(true, title, null, progress)
            val big = island.getJSONObject("bigIslandArea")
            assertEquals(title, big.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo").getString("title"))
            val right = big.getJSONObject("progressTextInfo")
            assertEquals(100, right.getJSONObject("progressInfo").getInt("progress"))
            assertEquals("100%", right.getJSONObject("textInfo").getString("title"))
            assertEquals(false, right.getJSONObject("textInfo").getBoolean("showHighlightColor"))
            val small = island.getJSONObject("smallIslandArea")
            assertFalse(small.has("combinePicInfo"))
            assertEquals(XiaomiDownloadNotification.SUMMARY_PICTURE_KEY, small.getJSONObject("picInfo").getString("pic"))
        }
        val finishKey = "miui.focus.action_fluxdown_finish"
        val openKey = "miui.focus.action_fluxdown_open"
        val finish = XiaomiDownloadNotification.actionReference(
            finishKey, context.str(R.string.mobileViewDone),
            islandActionStyle(0, completed = true, paused = false),
        )
        val open = XiaomiDownloadNotification.actionReference(
            openKey, context.str(R.string.mobileNotifActionOpen),
            islandActionStyle(1, completed = true, paused = false),
        )
        val card = XiaomiDownloadNotification.expandedFocusCardContent(
            "archive.zip", "100%", JSONArray().put(finish).put(open), completed = true,
        )
        assertFalse(card.has("actions"))
        assertFalse(card.has("progressInfo"))
        val buttons = card.getJSONArray("textButton")
        assertEquals(2, buttons.length())
        val finishButton = buttons.getJSONObject(0)
        assertEquals(finishKey, finishButton.getString("action"))
        assertEquals(context.str(R.string.mobileViewDone), finishButton.getString("actionTitle"))
        assertEquals(2, finishButton.getInt("type"))
        assertTrue(finishButton.getBoolean("clickWithCollapse"))
        assertFalse(finishButton.has("actionIcon"))
        val openButton = buttons.getJSONObject(1)
        assertEquals(openKey, openButton.getString("action"))
        assertEquals(2, openButton.getInt("type"))
        assertTrue(openButton.getBoolean("clickWithCollapse"))
        assertFalse(openButton.has("progressInfo"))
    }

    fun testIslandBehaviorExpandsOnCompletionAndReopensAfterCancellation() {
        assertEquals(IslandBehaviorPolicy(false, false, "reopen"), islandBehaviorPolicy(completed = false))
        assertEquals(IslandBehaviorPolicy(true, true, "reopen"), islandBehaviorPolicy(completed = true))
    }

    fun testPauseAndResumeActionsCollapseExpandedIsland() {
        for (paused in listOf(false, true)) {
            val action = XiaomiDownloadNotification.actionReference(
                "pause-resume", "action", islandActionStyle(0, completed = false, paused = paused),
            )
            assertTrue(action.getBoolean("clickWithCollapse"))
        }
        val defaultAction = XiaomiDownloadNotification.actionReference("other", "action", IslandActionStyle.Default)
        assertFalse(defaultAction.getBoolean("clickWithCollapse"))
    }

    fun testDownloadingIslandUsesNeutralTextAndSpeedWithoutArrow() {
        val unit = Format.speedOrZero(2048).unit
        val speed = islandSpeedLabel(2048)
        assertEquals("2 $unit", speed)
        assertEquals(Format.speedOrZero(2048).toString(), focusDownloadSpeed(2048))
        for (name in listOf("archive.zip", "下载  文件.tar.gz", "مستند.zip")) {
            val island = XiaomiDownloadNotification.collapsedIslandContent(false, name, speed, 31)
            val big = island.getJSONObject("bigIslandArea")
            val left = big.getJSONObject("imageTextInfoLeft").getJSONObject("textInfo")
            assertEquals("2 $unit", left.getString("title"))
            assertEquals(false, left.get("narrowFont"))
            assertEquals(false, left.getBoolean("showHighlightColor"))
            val right = big.getJSONObject("progressTextInfo")
            val rightText = right.getJSONObject("textInfo")
            assertTrue(rightText.has("narrowFont") && rightText.isNull("narrowFont"))
            assertEquals(false, right.getJSONObject("textInfo").getBoolean("showHighlightColor"))
            assertEquals("31%", right.getJSONObject("textInfo").getString("title"))
            assertEquals(31, right.getJSONObject("progressInfo").getInt("progress"))
        }
        val unknown = XiaomiDownloadNotification.collapsedIslandContent(false, "archive.zip", speed, null)
        assertFalse(unknown.getJSONObject("bigIslandArea").has("progressTextInfo"))
        assertFalse(unknown.getJSONObject("smallIslandArea").has("combinePicInfo"))
    }

    fun testCompletedCardKeepsFullProgressAndRequestsLivePromotion() {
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

    fun testCompletedButtonsOpenFilesWithoutHomeActivity() {
        val file = File.createTempFile("completed-actions-", ".zip", context.filesDir)
        val task = Task(
            taskId = "任务 / one", url = "https://example.com/archive.zip", originUrl = "",
            fileName = file.name, saveDir = file.parent.orEmpty(), status = TaskStatus.Completed,
            downloadedBytes = 1, totalBytes = 1,
        )
        val tag = "done.local.任务 / one"
        val identity = Uri.Builder().scheme("fluxdown").authority("completed-notification").appendPath(tag).build()
        try {
            val card = DownloadNotifier.buildCompletedNotification(
                context, context.str(R.string.downloadCompleted), file.name, HostRef.Local.ID,
                task.taskId, task, 9045, withActions = true, notificationTag = tag,
            )
            val actual = listOf(card.contentIntent, card.actions[0].actionIntent, card.actions[1].actionIntent)
            for (index in actual.indices) {
                val action = listOf(NotificationIntents.ACTION_OPEN, NotificationIntents.ACTION_OPEN_FILE, NotificationIntents.ACTION_SHARE)[index]
                val expected = PendingIntent.getActivity(
                    context, 9045, Intent(context, if (index == 0) HomeActivity::class.java else CompletedNotificationActivity::class.java)
                        .setAction(action).setData(identity),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                assertNotNull(expected)
                assertEquals(expected, actual[index])
            }
            val batches = listOf("done.local.summary.1", "done.local.summary.2").map { batchTag ->
                DownloadNotifier.buildCompletedNotification(
                    context, "Completed", "one.zip, two.zip, three.zip", HostRef.Local.ID,
                    "", null, 9045, withActions = false, notificationTag = batchTag,
                )
            }
            assertFalse(batches[0].contentIntent == batches[1].contentIntent)
            batches.forEach { it.contentIntent.cancel() }
            actual.forEach { it.cancel() }
        } finally {
            assertTrue(file.delete())
        }
    }

    @SuppressLint("MissingPermission")
    fun testCompletionUpdatesTheSameCardAndSurvivesColdStartCleanup() {
        if (Build.VERSION.SDK_INT < 36) return
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        assertTrue("Grant POST_NOTIFICATIONS before running this test", manager.areNotificationsEnabled())
        manager.createNotificationChannel(NotificationChannel(TASK_PROGRESS_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val taskId = "live-handoff-test"
        try {
            manager.notify(taskId, TASK_PROGRESS_ID, build(transfer().copy(taskId = taskId)))
            SystemClock.sleep(500)
            val completed = DownloadNotifier.buildCompletedNotification(
                context, context.str(R.string.downloadCompleted), "archive.zip", HostRef.Local.ID,
                taskId, null, 9047, withActions = false,
            )
            assertEquals(TASK_PROGRESS_CHANNEL, completed.channelId)
            assertEquals(rankAtMs, completed.`when`)
            manager.notify(taskId, TASK_PROGRESS_ID, completed)
            SystemClock.sleep(500)
            DownloadServiceController.clearOrphanedTaskNotifications(context)
            val cards = manager.activeNotifications.filter { it.tag == taskId }
            assertEquals(1, cards.size)
            assertTrue(cards.single().notification.extras.getBoolean(EXTRA_COMPLETED_DOWNLOAD))
            DownloadNotifier.dismissCompletedNotification(context, Intent(NotificationIntents.ACTION_OPEN)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_TAG, taskId)
                .putExtra(NotificationIntents.EXTRA_COMPLETED_ID, TASK_PROGRESS_ID))
            SystemClock.sleep(500)
            assertFalse(manager.activeNotifications.any { it.tag == taskId })
        } finally {
            manager.cancel(taskId, TASK_PROGRESS_ID)
        }
    }

    /** Requires POST_NOTIFICATIONS to be granted to the target app before instrumentation runs. */
    @SuppressLint("MissingPermission")
    fun testCompletedTapsCancelOnlyTheirOwnNotificationIncludingBatches() {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        assertTrue("Grant POST_NOTIFICATIONS before running this test", manager.areNotificationsEnabled())
        manager.createNotificationChannel(NotificationChannel("fluxdown_completed", "Completed", NotificationManager.IMPORTANCE_DEFAULT))
        val selectedTag = "done.test.summary.${System.nanoTime()}"
        val otherTag = "done.test.other.${System.nanoTime()}"
        fun posted(tag: String) = manager.activeNotifications.any { it.tag == tag && it.id == 2001 }
        fun awaitPosted(tag: String, expected: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 2_000
            while (posted(tag) != expected && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
            assertEquals(expected, posted(tag))
        }
        fun card(tag: String) = DownloadNotifier.buildCompletedNotification(
            context, "Completed", "one.zip, two.zip, three.zip", HostRef.Local.ID,
            "", null, 9046, withActions = false, notificationTag = tag,
        )
        try {
            manager.notify(otherTag, 2001, card(otherTag))
            awaitPosted(otherTag, true)
            for (action in listOf(NotificationIntents.ACTION_OPEN, NotificationIntents.ACTION_OPEN_FILE, NotificationIntents.ACTION_SHARE)) {
                SystemClock.sleep(350)
                manager.notify(selectedTag, 2001, card(selectedTag))
                awaitPosted(selectedTag, true)
                DownloadNotifier.dismissCompletedNotification(context, Intent(action).putExtra(NotificationIntents.EXTRA_COMPLETED_TAG, selectedTag))
                awaitPosted(selectedTag, false)
                assertTrue(posted(otherTag))
            }
        } finally {
            manager.cancel(selectedTag, 2001)
            manager.cancel(otherTag, 2001)
        }
    }

    fun testExternalReaderKeepsUriGrantsAndRemainsInTheCallersTask() {
        val uri = Uri.parse("content://" + context.packageName + ".files/test/installer.apk")
        val original = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = android.content.ClipData.newRawUri("installer.apk", uri) }
        val direct = completedTargetForResult(original)
        assertEquals(0, direct.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertTrue(direct.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(uri, direct.data)
        assertEquals(uri, direct.clipData?.getItemAt(0)?.uri)
        assertTrue(original.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val chooser = Intent.createChooser(original, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val forwarded = completedTargetForResult(chooser)
        val nested = checkNotNull(androidx.core.content.IntentCompat.getParcelableExtra(forwarded, Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(0, forwarded.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertEquals(0, nested.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertTrue(nested.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(uri, nested.data)
    }

    private fun completed(task: Task? = null, withActions: Boolean = false): Notification =
        DownloadNotifier.buildCompletedNotification(
            context, context.str(R.string.downloadCompleted), "archive.zip", HostRef.Local.ID,
            taskId = task?.taskId ?: "completed-progress", task = task, code = 9045, withActions = withActions,
        )

    private fun assertDownloadIcon(notification: Notification) {
        val hyperOs = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
            listOf("xiaomi", "redmi", "poco").any { Build.BRAND.equals(it, ignoreCase = true) }
        val leveledIcon = hyperOs && Build.VERSION.SDK_INT >= 36
        val expectedSmallIcon = if (leveledIcon) R.drawable.ic_live_download
            else if (hyperOs) R.mipmap.ic_launcher else R.drawable.ic_stat_app
        assertEquals(if (leveledIcon) 1 else 0, notification.iconLevel)
        assertEquals(expectedSmallIcon, notification.smallIcon.resId)
        assertEquals(context.packageName, notification.smallIcon.resPackage)
        assertNull(notification.getLargeIcon())
        val appIcon = androidx.core.os.BundleCompat.getParcelable(
            notification.extras, "miui.appIcon", android.graphics.drawable.Icon::class.java,
        )
        assertNotNull(appIcon)
        assertEquals(R.mipmap.ic_launcher, checkNotNull(appIcon).resId)
        assertEquals(context.packageName, appIcon.resPackage)
        assertTrue(notification.extras.containsKey("miui.isGrayscaleIcon"))
        assertFalse(notification.extras.getBoolean("miui.isGrayscaleIcon"))
        assertFalse(notification.extras.containsKey("miui.focus.iconId"))
        assertNull(notification.contentView)
        assertNull(notification.bigContentView)
        assertNull(notification.headsUpContentView)
    }

    private fun assertCompleted(notification: Notification) {
        assertDownloadIcon(notification)
        assertNotNull(notification.contentIntent)
        assertEquals(supportsLiveActivity(context), NotificationCompat.getOngoing(notification))
        assertEquals(supportsLiveActivity(context), NotificationCompat.isRequestPromotedOngoing(notification))
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(0, notification.flags and Notification.FLAG_FOREGROUND_SERVICE)
        assertEquals(Notification.CATEGORY_STATUS, notification.category)
        if (supportsLiveActivity(context)) {
            assertEquals("100%", NotificationCompat.getShortCriticalText(notification))
            assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertEquals(PROGRESS_MAX, notification.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(PROGRESS_MAX, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
            assertEquals("100%", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
            assertTrue(NotificationCompat.hasPromotableCharacteristics(notification))
        } else {
            assertNull(NotificationCompat.getShortCriticalText(notification))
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
