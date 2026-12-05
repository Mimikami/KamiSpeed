package com.kamispeed.container

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

object AmProxy {

    private const val TAG = "Kami-AmProxy"

    @Volatile
    var installed: Boolean = false
        private set

    fun install(): Boolean {
        if (installed) return true
        installed = try {
            val amOk = installSingleton(
                "android.app.ActivityManager",
                arrayOf("IActivityManagerSingleton", "sServiceSingleton", "sSingleton"),
                "android.app.IActivityManager"
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val atmOk = installSingleton(
                    "android.app.ActivityTaskManager",
                    arrayOf("IActivityTaskManagerSingleton", "sServiceSingleton", "sSingleton"),
                    "android.app.IActivityTaskManager"
                )
                atmOk && amOk
            } else {
                amOk
            }
        } catch (t: Throwable) {
            Log.w(TAG, "install failed: ${t.message}")
            Diag.noteReflect("AmProxy.install", t)
            false
        }
        return installed
    }

    private fun installSingleton(holderName: String, fieldNames: Array<String>, ifaceName: String): Boolean {
        return try {
            val holder = Class.forName(holderName)
            var singleton: Any? = null
            for (n in fieldNames) {
                singleton = Reflect.getStatic(holder, n)
                if (singleton != null) break
            }
            if (singleton == null) return false
            val real = Reflect.call(singleton, "get") ?: return false
            if (Proxy.isProxyClass(real.javaClass)) return true
            val iface = Class.forName(ifaceName)
            val proxy = Proxy.newProxyInstance(
                iface.classLoader,
                arrayOf(iface)
            ) { _, method, args -> dispatch(real, method, args) }
            Reflect.set(singleton, "mInstance", proxy)
            Log.i(TAG, "$ifaceName -> proxy installed")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "no $holderName: ${t.message}")
            false
        }
    }

    private fun dispatch(real: Any, method: Method, args: Array<Any?>?): Any? {
        val safeArgs = args ?: emptyArray()
        try {
            if (method.declaringClass == Any::class.java) {
                return method.invoke(real, *safeArgs)
            }
            val name = method.name
            if (name.contains("startActivit", ignoreCase = true)) {
                for (i in safeArgs.indices) {
                    val item = safeArgs[i]
                    if (item is String && GuestAppManager.isGuestPackage(item)) {
                        safeArgs[i] = StubRegistry.hostPackageName()
                    } else if (item is Intent) {
                        safeArgs[i] = rewrite(item)
                    } else if (item is Array<*> && item.isNotEmpty() && item[0] is Intent) {
                        @Suppress("UNCHECKED_CAST")
                        val arr = item as Array<Intent>
                        for (k in arr.indices) {
                            arr[k] = rewrite(arr[k])
                        }
                    }
                }
                return method.invoke(real, *safeArgs)
            }
            if (name.startsWith("startService") || name.startsWith("startForegroundService")) {
                val intent = findIntent(safeArgs)
                if (intent != null && FakeService.isGuestTarget(intent)) {
                    val comp = FakeService.start(intent)
                    return defaultValueFor(method, comp)
                }
            }
            if (name.startsWith("bindService")) {
                val intent = findIntent(safeArgs)
                if (intent != null && FakeService.isGuestTarget(intent)) {
                    val ok = FakeService.bind(intent)
                    return defaultValueFor(method, ok)
                }
            }
            if (name.startsWith("stopService")) {
                val intent = findIntent(safeArgs)
                if (intent != null && FakeService.isGuestTarget(intent)) {
                    val ok = FakeService.stop(intent)
                    return defaultValueFor(method, ok)
                }
            }
            if (name.startsWith("broadcastIntent")) {
                val intent = findIntent(safeArgs)
                if (intent != null && FakeReceiver.shouldHandle(intent)) {
                    FakeReceiver.deliverAsync(intent)
                    return if (method.returnType == Integer.TYPE || method.returnType == Integer::class.java) 0 else true
                }
            }
            if (name == "getContentProvider") {
                if (safeArgs.size >= 2 && safeArgs[1] is String && GuestAppManager.isGuestPackage(safeArgs[1] as String)) {
                    safeArgs[1] = StubRegistry.hostPackageName()
                }
                val holder = method.invoke(real, *safeArgs)
                wrapContentProviderHolder(holder)
                return holder
            } else {
                rewriteCallingPackageArgs(name, safeArgs)
            }
            scrubAttributionArgs(safeArgs)
            return method.invoke(real, *safeArgs)
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        }
    }

    private fun wrapContentProviderHolder(holder: Any?) {
        if (holder == null) return
        try {
            val provider = Reflect.get(holder, "provider") ?: return
            if (Proxy.isProxyClass(provider.javaClass)) return
            val iface = Class.forName("android.content.IContentProvider")
            val proxy = Proxy.newProxyInstance(
                iface.classLoader,
                arrayOf(iface)
            ) { _, m, a ->
                val pArgs = a ?: emptyArray()
                scrubAttributionArgs(pArgs)
                val host = StubRegistry.hostPackageName()
                for (i in pArgs.indices) {
                    val v = pArgs[i]
                    if (v is String && GuestAppManager.isGuestPackage(v)) {
                        pArgs[i] = host
                    }
                }
                try {
                    m.invoke(provider, *pArgs)
                } catch (e: InvocationTargetException) {
                    throw (e.targetException ?: e)
                }
            }
            Reflect.set(holder, "provider", proxy)
        } catch (_: Throwable) {
        }
    }

    private fun rewriteCallingPackageArgs(methodName: String, args: Array<Any?>) {
        val rewriteStrings = methodName.startsWith("registerReceiver") ||
            methodName.startsWith("getIntentSender") ||
            methodName.startsWith("startIntentSender") ||
            methodName.startsWith("startService") ||
            methodName.startsWith("startForegroundService") ||
            methodName.startsWith("bindService") ||
            methodName.startsWith("bindIsolatedService") ||
            methodName.startsWith("bindServiceInstance") ||
            methodName.startsWith("broadcastIntent") ||
            methodName.startsWith("getAppTasks") ||
            methodName.startsWith("getHistoricalProcessExitReasons") ||
            methodName.startsWith("checkPermission") ||
            methodName.startsWith("grantUriPermission") ||
            methodName.startsWith("revokeUriPermission") ||
            methodName == "overridePendingTransition" ||
            methodName == "publishContentProviders"
        if (!rewriteStrings) return
        val host = StubRegistry.hostPackageName()
        for (i in args.indices) {
            val item = args[i]
            if (item is String && GuestAppManager.isGuestPackage(item)) {
                args[i] = host
            }
        }
    }

    private fun scrubAttributionArgs(args: Array<Any?>) {
        for (item in args) {
            if (item != null && item.javaClass.name.endsWith("AttributionSource")) {
                ContextPackage.scrubAttributionSource(item)
            }
        }
    }

    private fun findIntent(args: Array<Any?>): Intent? = args.firstOrNull { it is Intent } as? Intent

    private fun defaultValueFor(method: Method, success: Any?): Any? = when (method.returnType) {
        ComponentName::class.java -> success
        java.lang.Boolean.TYPE, java.lang.Boolean::class.java -> true
        java.lang.Integer.TYPE, java.lang.Integer::class.java -> 1
        java.lang.Long.TYPE -> 1L
        else -> success
    }

    fun rewrite(intent: Intent): Intent {
        val comp = intent.component
        if (comp != null && StubRegistry.isStubComponent(comp)) return intent
        val pkg = comp?.packageName ?: intent.`package` ?: return intent
        val guest = GuestAppManager.peek(pkg) ?: return intent
        return StubRegistry.toStubIntent(guest, intent) ?: intent
    }
}
