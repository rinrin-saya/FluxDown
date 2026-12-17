package com.fluxdown.app.service

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** Privilege adapters for our own notifications; no notification-listener or forwarding service. */
internal object IslandAccess {
    private const val TAG = "FluxDownIslandAccess"
    private const val REQUEST = 8041
    @Volatile private var xposed: XposedService? = null
    @Volatile private var network: IIslandNetwork? = null
    private var connecting: CompletableDeferred<IIslandNetwork?>? = null
    private var initialized = false
    private var permissionListener: Shizuku.OnRequestPermissionResultListener? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            network = IIslandNetwork.Stub.asInterface(binder)
            connecting?.complete(network)
            connecting = null
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            network = null
            connecting?.complete(null)
            connecting = null
        }
    }

    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                xposed = service
                syncXposed(com.fluxdown.app.data.DeviceSettings.of(app).notificationMethod == "lsposed")
            }
            override fun onServiceDied(service: XposedService) {
                if (xposed === service) xposed = null
            }
        })
        Shizuku.addBinderDeadListener {
            network = null
            connecting?.complete(null)
            connecting = null
        }
    }

    fun shizukuReady(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    fun requestShizuku(onResult: (Boolean) -> Unit) {
        if (shizukuReady()) { onResult(true); return }
        if (!Shizuku.pingBinder()) { onResult(false); return }
        permissionListener?.let { Shizuku.removeRequestPermissionResultListener(it) }
        val listener = Shizuku.OnRequestPermissionResultListener { code, result ->
            if (code == REQUEST) {
                permissionListener?.let { Shizuku.removeRequestPermissionResultListener(it) }
                permissionListener = null
                onResult(result == PackageManager.PERMISSION_GRANTED)
            }
        }
        permissionListener = listener
        Shizuku.addRequestPermissionResultListener(listener)
        try { Shizuku.requestPermission(REQUEST) } catch (e: Exception) {
            Shizuku.removeRequestPermissionResultListener(listener)
            permissionListener = null
            Log.w(TAG, "Shizuku authorization unavailable", e)
            onResult(false)
        }
    }

    fun syncXposed(enabled: Boolean) {
        try {
            xposed?.getRemotePreferences(IslandPreferences.GROUP)?.edit()
                ?.putBoolean(IslandPreferences.ENABLED, enabled)?.apply()
        } catch (e: Exception) { Log.w(TAG, "Cannot sync island module setting", e) }
    }

    fun requestXposed() {
        val service = xposed ?: return
        try {
            service.requestScope(listOf(IslandPreferences.SYSTEM_UI), object : XposedService.OnScopeEventListener {})
        } catch (e: Exception) { Log.w(TAG, "Cannot request island module scope", e) }
    }

    fun xposedReady(): Boolean = try {
        val service = xposed
        IslandHookStatus.ready() && service != null && service.apiVersion >= 102 && IslandPreferences.SYSTEM_UI in service.scope &&
            service.runningTargets.any { it.processName == IslandPreferences.SYSTEM_UI }
    } catch (e: Exception) { false }

    suspend fun networkService(context: Context): IIslandNetwork? = withContext(Dispatchers.Main.immediate) {
        if (!shizukuReady()) return@withContext null
        network?.takeIf { it.asBinder().pingBinder() }?.let { return@withContext it }
        val pending = connecting ?: CompletableDeferred<IIslandNetwork?>().also {
            connecting = it
            try {
                Shizuku.bindUserService(
                    Shizuku.UserServiceArgs(ComponentName(context, IslandNetworkService::class.java))
                        .daemon(true).processNameSuffix("island_network").debuggable(false).version(1), connection,
                )
            } catch (e: Exception) {
                Log.w(TAG, "Cannot bind island network service", e)
                it.complete(null)
                connecting = null
            }
        }
        withTimeoutOrNull(2_000L) { pending.await() }
    }
}
