package com.kamispeed.container

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.os.Bundle
import android.view.Choreographer
import android.view.KeyEvent
import android.view.ViewTreeObserver
import android.view.Window
import com.kamispeed.speedhack.EngineMode
import com.kamispeed.speedhack.Speed
import com.kamispeed.speedhack.WebViewSpeedInjector
import java.lang.reflect.Proxy
import java.util.WeakHashMap

class ContainerInstrumentation(private val base: Instrumentation) : Instrumentation() {

    private val focusListeners = WeakHashMap<Activity, ViewTreeObserver.OnWindowFocusChangeListener>()
    private val hookedWindows = WeakHashMap<Window, Boolean>()

    @Volatile
    var volumeKeyEnabled: Boolean = false

    @Volatile
    private var fpsActive = false
    private var frameCount = 0
    private var lastFpsNs = 0L
    private var focusedActivity: Activity? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!fpsActive) return
            if (lastFpsNs == 0L) {
                lastFpsNs = frameTimeNanos
            }
            frameCount++
            val elapsed = frameTimeNanos - lastFpsNs
            if (elapsed >= 1_000_000_000L) {
                val fps = frameCount * 1_000_000_000f / elapsed.toFloat()
                frameCount = 0
                lastFpsNs = frameTimeNanos
                focusedActivity?.let { ContainerLifecycle.notifyFps(it, fps) }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        val fields = arrayOf(
            "mThread", "mInstrContext", "mAppContext", "mComponent",
            "mWatcher", "mUiAutomationConnection", "mActivityMonitors"
        )
        for (f in fields) {
            val value = Reflect.get(base, f)
            if (value != null) {
                Reflect.set(this, f, value)
            }
        }
        instance = this
    }

    override fun newApplication(cl: ClassLoader?, className: String?, context: android.content.Context?): Application {
        val app = try {
            base.newApplication(cl, className, context)
        } catch (t: Throwable) {
            throw RuntimeException(t)
        }
        ContextPackage.wrapApplication(app)
        return app
    }

    override fun callApplicationOnCreate(app: Application?) {
        base.callApplicationOnCreate(app)
        if (app != null) {
            app.baseContext?.let { ContextPackage.pointLoadedApkToHost(it) }
        }
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        ContextPackage.wrapActivity(activity)
        base.callActivityOnCreate(activity, icicle)
        ContextPackage.applyGuestTaskDescription(activity)
        installWindowKeyHook(activity)
        Speed.rescan()
    }

    override fun callActivityOnResume(activity: Activity) {
        base.callActivityOnResume(activity)
        try {
            val decor = activity.window?.decorView
            if (decor != null && !focusListeners.containsKey(activity)) {
                val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                    onFocusUpdate(activity, hasFocus)
                }
                decor.viewTreeObserver.addOnWindowFocusChangeListener(listener)
                focusListeners[activity] = listener
            }
            onFocusUpdate(activity, activity.hasWindowFocus())

            if (Speed.engineMode == EngineMode.NATIVE_JAVA_H5) {
                WebViewSpeedInjector.attachAndSync(activity, Speed.scale, Speed.enabled, Speed.paused)
            }
            if (Speed.hookedSlotCount == 0) {
                Speed.rescan()
                val h = android.os.Handler(android.os.Looper.getMainLooper())
                h.postDelayed({ if (Speed.hookedSlotCount == 0) Speed.rescan() }, 500L)
                h.postDelayed({ if (Speed.hookedSlotCount == 0) Speed.rescan() }, 2500L)
            }
        } catch (_: Throwable) {
        }
    }

    override fun callActivityOnPause(activity: Activity) {
        base.callActivityOnPause(activity)
        if (focusedActivity === activity) {
            onFocusUpdate(activity, false)
        }
    }

    override fun callActivityOnDestroy(activity: Activity) {
        try {
            val listener = focusListeners.remove(activity)
            val decor = activity.window?.decorView
            if (listener != null && decor != null && decor.viewTreeObserver.isAlive) {
                decor.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            }
            if (focusedActivity === activity) {
                stopFpsMonitor()
            }
        } catch (_: Throwable) {
        }
        base.callActivityOnDestroy(activity)
    }

    private fun onFocusUpdate(activity: Activity, hasFocus: Boolean) {
        ContainerLifecycle.notifyWindowFocus(activity, hasFocus)
        if (hasFocus) {
            focusedActivity = activity
            startFpsMonitor()
        } else if (focusedActivity === activity) {
            stopFpsMonitor()
        }
    }

    private fun startFpsMonitor() {
        if (fpsActive) return
        fpsActive = true
        frameCount = 0
        lastFpsNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopFpsMonitor() {
        fpsActive = false
        focusedActivity = null
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun installWindowKeyHook(activity: Activity) {
        val window = activity.window ?: return
        if (hookedWindows.containsKey(window)) return
        val orig = window.callback ?: return
        if (Proxy.isProxyClass(orig.javaClass)) return

        val proxy = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java)
        ) { _, method, args ->
            if (method.name == "dispatchKeyEvent" && args != null && args.size == 1 && args[0] is KeyEvent) {
                val ev = args[0] as KeyEvent
                if (volumeKeyEnabled && ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) {
                    val action = when (ev.keyCode) {
                        KeyEvent.KEYCODE_VOLUME_UP -> 1
                        KeyEvent.KEYCODE_VOLUME_DOWN -> -1
                        else -> 0
                    }
                    if (action != 0 && ContainerLifecycle.notifyVolumeKey(action)) {
                        return@newProxyInstance true
                    }
                }
            }
            val safeArgs = args ?: emptyArray()
            try {
                method.invoke(orig, *safeArgs)
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw (e.targetException ?: e)
            }
        } as Window.Callback

        window.callback = proxy
        hookedWindows[window] = true
    }

    companion object {
        @Volatile
        var instance: ContainerInstrumentation? = null
            private set
    }
}
