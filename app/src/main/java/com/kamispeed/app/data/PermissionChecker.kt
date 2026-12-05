package com.kamispeed.app.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale

enum class OemFamily {
    XIAOMI_HYPEROS,
    OPPO_COLOROS,
    VIVO_ORIGINOS,
    HUAWEI_HONOR,
    SAMSUNG_ONEUI,
    GENERIC,
}

data class PermissionStatus(
    val overlayGranted: Boolean,
    val notificationGranted: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val oemFamily: OemFamily,
) {
    val allCoreGranted: Boolean
        get() = overlayGranted && notificationGranted && batteryOptimizationIgnored
}

object PermissionChecker {

    fun check(context: Context): PermissionStatus {
        val overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        val notif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val battery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(PowerManager::class.java)
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } else {
            true
        }
        return PermissionStatus(
            overlayGranted = overlay,
            notificationGranted = notif,
            batteryOptimizationIgnored = battery,
            oemFamily = detectOem(),
        )
    }

    fun detectOem(): OemFamily {
        val m = Build.MANUFACTURER.lowercase(Locale.ROOT)
        val b = Build.BRAND.lowercase(Locale.ROOT)
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") || b.contains("xiaomi") ->
                OemFamily.XIAOMI_HYPEROS
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") ->
                OemFamily.OPPO_COLOROS
            m.contains("vivo") || m.contains("iqoo") ->
                OemFamily.VIVO_ORIGINOS
            m.contains("huawei") || m.contains("honor") ->
                OemFamily.HUAWEI_HONOR
            m.contains("samsung") ->
                OemFamily.SAMSUNG_ONEUI
            else -> OemFamily.GENERIC
        }
    }

    fun overlaySettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        } else {
            appDetailsIntent(context)
        }

    fun batterySettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        } else {
            appDetailsIntent(context)
        }

    fun notificationSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        } else {
            appDetailsIntent(context)
        }

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
}
