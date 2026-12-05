package com.kamispeed.container

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.RemoteCallbackList
import android.util.Log
import com.kamispeed.speedhack.EngineMode
import com.kamispeed.speedhack.Speed
import com.kamispeed.speedhack.WebViewSpeedInjector

/**
 * Runs inside the :guest process and exposes IGuestBridge to the Host process.
 */
class GuestBridgeService : Service() {

    private val callbacks = RemoteCallbackList<IGuestCallback>()
    private var lastFocusedActivity: Activity? = null

    private val focusListener = object : ContainerLifecycle.FocusListener {
        override fun onGuestWindowFocus(activity: Activity, hasFocus: Boolean) {
            if (activity.javaClass.name.startsWith("com.kamispeed.app")) return
            if (hasFocus) lastFocusedActivity = activity
            val pkg = try {
                activity.applicationInfo?.packageName ?: VirtualCore.activePackage ?: ""
            } catch (_: Throwable) {
                VirtualCore.activePackage ?: ""
            }
            val displayId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display?.displayId ?: 0
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay?.displayId ?: 0
            }
            broadcast { cb -> cb.onGuestFocusChanged(pkg, displayId, hasFocus) }
        }
    }

    private val statsListener = object : ContainerLifecycle.StatsListener {
        override fun onGuestFps(activity: Activity, fps: Float) {
            val pkg = try {
                activity.applicationInfo?.packageName ?: VirtualCore.activePackage ?: ""
            } catch (_: Throwable) {
                VirtualCore.activePackage ?: ""
            }
            broadcast { cb ->
                cb.onGuestStats(pkg, Speed.hookedSlotCount, fps, Speed.virtOffsetMs)
            }
        }
    }

    private val volumeListener = object : ContainerLifecycle.VolumeKeyListener {
        override fun onVolumeKey(action: Int): Boolean {
            if (callbacks.registeredCallbackCount <= 0) return false
            broadcast { cb -> cb.onVolumeKeyAction(action) }
            return true
        }
    }

    private val binder = object : IGuestBridge.Stub() {
        override fun launchGuest(
            packageName: String,
            preferredActivity: String?,
            scale: Double,
            enabled: Boolean,
            paused: Boolean,
            engineMode: Int,
            scaleIo: Boolean,
            spoofEnabled: Boolean,
        ): Boolean {
            val ok = VirtualCore.launch(
                packageName = packageName,
                preferredActivity = preferredActivity,
                speed = scale,
                enableSpeed = enabled,
                paused = paused,
                engineMode = EngineMode.fromCode(engineMode),
                scaleIo = scaleIo,
                spoofEnabled = spoofEnabled,
            )
            if (!ok) {
                val stage = Diag.lastStage ?: "launch"
                val report = Diag.report()
                broadcast { cb -> cb.onGuestError(stage, packageName, report) }
            }
            return ok
        }

        override fun updateSpeed(scale: Double, enabled: Boolean, paused: Boolean) {
            Speed.scale = scale
            Speed.paused = paused
            Speed.enabled = enabled
            if (Speed.engineMode == EngineMode.NATIVE_JAVA_H5) {
                lastFocusedActivity?.let {
                    WebViewSpeedInjector.attachAndSync(it, scale, enabled, paused)
                }
            }
        }

        override fun updateRuntimeConfig(engineMode: Int, scaleIo: Boolean, spoofEnabled: Boolean) {
            Speed.engineMode = EngineMode.fromCode(engineMode)
            Speed.scaleIoTimeouts = scaleIo
            PackageManagerProxy.spoofEnabled = spoofEnabled
        }

        override fun setVolumeKeyEnabled(enabled: Boolean) {
            ContainerInstrumentation.instance?.volumeKeyEnabled = enabled
        }

        override fun getDiagnosticsJson(): String = VirtualCore.diagnosticsJson()

        override fun getActivePackage(): String? = VirtualCore.activePackage

        override fun stopGuestProcess() {
            val pkg = VirtualCore.activePackage ?: ""
            FakeService.stopAll()
            broadcast { cb -> cb.onGuestStopped(pkg) }
            android.os.Handler(mainLooper).postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 80)
        }

        override fun registerCallback(cb: IGuestCallback?) {
            if (cb != null) callbacks.register(cb)
        }

        override fun unregisterCallback(cb: IGuestCallback?) {
            if (cb != null) callbacks.unregister(cb)
        }
    }

    override fun onCreate() {
        super.onCreate()
        VirtualCore.attach(this)
        ContainerLifecycle.addListener(focusListener)
        ContainerLifecycle.addStatsListener(statsListener)
        ContainerLifecycle.addVolumeListener(volumeListener)
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        ContainerLifecycle.removeListener(focusListener)
        callbacks.kill()
        super.onDestroy()
    }

    private inline fun broadcast(block: (IGuestCallback) -> Unit) {
        val n = callbacks.beginBroadcast()
        try {
            for (i in 0 until n) {
                try {
                    block(callbacks.getBroadcastItem(i))
                } catch (t: Throwable) {
                    Log.w(TAG, "callback failed: ${t.message}")
                }
            }
        } finally {
            callbacks.finishBroadcast()
        }
    }

    companion object {
        private const val TAG = "Kami-GuestBridge"
    }
}
