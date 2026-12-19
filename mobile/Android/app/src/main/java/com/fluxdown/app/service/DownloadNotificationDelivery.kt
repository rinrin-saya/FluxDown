package com.fluxdown.app.service

import android.app.Notification
import android.content.Context
import android.os.SystemClock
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
    private const val NETWORK_RETRY_DELAY_MS = 5_000L
    private var networkRetryAtMs = 0L

    suspend fun post(
        context: Context,
        notification: Notification,
        stillCurrent: () -> Boolean = { true },
        send: (Notification) -> Unit,
    ): Notification? {
        if (!notification.extras.containsKey("miui.focus.param")) {
            if (!stillCurrent()) return null
            send(notification)
            return notification
        }
        var delivered: Notification? = null
        mutex.withLock {
            if (!stillCurrent()) return@withLock
            val method = DeviceSettings.of(context).notificationMethod
            if (method == "lsposed") {
                send(notification)
                delivered = notification
                return@withLock
            }
            if (method != "shizuku") {
                networkRetryAtMs = 0L
                val fallback = nativeFallback(notification)
                send(fallback)
                delivered = fallback
                return@withLock
            }
            if (SystemClock.elapsedRealtime() < networkRetryAtMs) {
                val fallback = nativeFallback(notification)
                send(fallback)
                delivered = fallback
                return@withLock
            }
            val network = IslandAccess.networkService(context)
            val uid = try { context.packageManager.getPackageUid("com.xiaomi.xmsf", 0) }
            catch (e: Exception) { null }
            if (network == null || uid == null) {
                if (stillCurrent()) {
                    val fallback = nativeFallback(notification)
                    send(fallback)
                    delivered = fallback
                }
                return@withLock
            }
            try {
                val blocked = withContext(Dispatchers.IO) { network.block(uid) }
                if (!stillCurrent()) return@withLock
                val current = if (blocked) notification else nativeFallback(notification)
                send(current)
                delivered = current
                if (blocked) delay(150L)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("FluxDownIsland", "Island network window unavailable; using native notification", e)
                if (stillCurrent()) {
                    val fallback = nativeFallback(notification)
                    send(fallback)
                    delivered = fallback
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        if (network.restore()) {
                            networkRetryAtMs = 0L
                        } else {
                            networkRetryAtMs = SystemClock.elapsedRealtime() + NETWORK_RETRY_DELAY_MS
                            Log.e("FluxDownIsland", "Network recovery pending; retrying island windows later")
                        }
                    } catch (e: Exception) {
                        networkRetryAtMs = SystemClock.elapsedRealtime() + NETWORK_RETRY_DELAY_MS
                        Log.e("FluxDownIsland", "Network service unavailable; retrying island windows later", e)
                    }
                }
            }
        }
        return delivered
    }

    private fun nativeFallback(notification: Notification): Notification = notification.clone().apply {
        extras.remove("miui.focus.param")
        extras.remove("miui.focus.pics")
        extras.remove("miui.focus.actions")
        if (!extras.containsKey("android.progressSegments")) flags = flags and Notification.FLAG_ONGOING_EVENT.inv()
    }
}
