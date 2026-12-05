package com.kamispeed.container

import android.app.Application
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.util.Log
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

object FakeService {

    private const val TAG = "Kami-FakeService"
    private val running = ConcurrentHashMap<String, Service>()
    private val startId = AtomicInteger(0)

    data class GuestEnv(
        val mainThread: Any,
        val classLoader: ClassLoader,
        val application: Application,
    )

    private val dummyActivityManager: Any by lazy {
        try {
            val iface = Class.forName("android.app.IActivityManager")
            Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, _ ->
                when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    else -> null
                }
            }
        } catch (_: Throwable) {
            Any()
        }
    }

    private fun key(component: ComponentName): String =
        "${component.packageName}/${component.className}"

    fun isGuestTarget(intent: Intent?): Boolean {
        val comp = intent?.component ?: return false
        return GuestAppManager.peek(comp.packageName) != null
    }

    fun start(intent: Intent): ComponentName? {
        val component = intent.component ?: return null
        return try {
            val k = key(component)
            running[k]?.let { existing ->
                existing.onStartCommand(intent, 0, startId.incrementAndGet())
                Log.i(TAG, "fake service restarted: $component")
                return component
            }
            val env = envFor(component.packageName) ?: return null
            val serviceClass = Class.forName(component.className, true, env.classLoader)
            val ctor = serviceClass.getDeclaredConstructor().apply { isAccessible = true }
            val service = ctor.newInstance() as Service
            Reflect.call(service, "attachBaseContext", env.application.baseContext)
            Reflect.set(service, "mApplication", env.application)
            Reflect.set(service, "mActivityManager", dummyActivityManager)
            Reflect.set(service, "mThread", env.mainThread)
            Reflect.set(service, "mClassName", component.className)
            service.onCreate()
            service.onStartCommand(intent, 0, startId.incrementAndGet())
            running[k] = service
            Log.i(TAG, "fake service started: $component")
            component
        } catch (t: Throwable) {
            Log.w(TAG, "fake service start failed: $component", t)
            null
        }
    }

    fun stop(intent: Intent): Boolean {
        val component = intent.component ?: return false
        val service = running.remove(key(component)) ?: return false
        try {
            service.onDestroy()
        } catch (t: Throwable) {
            Log.w(TAG, "fake service onDestroy failed: $component", t)
        }
        return true
    }

    fun bind(intent: Intent): Boolean = start(intent) != null

    fun stopAll() {
        for ((k, svc) in running) {
            try {
                svc.onDestroy()
            } catch (_: Throwable) {
            }
            running.remove(k)
        }
    }

    fun envFor(packageName: String): GuestEnv? {
        val guest = GuestAppManager.peek(packageName) ?: return null
        return try {
            val atClass = Class.forName("android.app.ActivityThread")
            val mainThread = Reflect.callStatic(atClass, "currentActivityThread") ?: return null
            val compatClass = Class.forName("android.content.res.CompatibilityInfo")
            val compat = Reflect.callStatic(compatClass, "getDefaultCompatibilityInfo")
                ?: Reflect.getStatic(compatClass, "DEFAULT_COMPATIBILITY_INFO")
            val loadedApk = Reflect.call(mainThread, "getPackageInfoNoCheck", guest.appInfo, compat)
                ?: return null
            val cl = Reflect.call(loadedApk, "getClassLoader") as? ClassLoader ?: return null
            val app = Reflect.call(loadedApk, "makeApplication", false, null) as? Application
                ?: return null
            GuestEnv(mainThread, cl, app)
        } catch (t: Throwable) {
            Log.w(TAG, "guestEnv($packageName) failed", t)
            null
        }
    }
}
