package com.kamispeed.container

import android.app.Activity
import java.util.concurrent.CopyOnWriteArrayList

object ContainerLifecycle {

    interface FocusListener {
        fun onGuestWindowFocus(activity: Activity, hasFocus: Boolean)
    }

    interface StatsListener {
        fun onGuestFps(activity: Activity, fps: Float)
    }

    interface VolumeKeyListener {
        fun onVolumeKey(action: Int): Boolean
    }

    private val focusListeners = CopyOnWriteArrayList<FocusListener>()
    private val statsListeners = CopyOnWriteArrayList<StatsListener>()
    private val volumeListeners = CopyOnWriteArrayList<VolumeKeyListener>()

    fun addListener(listener: FocusListener) {
        focusListeners.addIfAbsent(listener)
    }

    fun removeListener(listener: FocusListener) {
        focusListeners.remove(listener)
    }

    fun addStatsListener(listener: StatsListener) {
        statsListeners.addIfAbsent(listener)
    }

    fun addVolumeListener(listener: VolumeKeyListener) {
        volumeListeners.addIfAbsent(listener)
    }

    fun notifyWindowFocus(activity: Activity, hasFocus: Boolean) {
        for (l in focusListeners) {
            l.onGuestWindowFocus(activity, hasFocus)
        }
    }

    fun notifyFps(activity: Activity, fps: Float) {
        for (l in statsListeners) {
            l.onGuestFps(activity, fps)
        }
    }

    fun notifyVolumeKey(action: Int): Boolean {
        var handled = false
        for (l in volumeListeners) {
            if (l.onVolumeKey(action)) handled = true
        }
        return handled
    }
}
