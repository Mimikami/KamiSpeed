package com.kamispeed.app

import android.content.Context
import com.kamispeed.app.data.GameProfile
import com.kamispeed.app.data.SettingsStore
import com.kamispeed.app.data.SpeedSliderMapping
import com.kamispeed.container.GuestClient
import com.kamispeed.speedhack.EngineMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

data class RuntimeSpeedSnapshot(
    val speed: Float = 2.0f,
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val engineMode: EngineMode = EngineMode.NATIVE,
    val scaleIo: Boolean = false,
    val spoofEnabled: Boolean = true,
)

/**
 * Host-side runtime speed state synchronized with :guest over GuestClient AIDL.
 */
object SpeedState {

    private const val PREF = "kamispeed_runtime"
    private const val KEY_SPEED = "speed"
    private const val KEY_ENABLED = "enabled"

    const val MIN = SpeedSliderMapping.MIN_SPEED
    const val MAX = SpeedSliderMapping.MAX_SPEED

    private val _state = MutableStateFlow(RuntimeSpeedSnapshot())
    val state: StateFlow<RuntimeSpeedSnapshot> = _state.asStateFlow()

    val speed: Float get() = _state.value.speed
    val enabled: Boolean get() = _state.value.enabled
    val paused: Boolean get() = _state.value.paused

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val savedSpeed = sp.getFloat(KEY_SPEED, 2.0f).coerceIn(MIN, MAX)
        val savedEnabled = sp.getBoolean(KEY_ENABLED, false)
        _state.value = _state.value.copy(speed = savedSpeed, enabled = savedEnabled)
    }

    fun applyProfile(profile: GameProfile) {
        val next = RuntimeSpeedSnapshot(
            speed = profile.defaultSpeed.coerceIn(MIN, MAX),
            enabled = profile.autoEnableSpeed,
            paused = false,
            engineMode = profile.engineMode,
            scaleIo = profile.scaleIoTimeouts,
            spoofEnabled = profile.spoofEnabled,
        )
        _state.value = next
        persist(next)
        GuestClient.updateRuntimeConfig(next.engineMode, next.scaleIo, next.spoofEnabled)
        GuestClient.updateSpeed(next.speed.toDouble(), next.enabled, next.paused)
    }

    fun setSpeed(value: Float) {
        val clamped = ((value.coerceIn(MIN, MAX) * 10f).roundToInt()) / 10f
        val next = _state.value.copy(speed = clamped.coerceIn(MIN, MAX))
        _state.value = next
        persist(next)
        GuestClient.updateSpeed(next.speed.toDouble(), next.enabled, next.paused)
    }

    fun stepSpeed(delta: Float) {
        setSpeed(_state.value.speed + delta)
    }

    fun setEnabled(value: Boolean) {
        val next = _state.value.copy(enabled = value, paused = if (!value) false else _state.value.paused)
        _state.value = next
        persist(next)
        GuestClient.updateSpeed(next.speed.toDouble(), next.enabled, next.paused)
    }

    fun setPaused(paused: Boolean) {
        val next = _state.value.copy(paused = paused)
        _state.value = next
        GuestClient.updateSpeed(next.speed.toDouble(), next.enabled, next.paused)
    }

    fun togglePaused() {
        setPaused(!_state.value.paused)
    }

    fun reset() {
        val next = _state.value.copy(speed = 1.0f, enabled = false, paused = false)
        _state.value = next
        persist(next)
        GuestClient.updateSpeed(1.0, false, false)
    }

    fun adjustByStep(direction: Int) {
        val step = SettingsStore.settings.value.fineStep
        setSpeed(_state.value.speed + direction * step)
    }

    private fun persist(snap: RuntimeSpeedSnapshot) {
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_SPEED, snap.speed)
            .putBoolean(KEY_ENABLED, snap.enabled)
            .apply()
    }
}
