package com.fluxdown.app.service

import android.service.notification.StatusBarNotification
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.util.Log
import androidx.annotation.Keep
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.Collections
import java.util.WeakHashMap

/** Only FluxDown's own focus notifications are authorized by this module. */
@Keep
class IslandModule : XposedModule() {
    private val token = Binder()
    private var reportedAt = -30_000L
    private val installed = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())

    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (android.os.Build.VERSION.SDK_INT < 35 || param.packageName != IslandPreferences.SYSTEM_UI) return
        val prefs = getRemotePreferences(IslandPreferences.GROUP)
        // Xiaomi loads its notification implementation through a separate plugin class loader.
        val load = ClassLoader::class.java.getDeclaredMethod("loadClass", String::class.java)
        hook(load).setExceptionMode(ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            if (chain.args.firstOrNull() == CONTROLLER && result is Class<*>) install(result, prefs)
            result
        }
        val appCreate = android.app.Application::class.java.getDeclaredMethod("onCreate")
        hook(appCreate).setExceptionMode(ExceptionMode.PROTECTIVE).intercept { chain ->
            val result = chain.proceed()
            if (installed.isNotEmpty()) reportReady()
            result
        }
        try { install(param.defaultClassLoader.loadClass(CONTROLLER), prefs) }
        catch (e: ClassNotFoundException) { log(Log.INFO, TAG, "Waiting for Xiaomi notification plugin") }
    }

    @Synchronized
    private fun install(type: Class<*>, prefs: android.content.SharedPreferences) {
        if (type in installed) return
        val method = type.declaredMethods.firstOrNull {
            it.name == "fetchAuthResult" && it.parameterTypes.size == 5 &&
                it.parameterTypes[1] == StatusBarNotification::class.java
        } ?: return
        val callbackType = method.parameterTypes.last()
        val success = callbackType.getMethod("onAuthSuccess", String::class.java, String::class.java)
        hook(method).setExceptionMode(ExceptionMode.PROTECTIVE).intercept { chain ->
            reportReady()
            val sbn = chain.args[1] as? StatusBarNotification
            if (sbn?.packageName != IslandPreferences.PACKAGE ||
                !sbn.notification.extras.containsKey("miui.focus.param") ||
                !prefs.getBoolean(IslandPreferences.ENABLED, false)
            ) return@intercept chain.proceed()
            try {
                success.invoke(chain.args.last(), sbn.key, sbn.packageName)
                null
            } catch (e: Exception) {
                log(Log.WARN, TAG, "Focus authorization unavailable; using system behavior", e)
                chain.proceed()
            }
        }
        installed.add(type)
        reportReady()
        log(Log.INFO, TAG, "Installed FluxDown focus authorization")
    }

    private fun reportReady() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - reportedAt < 30_000L) return
        try {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null) as? Context ?: return
            app.contentResolver.call(Uri.parse("content://com.fluxdown.app.island-status"), "ready", null,
                Bundle().apply { putBinder("token", token) })
            reportedAt = now
        } catch (e: Exception) { log(Log.WARN, TAG, "Cannot report island hook readiness", e) }
    }

    private companion object {
        const val CONTROLLER = "miui.systemui.notification.focus.FocusNotificationController"
        const val TAG = "FluxDownIsland"
    }
}
