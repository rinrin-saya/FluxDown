package com.fluxdown.app.service

import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.annotation.Keep

/** Runs as shell under Shizuku; the recovery timer survives the FluxDown UI process. */
@Keep
class IslandNetworkService : IIslandNetwork.Stub() {
    private val thread = HandlerThread("FluxDownIslandRecovery").apply { start() }
    private val handler = Handler(thread.looper)
    private var backend: Any? = null
    private var blockedUid: Int? = null
    private var savedRule = 0
    private var savedChain = false
    private val recovery = Runnable { restore() }

    private fun connectivity(): Any = backend ?: run {
        val manager = Class.forName("android.os.ServiceManager")
        val binder = manager.getMethod("getService", String::class.java).invoke(null, "connectivity") as IBinder
        val stub = Class.forName("android.net.IConnectivityManager\$Stub")
        checkNotNull(stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder))
    }.also { backend = it }

    private fun invoke(name: String, vararg args: Any): Any? {
        val target = connectivity()
        val types = args.map { if (it is Boolean) Boolean::class.javaPrimitiveType else Int::class.javaPrimitiveType }.toTypedArray()
        return target.javaClass.getMethod(name, *types).invoke(target, *args)
    }

    @Synchronized
    override fun block(uid: Int): Boolean {
        if (blockedUid != null && !restore()) return false
        return try {
            savedRule = invoke("getUidFirewallRule", CHAIN, uid) as Int
            savedChain = invoke("getFirewallChainEnabled", CHAIN) as Boolean
            // An existing restriction belongs to the user or another app; leave it alone.
            if (savedRule == 2) return false
            blockedUid = uid
            handler.postDelayed(recovery, 2_000L)
            invoke("setUidFirewallRule", CHAIN, uid, 2)
            if (!savedChain) invoke("setFirewallChainEnabled", CHAIN, true)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not start island network window", e)
            restore()
            false
        }
    }

    @Synchronized
    override fun restore(): Boolean {
        val uid = blockedUid ?: return true
        return try {
            invoke("setUidFirewallRule", CHAIN, uid, savedRule)
            if (!savedChain) invoke("setFirewallChainEnabled", CHAIN, false)
            blockedUid = null
            handler.removeCallbacks(recovery)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Island network recovery failed; retrying", e)
            handler.removeCallbacks(recovery)
            handler.postDelayed(recovery, 1_000L)
            false
        }
    }

    override fun destroy() {
        if (restore()) {
            thread.quitSafely()
            kotlin.system.exitProcess(0)
        }
    }

    private companion object {
        const val CHAIN = 9
        const val TAG = "FluxDownIslandNetwork"
    }
}
