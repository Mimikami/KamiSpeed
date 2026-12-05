package com.kamispeed.container

import android.app.NotificationManager
import android.os.IBinder
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Proxies common Android system service Binders in ServiceManager.sCache (and cached static
 * singletons like NotificationManager.sService) so guest calls carrying guest packageName or
 * AttributionSource never fail uid/package ownership checks.
 */
object SystemServiceProxy {

    private const val TAG = "Kami-SysProxy"

    @Volatile
    var installedCount: Int = 0
        private set

    private val targets = listOf(
        "notification" to "android.app.INotificationManager",
        "appops" to "com.android.internal.app.IAppOpsService",
        "alarm" to "android.app.IAlarmManager",
        "jobscheduler" to "android.app.job.IJobScheduler",
        "audio" to "android.media.IAudioService",
        "clipboard" to "android.content.IClipboard",
        "vibrator_manager" to "android.os.IVibratorManagerService",
        "vibrator" to "android.os.IVibratorService",
        "wifi" to "android.net.wifi.IWifiManager",
        "location" to "android.location.ILocationManager",
        "media_session" to "android.media.session.ISessionManager",
        "autofill" to "android.view.autofill.IAutoFillManager",
    )

    fun install(): Int {
        if (installedCount > 0) return installedCount
        var count = 0
        try {
            val smClass = Class.forName("android.os.ServiceManager")
            @Suppress("UNCHECKED_CAST")
            val sCache = Reflect.getStatic(smClass, "sCache") as? MutableMap<String, IBinder>
                ?: return 0

            for ((serviceName, ifaceName) in targets) {
                if (hookService(smClass, sCache, serviceName, ifaceName)) {
                    count++
                }
            }
            installedCount = count
            Log.i(TAG, "installed $count/${targets.size} system service proxies")
        } catch (t: Throwable) {
            Log.w(TAG, "install failed: ${t.message}")
            Diag.noteReflect("SystemServiceProxy.install", t)
        }
        return count
    }

    private fun hookService(
        smClass: Class<*>,
        sCache: MutableMap<String, IBinder>,
        serviceName: String,
        ifaceName: String,
    ): Boolean {
        return try {
            val rawBinder = Reflect.callStatic(smClass, "getService", serviceName) as? IBinder
                ?: return false
            if (Proxy.isProxyClass(rawBinder.javaClass)) return true

            val iface = Class.forName(ifaceName)
            val stubClass = Class.forName("$ifaceName\$Stub")
            val realIface = Reflect.callStatic(stubClass, "asInterface", rawBinder) ?: return false

            val ifaceProxy = Proxy.newProxyInstance(
                iface.classLoader,
                arrayOf(iface)
            ) { _, method, args ->
                val name = method.name
                if (name == "asBinder") return@newProxyInstance rawBinder
                if (serviceName == "notification" && name == "cancelAllNotifications") {
                    return@newProxyInstance null
                }
                val safeArgs = args ?: emptyArray()
                val host = StubRegistry.hostPackageName()
                for (i in safeArgs.indices) {
                    val v = safeArgs[i]
                    if (v is String && GuestAppManager.isGuestPackage(v)) {
                        safeArgs[i] = host
                    } else if (v != null && v.javaClass.name.endsWith("AttributionSource")) {
                        ContextPackage.scrubAttributionSource(v)
                    }
                }
                try {
                    method.invoke(realIface, *safeArgs)
                } catch (e: InvocationTargetException) {
                    throw (e.targetException ?: e)
                }
            }

            val binderProxy = Proxy.newProxyInstance(
                IBinder::class.java.classLoader,
                arrayOf(IBinder::class.java)
            ) { _, method, args ->
                if (method.name == "queryLocalInterface") {
                    return@newProxyInstance ifaceProxy
                }
                val safeArgs = args ?: emptyArray()
                try {
                    method.invoke(rawBinder, *safeArgs)
                } catch (e: InvocationTargetException) {
                    throw (e.targetException ?: e)
                }
            } as IBinder

            sCache[serviceName] = binderProxy

            if (serviceName == "notification") {
                Reflect.callStatic(NotificationManager::class.java, "getService")
                Reflect.setStatic(NotificationManager::class.java, "sService", ifaceProxy)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}
