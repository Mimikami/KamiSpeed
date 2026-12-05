package com.kamispeed.container

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.util.Locale

data class GuestActivityInfo(
    val className: String,
    val label: String,
    val exported: Boolean,
    val enabled: Boolean,
    val isLauncher: Boolean,
    val looksLikeSdkGate: Boolean,
)

object LaunchTargets {

    private const val TAG = "Kami-LaunchTargets"
    private const val PREF = "speedmaster_launch_target"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun preferred(ctx: Context, pkg: String): String? = prefs(ctx).getString(pkg, null)

    fun setPreferred(ctx: Context, pkg: String, activityClass: String?) {
        prefs(ctx).edit().apply {
            if (activityClass.isNullOrEmpty()) remove(pkg) else putString(pkg, activityClass)
        }.apply()
    }

    fun resolveStartIntent(ctx: Context, pkg: String, overrideActivity: String? = null): Intent? {
        val cls = overrideActivity?.takeIf { it.isNotBlank() } ?: preferred(ctx, pkg)
        if (cls != null) {
            Log.i(TAG, "use preferred activity: $pkg/$cls")
            return Intent().setComponent(ComponentName(pkg, cls))
        }
        val pm = ctx.packageManager
        pm.getLaunchIntentForPackage(pkg)?.let { return it }

        val pi = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            }
        } catch (t: Throwable) {
            Diag.fail("resolve-intent", pkg, t)
            null
        } ?: return null

        val act = pi.activities?.firstOrNull { it.exported && it.enabled } ?: return null
        return Intent().setComponent(ComponentName(pkg, act.name))
    }

    fun list(ctx: Context, pkg: String): List<GuestActivityInfo> {
        val pm = ctx.packageManager
        val launcher = pm.getLaunchIntentForPackage(pkg)?.component?.className
        val result = ArrayList<GuestActivityInfo>()
        try {
            val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, flags)
            }
            pi.activities?.forEach { info ->
                result.add(toEntry(pm, info, launcher))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "list($pkg) failed: ${t.message}")
            Diag.fail("list-activities", pkg, t)
        }
        result.sortWith(
            compareByDescending<GuestActivityInfo> { it.isLauncher }
                .thenByDescending { it.looksLikeSdkGate }
                .thenBy { it.className }
        )
        return result
    }

    private fun toEntry(pm: PackageManager, info: ActivityInfo, launcher: String?): GuestActivityInfo {
        val label = try {
            info.loadLabel(pm).toString()
        } catch (_: Throwable) {
            info.name ?: ""
        }
        val name = info.name ?: ""
        val lower = name.lowercase(Locale.ROOT)
        val gate = lower.contains("permission") ||
            lower.contains(".sdk.") ||
            lower.contains("splash") ||
            lower.contains("privacy") ||
            lower.contains("agreement") ||
            lower.contains("welcome")
        return GuestActivityInfo(
            className = name,
            label = label,
            exported = info.exported,
            enabled = info.enabled,
            isLauncher = name == launcher,
            looksLikeSdkGate = gate,
        )
    }
}
