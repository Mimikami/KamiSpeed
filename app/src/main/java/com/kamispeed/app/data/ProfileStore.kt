package com.kamispeed.app.data

import android.content.Context
import com.kamispeed.container.LaunchTargets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ProfileStore {

    private const val PREF = "kamispeed_profiles_v1"
    private const val KEY_JSON = "profiles_json"
    private const val KEY_MIGRATED = "migrated_legacy"

    private const val LEGACY_FAVS_PREF = "kamispeed_favorites"
    private const val LEGACY_FAVS_KEY = "packages"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _profiles = MutableStateFlow<List<GameProfile>>(emptyList())
    val profiles: StateFlow<List<GameProfile>> = _profiles.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_JSON, null)
        val loaded = if (!raw.isNullOrBlank()) {
            try {
                json.decodeFromString<List<GameProfile>>(raw)
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }

        if (!sp.getBoolean(KEY_MIGRATED, false) && loaded.isEmpty()) {
            val legacyPkgs = ctx.getSharedPreferences(LEGACY_FAVS_PREF, Context.MODE_PRIVATE)
                .getStringSet(LEGACY_FAVS_KEY, emptySet())
                ?.toList()
                .orEmpty()
            val migrated = legacyPkgs.mapIndexed { idx, pkg ->
                GameProfile(
                    packageName = pkg,
                    preferredActivity = LaunchTargets.preferred(ctx, pkg),
                    sortOrder = idx,
                )
            }
            _profiles.value = migrated
            saveInternal(migrated)
            sp.edit().putBoolean(KEY_MIGRATED, true).apply()
        } else {
            _profiles.value = loaded
        }
    }

    fun get(packageName: String): GameProfile? =
        _profiles.value.firstOrNull { it.packageName == packageName }

    fun contains(packageName: String): Boolean =
        _profiles.value.any { it.packageName == packageName }

    fun upsert(profile: GameProfile) {
        val list = _profiles.value.toMutableList()
        val idx = list.indexOfFirst { it.packageName == profile.packageName }
        val sanitized = profile.copy(
            defaultSpeed = profile.defaultSpeed.coerceIn(0.1f, 50.0f)
        )
        if (idx >= 0) {
            list[idx] = sanitized
        } else {
            list.add(sanitized.copy(sortOrder = list.size))
        }
        update(list)
    }

    fun addIfAbsent(packageName: String) {
        if (contains(packageName)) return
        val preferred = appContext?.let { LaunchTargets.preferred(it, packageName) }
        upsert(GameProfile(packageName = packageName, preferredActivity = preferred))
    }

    fun remove(packageName: String) {
        update(_profiles.value.filterNot { it.packageName == packageName })
    }

    fun markLaunched(packageName: String) {
        val existing = get(packageName) ?: return
        upsert(existing.copy(lastLaunchedAt = System.currentTimeMillis()))
    }

    private fun update(list: List<GameProfile>) {
        _profiles.value = list
        saveInternal(list)
    }

    private fun saveInternal(list: List<GameProfile>) {
        val ctx = appContext ?: return
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, json.encodeToString(list))
            .apply()
    }
}
