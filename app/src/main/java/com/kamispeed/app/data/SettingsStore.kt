package com.kamispeed.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object SettingsStore {

    private const val PREF = "kamispeed_settings_v1"
    private const val KEY_JSON = "settings_json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_JSON, null)
        if (!raw.isNullOrBlank()) {
            try {
                _settings.value = json.decodeFromString(raw)
            } catch (_: Throwable) {
            }
        }
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, json.encodeToString(next))
            .apply()
    }
}
