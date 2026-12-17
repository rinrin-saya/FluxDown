package com.fluxdown.app.service

import android.app.Notification
import android.content.Context
import android.util.Log
import com.fluxdown.app.data.DeviceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serialize the brief XMSF windows across progress and completion, without forwarding notifications. */
internal object DownloadNotificationDelivery {
    private val mutex = Mutex()
    private var networkFailed = false

    suspend fun post(context: Context, notification: Notification, stillCurrent: () -> Boolean = { true }, send: (Notification) -> Unit) {
        if (!notification.extras.containsKey("miui.focus.param")) {
            if (stillCurrent()) send(notification)
            return
        }
        mutex.withLock {
            if (!stillCurrent()) return@withLock
            val method = DeviceSettings.of(context).notificationMethod
            if (method == "lsposed" && IslandAccess.xposedReady()) {
                send(notification)
                return@withLock
            }
            if (method != "shizuku" || networkFailed) {
                send(nativeFallback(notification))
                return@withLock
            }
            val network = IslandAccess.networkService(context)
            val uid = try { context.packageManager.getPackageUid("com.xiaomi.xmsf", 0) }
            catch (e: Exception) { null }
            if (network == null || uid == null) {
                if (stillCurrent()) send(nativeFallback(notification))
                return@withLock
            }
            try {
                val blocked = withContext(Dispatchers.IO) { network.block(uid) }
                if (!stillCurrent()) return@withLock
                send(if (blocked) notification else nativeFallback(notification))
                if (blocked) delay(150L)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FluxDownIsland", "Island network window unavailable; using native notification", e)
                if (stillCurrent()) send(nativeFallback(notification))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        if (!network.restore()) {
                            networkFailed = true
                            Log.e("FluxDownIsland", "Network recovery pending; island network windows disabled")
                        }
                    } catch (e: Exception) {
                        networkFailed = true
                        Log.e("FluxDownIsland", "Network service unavailable; recovery watchdog remains responsible", e)
                    }
                }
            }
        }
    }

    private fun nativeFallback(notification: Notification): Notification = notification.clone().apply {
        extras.remove("miui.focus.param")
        extras.remove("miui.focus.pics")
        extras.remove("miui.focus.actions")
        if (!extras.containsKey("android.progressSegments")) flags = flags and Notification.FLAG_ONGOING_EVENT.inv()
    }
}
