package com.kamispeed.app

import com.kamispeed.app.data.AppSettings
import com.kamispeed.app.data.GameProfile
import com.kamispeed.speedhack.EngineMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileStoreSerializationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun gameProfileRoundTrip() {
        val original = GameProfile(
            packageName = "com.example.game",
            defaultSpeed = 5.5f,
            autoEnableSpeed = true,
            engineModeCode = EngineMode.NATIVE_JAVA_H5.code,
            scaleIoTimeouts = true,
            spoofEnabled = false,
            preferredActivity = "com.example.game.MainActivity",
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<GameProfile>(encoded)
        assertEquals(original, decoded)
        assertEquals(EngineMode.NATIVE_JAVA_H5, decoded.engineMode)
    }

    @Test
    fun appSettingsDefaultsRoundTrip() {
        val settings = AppSettings()
        val encoded = json.encodeToString(settings)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(settings, decoded)
    }
}
