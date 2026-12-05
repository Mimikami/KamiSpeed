package com.kamispeed.container

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Proxies ActivityThread.sPackageManager in the :guest process for basic environment spoofing:
 * - Filters out host package from installed app/package queries
 * - Masks FLAG_DEBUGGABLE on guest ApplicationInfo
 * - Normalizes installer package name to Play Store ("com.android.vending") when requested
 */
object PackageManagerProxy {

    private const val TAG = "Kami-PMProxy"

    @Volatile
    var installed: Boolean = false
        private set

    @Volatile
    var spoofEnabled: Boolean = true

    @Volatile
    private var hostPkg: String = "com.kamispeed.app"

    fun install(hostPackage: String): Boolean {
        hostPkg = hostPackage
        if (installed) return true
        return try {
            val atClass = Class.forName("android.app.ActivityThread")
            val sPmField = Reflect.findField(atClass, "sPackageManager") ?: return false
            val real = Reflect.callStatic(atClass, "getPackageManager") ?: sPmField.get(null) ?: return false
            if (Proxy.isProxyClass(real.javaClass)) {
                installed = true
                return true
            }
            val iface = Class.forName("android.content.pm.IPackageManager")
            val proxy = Proxy.newProxyInstance(
                iface.classLoader,
                arrayOf(iface)
            ) { _, method, args -> dispatch(real, method, args) }
            sPmField.set(null, proxy)
            installed = true
            Log.i(TAG, "IPackageManager proxy installed")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "install failed: ${t.message}")
            Diag.noteReflect("PackageManagerProxy.install", t)
            false
        }
    }

    private fun dispatch(real: Any, method: Method, args: Array<Any?>?): Any? {
        val safeArgs = args ?: emptyArray()
        val result = try {
            method.invoke(real, *safeArgs)
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        }
        if (result == null) return null

        val name = method.name
        try {
            when {
                name == "getApplicationInfo" && result is ApplicationInfo -> {
                    syncAlignedAbi(result)
                }
                name == "getPackageInfo" && result is PackageInfo -> {
                    result.applicationInfo?.let { syncAlignedAbi(it) }
                }
            }
        } catch (_: Throwable) {
        }

        if (!spoofEnabled) return result

        try {
            when {
                name == "getInstallerPackageName" -> {
                    val pkg = safeArgs.firstOrNull() as? String
                    if (pkg != null && GuestAppManager.isGuestPackage(pkg)) {
                        return (result as? String) ?: "com.android.vending"
                    }
                }
                name == "getApplicationInfo" && result is ApplicationInfo -> {
                    if (GuestAppManager.isGuestPackage(result.packageName)) {
                        result.flags = result.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
                    }
                }
                name == "getPackageInfo" && result is PackageInfo -> {
                    result.applicationInfo?.let { ai ->
                        if (GuestAppManager.isGuestPackage(ai.packageName)) {
                            ai.flags = ai.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
                        }
                    }
                }
                name == "getInstalledPackages" || name == "getInstalledApplications" -> {
                    filterParceledList(result)
                }
            }
        } catch (_: Throwable) {
        }
        return result
    }

    private fun syncAlignedAbi(ai: ApplicationInfo) {
        val guest = GuestAppManager.peek(ai.packageName) ?: return
        ai.nativeLibraryDir = guest.appInfo.nativeLibraryDir
        val guestAbi = Reflect.get(guest.appInfo, "primaryCpuAbi")
        if (guestAbi != null) {
            Reflect.set(ai, "primaryCpuAbi", guestAbi)
        }
    }

    private fun filterParceledList(parceledListSlice: Any) {
        val list = Reflect.call(parceledListSlice, "getList") as? MutableList<*> ?: return
        val iter = list.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            val pkg = when (item) {
                is PackageInfo -> item.packageName
                is ApplicationInfo -> item.packageName
                else -> null
            }
            if (pkg == hostPkg) {
                iter.remove()
            }
        }
    }
}
