package com.kamispeed.app.data

import com.kamispeed.speedhack.EngineMode
import kotlinx.serialization.Serializable

@Serializable
data class GameProfile(
    val packageName: String,
    val defaultSpeed: Float = 2.0f,
    val autoEnableSpeed: Boolean = true,
    val engineModeCode: Int = EngineMode.NATIVE.code,
    val scaleIoTimeouts: Boolean = false,
    val spoofEnabled: Boolean = true,
    val preferredActivity: String? = null,
    val lastLaunchedAt: Long = 0L,
    val sortOrder: Int = 0,
) {
    val engineMode: EngineMode
        get() = EngineMode.fromCode(engineModeCode)
}
