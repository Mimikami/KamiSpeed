package com.kamispeed.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.kamispeed.app.data.AppLanguage
import com.kamispeed.app.data.ProfileStore
import com.kamispeed.app.data.SettingsStore
import com.kamispeed.app.ui.KamiSpeedApp
import com.kamispeed.app.ui.theme.KamiSpeedTheme
import com.kamispeed.container.GuestClient
import com.kamispeed.container.LaunchTargets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        applyLanguage(SettingsStore.settings.value.language)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotifPermissionIfNeeded()
        handleLaunchExtras(intent)

        setContent {
            val settings by SettingsStore.settings.collectAsState()
            KamiSpeedTheme(
                themeMode = settings.themeMode,
                accent = settings.accentColor,
            ) {
                KamiSpeedApp(
                    onApplyLanguage = { lang -> applyLanguage(lang) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchExtras(intent)
    }

    private fun handleLaunchExtras(intent: Intent?) {
        val pkg = intent?.getStringExtra(EXTRA_LAUNCH_PKG) ?: return
        val targetAct = intent.getStringExtra(EXTRA_TARGET_ACTIVITY)
        if (!targetAct.isNullOrBlank()) {
            LaunchTargets.setPreferred(this, pkg, targetAct)
        }
        ProfileStore.addIfAbsent(pkg)
        val profile = ProfileStore.get(pkg) ?: return
        SpeedService.send(this, SpeedService.ACTION_SHOW_PANEL)
        SpeedState.applyProfile(profile)
        CoroutineScope(Dispatchers.Main.immediate).launch {
            GuestClient.launchGuest(
                packageName = profile.packageName,
                preferredActivity = profile.preferredActivity,
                scale = profile.defaultSpeed.toDouble(),
                enabled = profile.autoEnableSpeed,
                paused = false,
                engineMode = profile.engineMode,
                scaleIo = profile.scaleIoTimeouts,
                spoofEnabled = profile.spoofEnabled,
            )
        }
    }

    private fun applyLanguage(lang: AppLanguage) {
        val desired = when (lang) {
            AppLanguage.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
            AppLanguage.ZH -> LocaleListCompat.forLanguageTags("zh-CN")
            AppLanguage.EN -> LocaleListCompat.forLanguageTags("en")
        }
        if (AppCompatDelegate.getApplicationLocales() != desired) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
    }

    companion object {
        const val EXTRA_LAUNCH_PKG = "launch_pkg"
        const val EXTRA_TARGET_ACTIVITY = "target_activity"
    }
}
