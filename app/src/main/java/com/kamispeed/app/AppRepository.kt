package com.kamispeed.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.kamispeed.container.AbiCheckResult
import com.kamispeed.container.AbiChecker

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable,
    val system: Boolean,
    val isGame: Boolean,
    val abiCheck: AbiCheckResult,
)

object AppRepository {

    private const val SELF = "com.kamispeed.app"

    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val installed: List<ApplicationInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        return installed.asSequence()
            .filter { it.packageName != SELF }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .map { toEntry(context, pm, it) }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun entryOf(context: Context, packageName: String): AppEntry? = try {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, 0)
        }
        toEntry(context, pm, info)
    } catch (_: Throwable) {
        null
    }

    private fun toEntry(context: Context, pm: PackageManager, info: ApplicationInfo): AppEntry {
        val isGame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            info.category == ApplicationInfo.CATEGORY_GAME
        } else {
            @Suppress("DEPRECATION")
            (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        }
        return AppEntry(
            label = info.loadLabel(pm).toString(),
            packageName = info.packageName,
            icon = info.loadIcon(pm),
            system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            isGame = isGame,
            abiCheck = AbiChecker.check(context, info.packageName),
        )
    }
}
