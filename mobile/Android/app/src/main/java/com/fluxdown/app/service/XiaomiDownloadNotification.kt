package com.fluxdown.app.service

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.fluxdown.app.R
import com.fluxdown.app.data.DeviceSettings
import com.fluxdown.app.data.NotificationStyleChoice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class IslandBehaviorPolicy(
    val islandFirstFloat: Boolean,
    val enableFloat: Boolean,
    val reopen: String,
)

internal fun islandBehaviorPolicy(completed: Boolean) = IslandBehaviorPolicy(
    islandFirstFloat = completed,
    enableFloat = completed,
    reopen = "reopen",
)

/** All capability reads used to build one notification are captured together. */
internal data class DownloadNotificationSnapshot(
    val preferred: NotificationStyleChoice?,
    val style: DownloadNotificationStyle,
    val islandAvailable: Boolean,
    val methodReady: Boolean,
    val liveActivityAvailable: Boolean,
) {
    val usesLiveActivity: Boolean
        get() = shouldUseLiveActivity(preferred, style, liveActivityAvailable)
}

internal object XiaomiDownloadNotification {
    private const val TAG = "FluxDownIsland"
    internal const val PICTURE_KEY = "miui.focus.pic_fluxdown"
    /** The compact and expanded island both use the manifest app icon; HyperOS receives its native rounded artwork unchanged. */
    internal const val SUMMARY_PICTURE_KEY = "miui.focus.pic_fluxdown_summary"
    /** 透明徽标：IM 图文组件会在左侧大图标右下角固定叠加一个小应用图标，用它把小的隐藏掉。 */
    internal const val BADGE_KEY = "miui.focus.pic_fluxdown_badge"
    internal const val PAUSE_ICON_KEY = "miui.focus.pic_fluxdown_pause"
    internal const val PAUSE_ICON_DARK_KEY = "miui.focus.pic_fluxdown_pause_dark"
    internal const val RESUME_ICON_KEY = "miui.focus.pic_fluxdown_resume"
    private val provider = Uri.parse("content://miui.statusbar.notification.public")
    private val capabilityLock = Any()
    @Volatile private var checkedAt = -30_000L
    @Volatile private var focusAllowed = false
    private val hardware by lazy {
        val xiaomi = Build.MANUFACTURER.equals("Xiaomi", true) ||
            listOf("xiaomi", "redmi", "poco").any { Build.BRAND.equals(it, true) }
        if (!xiaomi) false else try {
            val properties = Class.forName("android.os.SystemProperties")
            properties.getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(null, "persist.sys.feature.island", false) as Boolean
        } catch (e: Exception) { false }
    }

    fun invalidate() {
        synchronized(capabilityLock) { checkedAt = -30_000L }
    }

    fun supportsIsland(context: Context): Boolean {
        if (!hardware) return false
        val protocol = try { Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) }
        catch (e: Exception) { 0 }
        if (protocol < 3) return false
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt >= 30_000L) {
            synchronized(capabilityLock) {
                val checked = SystemClock.elapsedRealtime()
                if (checked - checkedAt >= 30_000L) {
                    focusAllowed = try {
                        val args = Bundle().apply { putString("package", context.packageName) }
                        context.contentResolver.call(provider, "canShowFocus", null, args)
                            ?.getBoolean("canShowFocus", false) == true
                    } catch (e: Exception) { false }
                    checkedAt = checked
                }
            }
        }
        return focusAllowed
    }

    fun methodReady(context: Context): Boolean = when (DeviceSettings.of(context).notificationMethod) {
        "shizuku" -> IslandAccess.shizukuReady()
        // Selecting this mode declares that a compatible external unlock module is configured.
        // Its activation cannot be verified through a common Android API.
        "lsposed" -> true
        else -> false
    }

    /** Resolve all notification capabilities once for one build/delivery path. */
    fun snapshot(context: Context): DownloadNotificationSnapshot {
        val preferred = DeviceSettings.of(context).notificationStyleChoice
        val islandAvailable = supportsIsland(context)
        val methodAvailable = methodReady(context)
        val liveActivityAvailable = supportsLiveActivity(context)
        val style = downloadNotificationStyle(
            preferred, islandAvailable, methodAvailable, liveActivityAvailable,
        )
        return DownloadNotificationSnapshot(
            preferred, style, islandAvailable, methodAvailable, liveActivityAvailable,
        )
    }

    fun style(context: Context): DownloadNotificationStyle = snapshot(context).style

    /** Use native promotion only when the resolved style is Live Activity. */
    fun usesLiveActivity(context: Context): Boolean = snapshot(context).usesLiveActivity

    /** Show the active automatic style as selected until an explicit preference is saved. */
    fun selectedStyleChoice(context: Context): NotificationStyleChoice {
        val snapshot = snapshot(context)
        return snapshot.preferred ?: when (snapshot.style) {
            DownloadNotificationStyle.SuperIsland -> NotificationStyleChoice.SuperIsland
            DownloadNotificationStyle.LiveActivity -> NotificationStyleChoice.LiveActivity
            DownloadNotificationStyle.Ordinary -> NotificationStyleChoice.Standard
        }
    }

    fun apply(
        builder: NotificationCompat.Builder,
        context: Context,
        fraction: Float?,
        identity: String,
        detailText: String? = null,
        speedText: String? = null,
        completedDetailText: String? = null,
        paused: Boolean = false,
        styleSnapshot: DownloadNotificationSnapshot? = null,
    ) {
        val resolvedStyle = styleSnapshot?.style ?: snapshot(context).style
        if (resolvedStyle != DownloadNotificationStyle.SuperIsland) return
        try {
            val notification = builder.build()
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val progress = fraction?.coerceIn(0f, 1f)?.times(100)?.toInt()
            val percent = progress?.let { "$it%" }
            val completed = notification.extras.getBoolean(EXTRA_COMPLETED_DOWNLOAD)
            val behavior = islandBehaviorPolicy(completed)
            val pictures = islandPictures(context)
            val actions = Bundle()
            val references = JSONArray()
            notification.actions.orEmpty().forEachIndexed { index, action ->
                val key = "miui.focus.action_fluxdown_$index"
                actions.putParcelable(key, action)
                references.put(actionReference(key, action.title, islandActionStyle(index, completed, paused)))
            }
            val island = collapsedIslandContent(completed, title, speedText, progress, paused)
            val params = JSONObject().put("protocol", 3).put("business", "download").put("updatable", true)
                .put("notifyId", identity).put("orderId", identity).put("ticker", percent ?: title)
                .put("tickerPic", SUMMARY_PICTURE_KEY).put("tickerPicDark", SUMMARY_PICTURE_KEY).put("aodTitle", percent ?: title).put("aodPic", SUMMARY_PICTURE_KEY)
                .put("showSmallIcon", false)
                .put("isShowNotification", true).put("enableFloat", behavior.enableFloat)
                .put("islandFirstFloat", behavior.islandFirstFloat).put("reopen", behavior.reopen)
                .put("param_island", island)
            val (cardTitle, cardDetails) = expandedFocusCardText(
                completed, title, body, detailText, completedDetailText, percent,
            )
            val expanded = expandedFocusCardContent(cardTitle, cardDetails, references, completed)
            params.put("chatInfo", expanded.getJSONObject("chatInfo"))
            expanded.optJSONArray("actions")?.let { params.put("actions", it) }
            expanded.optJSONArray("textButton")?.let { params.put("textButton", it) }
            builder.setOngoing(true).addExtras(Bundle().apply {
                putString("miui.focus.param", JSONObject().put("param_v2", params).toString())
                putBundle("miui.focus.pics", pictures)
                putBundle("miui.focus.actions", actions)
            })
        } catch (e: Exception) { Log.w(TAG, "Cannot build Xiaomi download template; keeping native notification", e) }
    }

    /** The big island keeps its right-side ring on completion; every island state uses the app artwork. */
    internal fun collapsedIslandContent(
        completed: Boolean, title: String, speedText: String?, progress: Int?, paused: Boolean = false,
    ): JSONObject {
        val rightProgress = islandRightProgress(completed, progress)
        fun picture() = JSONObject().put("type", 1).put("pic", SUMMARY_PICTURE_KEY).put("picDark", SUMMARY_PICTURE_KEY)
        val left = JSONObject()
            .put("type", 1)
            .put("picInfo", picture())
            .put("textInfo", collapsedIslandLeftText(completed, title, speedText, paused))
        val big = JSONObject().put("imageTextInfoLeft", left)
        if (rightProgress != null) {
            val ring = JSONObject()
                .put("progressInfo", JSONObject()
                    .put("progress", rightProgress)
                    .put("colorReach", "#3B82F6")
                    .put("colorUnReach", "#52617A")
                    .put("isCCW", false))
                .put("textInfo", collapsedIslandText("$rightProgress%"))
            big.put("progressTextInfo", ring)
        }
        return JSONObject().put("islandProperty", 1).put("islandPriority", 2)
            .put("bigIslandArea", big)
            .put("smallIslandArea", if (!completed && progress != null) {
                JSONObject().put("combinePicInfo", JSONObject()
                    .put("picInfo", picture())
                    .put("progressInfo", JSONObject()
                        .put("progress", progress)
                        .put("colorReach", "#3B82F6")
                        .put("colorUnReach", "#52617A")
                        .put("isCCW", false)))
            } else {
                JSONObject().put("picInfo", picture())
            })
    }

    internal fun islandPictures(context: Context): Bundle = Bundle().apply {
        putParcelable(PICTURE_KEY, Icon.createWithResource(context, R.mipmap.ic_launcher))
        putParcelable(SUMMARY_PICTURE_KEY, Icon.createWithResource(context, R.mipmap.ic_launcher))
        putParcelable(BADGE_KEY, Icon.createWithResource(context, R.drawable.ic_island_badge_transparent))
        putParcelable(PAUSE_ICON_KEY, Icon.createWithResource(context, R.drawable.ic_island_pause_circle))
        putParcelable(PAUSE_ICON_DARK_KEY, Icon.createWithResource(context, R.drawable.ic_island_pause_circle_dark))
        putParcelable(RESUME_ICON_KEY, Icon.createWithResource(context, R.drawable.ic_island_resume_circle))
    }

    /** OS3 expanded template: app icon, filename, one detail row and action button(s). */
    internal fun expandedFocusCardContent(
        title: String, details: String, actionReferences: JSONArray, completed: Boolean = false,
    ): JSONObject =
        JSONObject().put(
            "chatInfo",
            JSONObject()
                .put("picProfile", PICTURE_KEY)
                .put("picProfileDark", PICTURE_KEY)
                // 系统读取 appIconPkg（部分版本写作 appiconPkg）决定大图标右下角的小徽标；
                // 指向透明资源即可只保留左侧大图标。两种拼写都带上，避免版本差异。
                .put("appIconPkg", BADGE_KEY)
                .put("appiconPkg", BADGE_KEY)
                .put("title", title)
                .put("content", details),
        ).apply {
            if (actionReferences.length() > 0) put(if (completed) "textButton" else "actions", actionReferences)
        }

    /**
     * 展开卡片的标题与摘要行：完成态沿用下载中版式（文件名做标题、摘要行在下方），
     * 完成后只在底部显示「打开」。
     */
    internal fun expandedFocusCardText(
        completed: Boolean,
        title: String,
        body: String,
        detailText: String?,
        completedDetailText: String?,
        percent: String?,
    ): Pair<String, String> = if (completed) {
        body.ifEmpty { title } to (completedDetailText ?: percent ?: body)
    } else {
        title to (detailText ?: body)
    }

    internal fun collapsedIslandLeftText(
        completed: Boolean, title: String, speedText: String?, paused: Boolean = false,
    ): JSONObject = collapsedIslandText(if (completed) title else speedText ?: title).apply {
        // The documented narrow face supports digits and letters. Decimal speeds use the normal
        // face and ASCII punctuation; status labels and the right-hand percentage keep their face.
        if (!completed && !paused && speedText != null) put("narrowFont", false)
    }

    // Explicitly disable the highlight layer so the first compact frame uses the ordinary island
    // text color instead of HyperOS' black default.
    private fun collapsedIslandText(title: String): JSONObject = JSONObject()
        .put("title", title)
        .put("narrowFont", JSONObject.NULL)
        .put("showHighlightColor", false)

    /** Apply the accent fill only to the completed Super Island Open text button. */
    internal fun actionReference(
        key: String,
        title: CharSequence?,
        style: IslandActionStyle,
    ): JSONObject {
        val completedButton = style == IslandActionStyle.Complete || style == IslandActionStyle.Open
        val reference = JSONObject()
            .put("type", if (completedButton) 2 else 0)
            .put("action", key)
            .put("clickWithCollapse", style != IslandActionStyle.Default)
        // SystemUI also uses the title as the accessible label when rebuilding icon actions.
        if (style != IslandActionStyle.Default) reference.put("actionTitle", title?.toString().orEmpty())
        when (style) {
            IslandActionStyle.Open -> {
                val blue = colorHex(NotificationTint)
                reference.put("actionBgColor", blue)
                    .put("actionBgColorDark", blue)
                    .put("actionTitleColor", "#FFFFFF")
                    .put("actionTitleColorDark", "#FFFFFF")
            }
            IslandActionStyle.Complete -> Unit
            IslandActionStyle.Pause -> reference.put("actionIcon", PAUSE_ICON_KEY)
                .put("actionIconDark", PAUSE_ICON_DARK_KEY)
            IslandActionStyle.Resume -> reference.put("actionIcon", RESUME_ICON_KEY)
                .put("actionIconDark", RESUME_ICON_KEY)
            IslandActionStyle.Default -> Unit
        }
        return reference
    }

    private fun colorHex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

}

internal fun supportsLiveActivity(context: Context): Boolean = Build.VERSION.SDK_INT >= 36 &&
    context.getSystemService(NotificationManager::class.java)?.canPostPromotedNotifications() == true
