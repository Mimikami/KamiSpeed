package com.kamispeed.app

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.kamispeed.app.data.ProfileStore
import com.kamispeed.app.data.SettingsStore
import com.kamispeed.app.data.VolumeKeyMode
import com.kamispeed.container.GuestClient
import com.kamispeed.container.VirtualCore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SpeedApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        instance = this

        val procName = currentProcessNameCompat()
        if (procName.endsWith(":guest")) {
            // :guest process: only initialize VirtualCore + ByteHook
            VirtualCore.attach(this)
            return
        }

        // Host process: initialize stores, IPC client, FloatUi, and lifecycle tracking
        SettingsStore.init(this)
        ProfileStore.init(this)
        SpeedState.init(this)
        GuestClient.init(this)
        FloatUi.attach(this)

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedCount = 0

            override fun onActivityStarted(activity: Activity) {
                if (activity is MainActivity) {
                    startedCount++
                    FloatUi.setHostForeground(true)
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (activity is MainActivity) {
                    startedCount = (startedCount - 1).coerceAtLeast(0)
                    FloatUi.setHostForeground(startedCount > 0)
                }
            }

            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })

        appScope.launch {
            SettingsStore.settings.collect { settings ->
                FloatUi.setEnabled(settings.floatEnabled)
                FloatUi.applySettings(settings)
                GuestClient.setVolumeKeyEnabled(settings.volumeKeyMode != VolumeKeyMode.OFF)
            }
        }

        appScope.launch {
            GuestClient.focusState.collect { focus ->
                FloatUi.onGuestFocusChanged(focus)
            }
        }

        appScope.launch {
            GuestClient.stats.collect { stats ->
                FloatUi.updateStats(stats)
            }
        }

        appScope.launch {
            SpeedState.state.collect { snap ->
                FloatUi.syncSpeed(snap)
            }
        }

        appScope.launch {
            GuestClient.volumeEvents.collect { action ->
                when (SettingsStore.settings.value.volumeKeyMode) {
                    VolumeKeyMode.STEP_SPEED -> {
                        SpeedState.adjustByStep(action)
                        FloatUi.flashBadge(String.format(java.util.Locale.US, "%.1fx", SpeedState.speed))
                    }
                    VolumeKeyMode.TOGGLE_PAUSE -> {
                        SpeedState.togglePaused()
                        FloatUi.flashBadge(if (SpeedState.paused) "⏸" else "▶")
                    }
                    VolumeKeyMode.OFF -> Unit
                }
            }
        }
    }

    private fun currentProcessNameCompat(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return getProcessName() ?: packageName
        }
        val pid = Process.myPid()
        val am = getSystemService(ActivityManager::class.java)
        return am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName ?: packageName
    }

    companion object {
        lateinit var instance: SpeedApp
            private set
    }
}
