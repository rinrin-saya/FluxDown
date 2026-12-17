package com.fluxdown.app.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import com.fluxdown.app.data.DeviceSettings

/** SystemUI reports an installed hook; a running framework alone is not proof of compatibility. */
internal object IslandHookStatus {
    @Volatile var token: IBinder? = null
    fun ready(): Boolean = token?.isBinderAlive == true
}

class IslandStatusProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val app = context ?: return null
        val packages = app.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if (IslandPreferences.SYSTEM_UI !in packages) return null
        if (method == "ready") {
            val token = extras?.getBinder("token") ?: return null
            IslandHookStatus.token = token
            token.linkToDeath({ if (IslandHookStatus.token === token) IslandHookStatus.token = null }, 0)
        }
        return Bundle().apply { putBoolean("enabled", DeviceSettings.of(app).notificationMethod == "lsposed") }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
