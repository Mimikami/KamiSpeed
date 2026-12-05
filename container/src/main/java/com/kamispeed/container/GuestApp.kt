package com.kamispeed.container

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File

class GuestApp(
    val packageName: String,
    val appInfo: ApplicationInfo,
    val dataDir: File,
    val launcherActivity: String?,
) {
    private var hostContext: Context? = null

    val filesDir: File get() = File(dataDir, "files")
    val cacheDir: File get() = File(dataDir, "cache")
    val codeCacheDir: File get() = File(dataDir, "code_cache")
    val databasesDir: File get() = File(dataDir, "databases")
    val sharedPrefsDir: File get() = File(dataDir, "shared_prefs")
    val externalDir: File get() = File(dataDir, "external")

    private val activityInfoCache: Map<String, ActivityInfo> by lazy {
        val map = HashMap<String, ActivityInfo>()
        val pm = getPm() ?: return@lazy map
        try {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of((PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA).toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA)
            }
            pi.activities?.forEach { info ->
                if (!info.name.isNullOrEmpty()) {
                    map[info.name] = info
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "load activities of $packageName failed: ${t.message}")
        }
        map
    }

    internal fun bindHost(context: Context) {
        this.hostContext = context.applicationContext
    }

    private fun getPm(): PackageManager? = hostContext?.packageManager

    fun activityInfo(activityClassName: String): ActivityInfo? {
        val pm = getPm() ?: return null
        val cached = activityInfoCache[activityClassName] ?: run {
            try {
                val cn = ComponentName(packageName, activityClassName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getActivityInfo(cn, PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getActivityInfo(cn, PackageManager.GET_META_DATA)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "getActivityInfo($activityClassName) failed: ${t.message}")
                null
            }
        } ?: return null

        return ActivityInfo(cached).apply {
            applicationInfo = this@GuestApp.appInfo
            packageName = this@GuestApp.packageName
            name = activityClassName
        }
    }

    fun queryActivity(intent: Intent): String? {
        val pm = getPm() ?: return null
        return try {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
            list.firstOrNull { it.activityInfo?.packageName == packageName }?.activityInfo?.name
        } catch (t: Throwable) {
            Log.w(TAG, "queryActivity($intent) failed: ${t.message}")
            null
        }
    }

    companion object {
        private const val TAG = "Kami-GuestApp"
    }
}
