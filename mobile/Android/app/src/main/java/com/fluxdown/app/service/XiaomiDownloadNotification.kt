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

internal object XiaomiDownloadNotification {
    private const val TAG = "FluxDownIsland"
    private const val EXTRA_TEXT_PHASE = "fluxdown.islandTextPhase"
    private const val EXTRA_TEXT_RING = "fluxdown.islandTextRing"
    internal const val PICTURE_KEY = "miui.focus.pic_fluxdown"
    /** 透明徽标：IM 图文组件会在左侧大图标右下角固定叠加一个小应用图标，用它把小的隐藏掉。 */
    internal const val BADGE_KEY = "miui.focus.pic_fluxdown_badge"
    internal const val PAUSE_ICON_KEY = "miui.focus.pic_fluxdown_pause"
    internal const val PAUSE_ICON_DARK_KEY = "miui.focus.pic_fluxdown_pause_dark"
    internal const val RESUME_ICON_KEY = "miui.focus.pic_fluxdown_resume"
    private val provider = Uri.parse("content://miui.statusbar.notification.public")
    private var checkedAt = -30_000L
    private var focusAllowed = false
    private val hardware by lazy {
        val xiaomi = Build.MANUFACTURER.equals("Xiaomi", true) ||
            listOf("xiaomi", "redmi", "poco").any { Build.BRAND.equals(it, true) }
        if (!xiaomi) false else try {
            val properties = Class.forName("android.os.SystemProperties")
            properties.getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(null, "persist.sys.feature.island", false) as Boolean
        } catch (e: Exception) { false }
    }

    fun invalidate() { checkedAt = -30_000L }

    fun supportsIsland(context: Context): Boolean {
        if (!hardware) return false
        val protocol = try { Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) }
        catch (e: Exception) { 0 }
        if (protocol < 3) return false
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt >= 30_000L) {
            checkedAt = now
            focusAllowed = try {
                val args = Bundle().apply { putString("package", context.packageName) }
                context.contentResolver.call(provider, "canShowFocus", null, args)?.getBoolean("canShowFocus", false) == true
            } catch (e: Exception) { false }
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

    fun style(context: Context): DownloadNotificationStyle {
        val settings = DeviceSettings.of(context)
        return downloadNotificationStyle(
            settings.notificationStyleChoice,
            supportsIsland(context),
            methodReady(context),
            supportsLiveActivity(context),
        )
    }

    /** Use native promotion only when the resolved style is Live Activity. */
    fun usesLiveActivity(context: Context): Boolean {
        val preferred = DeviceSettings.of(context).notificationStyleChoice
        val resolved = style(context)
        val available = supportsLiveActivity(context)
        return shouldUseLiveActivity(preferred, resolved, available)
    }

    /** Show the active automatic style as selected until an explicit preference is saved. */
    fun selectedStyleChoice(context: Context): NotificationStyleChoice =
        DeviceSettings.of(context).notificationStyleChoice ?: when (style(context)) {
            DownloadNotificationStyle.SuperIsland -> NotificationStyleChoice.SuperIsland
            DownloadNotificationStyle.LiveActivity -> NotificationStyleChoice.LiveActivity
            DownloadNotificationStyle.Ordinary -> NotificationStyleChoice.Standard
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
        previousIslandText: IslandTextState? = null,
    ) {
        if (style(context) != DownloadNotificationStyle.SuperIsland) return
        try {
            val notification = builder.build()
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val body = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            val progress = fraction?.coerceIn(0f, 1f)?.times(100)?.toInt()
            val percent = progress?.let { "$it%" }
            val completed = notification.extras.getBoolean(EXTRA_COMPLETED_DOWNLOAD)
            val pictures = islandPictures(context)
            val actions = Bundle()
            val references = JSONArray()
            notification.actions.orEmpty().forEachIndexed { index, action ->
                val key = "miui.focus.action_fluxdown_$index"
                actions.putParcelable(key, action)
                references.put(actionReference(key, action.title, islandActionStyle(index, completed, paused)))
            }
            val textState = nextIslandTextState(previousIslandText, islandRightProgress(completed, progress) != null)
            val island = collapsedIslandContent(completed, title, speedText, progress, textState.phase)
            val params = JSONObject().put("protocol", 3).put("business", "download").put("updatable", true)
                .put("notifyId", identity).put("orderId", identity).put("ticker", percent ?: title)
                .put("tickerPic", PICTURE_KEY).put("tickerPicDark", PICTURE_KEY).put("aodTitle", percent ?: title).put("aodPic", PICTURE_KEY)
                .put("showSmallIcon", false)
                .put("isShowNotification", true).put("enableFloat", false).put("islandFirstFloat", false)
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
                putString(EXTRA_TEXT_PHASE, textState.phase.name)
                putBoolean(EXTRA_TEXT_RING, textState.hasRing)
                putBundle("miui.focus.pics", pictures)
                putBundle("miui.focus.actions", actions)
            })
        } catch (e: Exception) { Log.w(TAG, "Cannot build Xiaomi download template; keeping native notification", e) }
    }

    /** Keep the phase on the posted card so pause/resume can survive service recreation. */
    internal fun textState(notification: Notification?): IslandTextState? {
        val extras = notification?.extras ?: return null
        if (!extras.containsKey("miui.focus.param") || !extras.containsKey(EXTRA_TEXT_RING)) return null
        val name = extras.getString(EXTRA_TEXT_PHASE) ?: return null
        val phase = IslandTextPhase.entries.firstOrNull { it.name == name } ?: return null
        return IslandTextState(extras.getBoolean(EXTRA_TEXT_RING), phase)
    }

    /** The big island keeps its right-side ring on completion. The small island returns to the app icon. */
    internal fun collapsedIslandContent(
        completed: Boolean, title: String, speedText: String?, progress: Int?,
        phase: IslandTextPhase = IslandTextPhase.Initial,
    ): JSONObject {
        val rightProgress = islandRightProgress(completed, progress)
        fun picture() = JSONObject().put("type", 1).put("pic", PICTURE_KEY).put("picDark", PICTURE_KEY)
        val left = JSONObject()
            .put("type", 1)
            .put("picInfo", picture())
            .put("textInfo", collapsedIslandLeftText(completed, title, speedText, phase))
        val big = JSONObject().put("imageTextInfoLeft", left)
        if (rightProgress != null) {
            val ring = JSONObject()
                .put("progressInfo", JSONObject()
                    .put("progress", rightProgress)
                    .put("colorReach", "#3B82F6")
                    .put("colorUnReach", "#52617A")
                    .put("isCCW", false))
                .put("textInfo", collapsedIslandText("$rightProgress%", requestNarrow = false))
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
        completed: Boolean, title: String, speedText: String?, phase: IslandTextPhase = IslandTextPhase.Initial,
    ): JSONObject {
        val label = if (completed) title else speedText ?: title
        return collapsedIslandText(label, requestNarrow = phase != IslandTextPhase.Preserve).apply {
            // An empty suffix can trigger the first rebind even if the formatted speed hasn't changed.
            // It has no visible text and doesn't require an extra notification.
            if (phase == IslandTextPhase.BindNarrow) put("content", "")
        }
    }

    // On compatible HyperOS builds explicit null skips setTypeface. Omitting the key defaults to
    // false, which selects a different font. Preserve the ring label's original face throughout.
    private fun collapsedIslandText(title: String, requestNarrow: Boolean): JSONObject = JSONObject()
        .put("title", title)
        .put("narrowFont", if (requestNarrow) true else JSONObject.NULL)
        .put("showHighlightColor", false)

    /** Apply the accent fill only to the completed Super Island Open text button. */
    internal fun actionReference(
        key: String,
        title: CharSequence?,
        style: IslandActionStyle,
    ): JSONObject {
        val completedOpen = style == IslandActionStyle.Open
        val reference = JSONObject()
            .put("type", if (completedOpen) 2 else 0)
            .put("action", key)
            .put("clickWithCollapse", completedOpen)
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
