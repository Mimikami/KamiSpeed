package com.kamispeed.app.data

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode { DARK, LIGHT, SYSTEM }

@Serializable
enum class AccentTheme { EMERALD, CYAN, AMBER, VIOLET, DYNAMIC }

@Serializable
enum class AppLanguage { SYSTEM, ZH, EN }

@Serializable
enum class VolumeKeyMode { OFF, STEP_SPEED, TOGGLE_PAUSE }

@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentColor: AccentTheme = AccentTheme.EMERALD,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val presetSpeeds: List<Float> = listOf(0.5f, 1.0f, 2.0f, 5.0f, 10.0f),
    val fineStep: Float = 0.5f,
    val floatAutoFadeSec: Int = 3,
    val floatShowHud: Boolean = true,
    val floatEnabled: Boolean = true,
    val volumeKeyMode: VolumeKeyMode = VolumeKeyMode.OFF,
    val onboardingDismissed: Boolean = false,
)
