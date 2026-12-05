package com.kamispeed.container

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.WeakHashMap

object FakeReceiver {

    private const val TAG = "Kami-FakeReceiver"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val filterRegistry = WeakHashMap<BroadcastReceiver, Reg>()

    private data class Reg(val filter: IntentFilter, val context: Context)

    fun recordReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, context: Context?) {
        if (receiver == null || filter == null || context == null) return
        synchronized(filterRegistry) {
            filterRegistry[receiver] = Reg(filter, context)
        }
    }

    fun shouldHandle(intent: Intent?): Boolean {
        if (intent == null) return false
        intent.component?.let { comp ->
            return GuestAppManager.peek(comp.packageName) != null
        }
        val pkg = intent.`package`
        if (pkg == null) {
            val action = intent.action ?: return false
            return hasLocalListener(action)
        }
        if (GuestAppManager.peek(pkg) != null) return true
        if (pkg == StubRegistry.hostPackageName() && intent.action != null) {
            return hasLocalListener(intent.action!!)
        }
        return false
    }

    fun deliverAsync(intent: Intent) {
        val copy = Intent(intent)
        mainHandler.post { dispatch(copy) }
    }

    private fun dispatch(intent: Intent): Boolean {
        return try {
            var delivered = deliverToLocalReceivers(intent)
            val guestPkg = intent.component?.packageName ?: intent.`package`
            if (guestPkg != null && GuestAppManager.peek(guestPkg) != null) {
                val env = FakeService.envFor(guestPkg)
                if (env != null) {
                    val explicit = intent.component?.className
                    val receivers = if (explicit != null) listOf(explicit) else manifestReceiverNames(guestPkg, env)
                    for (name in receivers) {
                        try {
                            val cls = Class.forName(name, true, env.classLoader)
                            val receiver = cls.getDeclaredConstructor().newInstance() as BroadcastReceiver
                            receiver.onReceive(env.application.baseContext, intent)
                            delivered = true
                        } catch (t: Throwable) {
                            Log.w(TAG, "receiver $name dispatch failed: ${t.message}")
                        }
                    }
                }
            }
            delivered
        } catch (t: Throwable) {
            Log.w(TAG, "broadcast dispatch failed: ${intent.action}", t)
            false
        }
    }

    private fun hasLocalListener(action: String): Boolean =
        allDispatchers().any { dispatcherMatches(it, action) }

    private fun deliverToLocalReceivers(intent: Intent): Boolean {
        var delivered = false
        val action = intent.action
        for (dispatcher in allDispatchers()) {
            try {
                val receiver = Reflect.get(dispatcher, "mReceiver") as? BroadcastReceiver ?: continue
                val forgotten = (Reflect.get(dispatcher, "mForgotten") as? Boolean) ?: false
                if (forgotten) continue
                val reg = synchronized(filterRegistry) { filterRegistry[receiver] } ?: continue
                if (action != null && reg.filter.matchAction(action)) {
                    receiver.onReceive(reg.context, intent)
                    delivered = true
                }
            } catch (t: Throwable) {
                Log.w(TAG, "deliver(${intent.action}) failed: ${t.message}")
            }
        }
        return delivered
    }

    private fun dispatcherMatches(dispatcher: Any, action: String): Boolean {
        val receiver = Reflect.get(dispatcher, "mReceiver") as? BroadcastReceiver ?: return false
        val forgotten = (Reflect.get(dispatcher, "mForgotten") as? Boolean) ?: false
        if (forgotten) return false
        val reg = synchronized(filterRegistry) { filterRegistry[receiver] } ?: return false
        return reg.filter.matchAction(action)
    }

    private fun allDispatchers(): List<Any> {
        val result = ArrayList<Any>()
        try {
            val atClass = Class.forName("android.app.ActivityThread")
            val mainThread = Reflect.callStatic(atClass, "currentActivityThread") ?: return result
            val compatClass = Class.forName("android.content.res.CompatibilityInfo")
            val compat = Reflect.callStatic(compatClass, "getDefaultCompatibilityInfo")
                ?: Reflect.getStatic(compatClass, "DEFAULT_COMPATIBILITY_INFO")
            for (guest in GuestAppManager.running()) {
                val loadedApk = Reflect.call(mainThread, "getPackageInfoNoCheck", guest.appInfo, compat)
                    ?: continue
                val map = Reflect.get(loadedApk, "mReceivers") as? Map<*, *> ?: continue
                for (inner in map.values) {
                    val m = inner as? Map<*, *> ?: continue
                    m.values.filterNotNullTo(result)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "dispatcher scan failed: ${t.message}")
        }
        return result
    }

    private fun manifestReceiverNames(packageName: String, env: FakeService.GuestEnv): List<String> {
        return try {
            val pm = env.application.baseContext.packageManager
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_RECEIVERS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_RECEIVERS)
            }
            pi.receivers?.mapNotNull { it.name } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
