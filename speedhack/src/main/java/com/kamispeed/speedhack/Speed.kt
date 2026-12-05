package com.kamispeed.speedhack

import android.util.Log
import com.bytedance.android.bytehook.ByteHook

/**
 * Kotlin facade for the native speedhack engine (ByteHook-backed).
 * Must be initialized inside the :guest process where the target game runs.
 */
object Speed {

    private const val TAG = "KamiSpeed-Core"

    const val MIN_SCALE = 0.1
    const val MAX_SCALE = 50.0
    const val SOFT_WARN_SCALE = 20.0

    @Volatile
    private var nativeReady = false

    @Volatile
    private var currentMode = EngineMode.NATIVE

    private external fun nativeInit(mode: Int): Boolean
    private external fun nativeSetMode(mode: Int): Boolean
    private external fun nativeSetScale(scale: Double)
    private external fun nativeGetScale(): Double
    private external fun nativeSetEnabled(on: Boolean)
    private external fun nativeIsEnabled(): Boolean
    private external fun nativeSetPaused(paused: Boolean)
    private external fun nativeIsPaused(): Boolean
    private external fun nativeSetScaleIo(on: Boolean)
    private external fun nativeIsScaleIo(): Boolean
    private external fun nativeHookCount(): Int
    private external fun nativeRescan(): Int
    private external fun nativeVirtOffsetMs(): Long
    private external fun nativeGetHookedModulesSummary(): String

    @Synchronized
    fun init(mode: EngineMode = currentMode): Boolean {
        currentMode = mode
        if (nativeReady) return true
        return try {
            val bhResult = ByteHook.init(
                ByteHook.ConfigBuilder()
                    .setMode(ByteHook.Mode.AUTOMATIC)
                    .setDebug(false)
                    .build()
            )
            Log.i(TAG, "ByteHook.init = $bhResult")
            System.loadLibrary("speedhack")
            nativeReady = nativeInit(mode.code)
            Log.i(TAG, "speedhack nativeInit(${mode.name}) = $nativeReady")
            nativeReady
        } catch (t: Throwable) {
            Log.e(TAG, "Speed.init failed", t)
            false
        }
    }

    val ready: Boolean
        get() = nativeReady

    var engineMode: EngineMode
        get() = currentMode
        set(value) {
            currentMode = value
            if (nativeReady) {
                nativeSetMode(value.code)
            }
        }

    var scale: Double
        get() = if (nativeReady) nativeGetScale().coerceIn(MIN_SCALE, MAX_SCALE) else 1.0
        set(value) {
            if (!nativeReady) return
            nativeSetScale(value.coerceIn(MIN_SCALE, MAX_SCALE))
        }

    var enabled: Boolean
        get() = nativeReady && nativeIsEnabled()
        set(value) {
            if (!nativeReady) return
            nativeSetEnabled(value)
        }

    var paused: Boolean
        get() = nativeReady && nativeIsPaused()
        set(value) {
            if (!nativeReady) return
            nativeSetPaused(value)
        }

    var scaleIoTimeouts: Boolean
        get() = nativeReady && nativeIsScaleIo()
        set(value) {
            if (nativeReady) nativeSetScaleIo(value)
        }

    val hookedSlotCount: Int
        get() = if (nativeReady) nativeHookCount() else 0

    fun rescan(): Int = if (nativeReady) nativeRescan() else 0

    val virtOffsetMs: Long
        get() = if (nativeReady) nativeVirtOffsetMs() else 0L

    val hookedModulesSummary: String
        get() = if (nativeReady) nativeGetHookedModulesSummary() else ""

    fun apply(
        scaleValue: Double,
        on: Boolean = true,
        isPaused: Boolean = false,
        mode: EngineMode = currentMode,
        scaleIo: Boolean = scaleIoTimeouts,
    ) {
        if (!init(mode)) return
        if (currentMode != mode) {
            engineMode = mode
        }
        scaleIoTimeouts = scaleIo
        scale = scaleValue
        paused = isPaused
        enabled = on
    }

    fun reset() {
        if (!nativeReady) return
        paused = false
        scale = 1.0
        enabled = false
    }
}
