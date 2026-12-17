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
    internal const val PICTURE_KEY = "miui.focus.pic_fluxdown"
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

    /** In automatic mode the old combined native Live Updates + Xiaomi enhancement remains unchanged. */
    fun usesLiveActivity(context: Context, completed: Boolean = false): Boolean {
        val preferred = DeviceSettings.of(context).notificationStyleChoice
        val resolved = style(context)
        val available = supportsLiveActivity(context)
        return shouldUseLiveActivity(preferred, resolved, available, completed)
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
                references.put(actionReference(key, action.title, completedOpen = completed && index == 0))
            }
            fun picture() = JSONObject().put("type", 1).put("pic", PICTURE_KEY)
            val left = JSONObject()
                .put("type", 1)
                .put("picInfo", picture())
                .put("textInfo", JSONObject().put("title", if (completed) title else speedText ?: title))
            val big = JSONObject().put("imageTextInfoLeft", left)
            if (progress != null && percent != null) {
                val ring = JSONObject()
                    .put("progressInfo", JSONObject()
                        .put("progress", progress)
                        .put("colorReach", "#3B82F6")
                        .put("colorUnReach", "#52617A")
                        .put("isCCW", false))
                    .put("textInfo", JSONObject().put("title", percent).put("showHighlightColor", true))
                big.put("progressTextInfo", ring)
            }
            val island = JSONObject().put("islandProperty", 1).put("islandPriority", 2)
                .put("bigIslandArea", big)
                .put("smallIslandArea", if (progress != null) {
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
            val params = JSONObject().put("protocol", 3).put("business", "download").put("updatable", true)
                .put("notifyId", identity).put("orderId", identity).put("ticker", percent ?: title)
                .put("tickerPic", PICTURE_KEY).put("tickerPicDark", PICTURE_KEY).put("aodTitle", percent ?: title).put("aodPic", PICTURE_KEY)
                .put("isShowNotification", true).put("enableFloat", false).put("islandFirstFloat", false)
                .put("param_island", island)
            val expanded = expandedFocusCardContent(title, if (completed) body else detailText ?: body, references)
            params.put("chatInfo", expanded.getJSONObject("chatInfo"))
            expanded.optJSONArray("actions")?.let { params.put("actions", it) }
            builder.setOngoing(true).addExtras(Bundle().apply {
                putString("miui.focus.param", JSONObject().put("param_v2", params).toString())
                putBundle("miui.focus.pics", pictures)
                putBundle("miui.focus.actions", actions)
            })
        } catch (e: Exception) { Log.w(TAG, "Cannot build Xiaomi download template; keeping native notification", e) }
    }

    internal fun islandPictures(context: Context): Bundle = Bundle().apply {
        putParcelable(PICTURE_KEY, Icon.createWithResource(context, R.mipmap.ic_launcher))
    }

    /** OS3 expanded template: app icon, filename, one detail row and action button(s). */
    internal fun expandedFocusCardContent(title: String, details: String, actionReferences: JSONArray): JSONObject =
        JSONObject().put(
            "chatInfo",
            JSONObject()
                .put("picProfile", PICTURE_KEY)
                .put("picProfileDark", PICTURE_KEY)
                .put("title", title)
                .put("content", details),
        ).apply {
            if (actionReferences.length() > 0) put("actions", actionReferences)
        }

    /** Apply the accent fill only to the completed Super Island Open text button. */
    internal fun actionReference(key: String, title: CharSequence?, completedOpen: Boolean): JSONObject {
        val reference = JSONObject()
            .put("type", if (completedOpen) 2 else 0)
            .put("action", key)
        if (completedOpen) {
            val blue = colorHex(NotificationTint)
            reference.put("actionTitle", title?.toString().orEmpty())
                .put("actionBgColor", blue)
                .put("actionBgColorDark", blue)
                .put("actionTitleColor", "#FFFFFF")
                .put("actionTitleColorDark", "#FFFFFF")
        }
        return reference
    }

    private fun colorHex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

}

internal fun supportsLiveActivity(context: Context): Boolean = Build.VERSION.SDK_INT >= 36 &&
    context.getSystemService(NotificationManager::class.java)?.canPostPromotedNotifications() == true
