package com.kamispeed.container

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import java.io.File

object GuestAppManager {

    private const val TAG = "Kami-GuestAppMgr"
    private val cache = HashMap<String, GuestApp>()
    private val lock = Any()

    @Volatile
    private var host: Context? = null

    fun init(context: Context) {
        host = context.applicationContext
    }

    fun getOrCreate(hostContext: Context, packageName: String): GuestApp? {
        synchronized(lock) {
            cache[packageName]?.let { return it }
            val created = create(hostContext, packageName) ?: return null
            cache[packageName] = created
            return created
        }
    }

    fun peek(packageName: String): GuestApp? = synchronized(lock) { cache[packageName] }

    fun running(): List<GuestApp> = synchronized(lock) { cache.values.toList() }

    fun isGuestPackage(pkg: String?): Boolean {
        if (pkg == null) return false
        return synchronized(lock) { cache.containsKey(pkg) }
    }

    fun remove(packageName: String) {
        synchronized(lock) { cache.remove(packageName) }
    }

    private fun create(hostContext: Context, packageName: String): GuestApp? {
        var step = "getApplicationInfo"
        return try {
            val pm = hostContext.packageManager
            val rawAi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            }
            val ai = android.content.pm.ApplicationInfo(rawAi)

            step = "prepareDataDir"
            val dataDir = File(hostContext.dataDir, "virtual/$packageName")
            val subdirs = arrayOf(
                "files", "cache", "code_cache", "no_backup",
                "databases", "shared_prefs", "external", "de", "ce", "obb"
            )
            for (s in subdirs) {
                File(dataDir, s).mkdirs()
            }

            step = "patchApplicationInfo"
            ai.uid = Process.myUid()
            ai.dataDir = dataDir.absolutePath
            Reflect.set(ai, "deviceProtectedDataDir", File(dataDir, "de").absolutePath)
            Reflect.set(ai, "credentialProtectedDataDir", File(dataDir, "ce").absolutePath)
            // Preserve Split APK fields intact (sourceDir, splitSourceDirs, splitNames)
            alignGuestAbi(hostContext, ai, dataDir)

            step = "resolveLauncher"
            val launcher = try {
                pm.getLaunchIntentForPackage(packageName)?.component?.className
            } catch (_: Throwable) {
                null
            }

            val guest = GuestApp(packageName, ai, dataDir, launcher).apply {
                bindHost(hostContext)
            }
            Log.i(
                TAG,
                "guest ready: $packageName (uid=${ai.uid}, splits=${ai.splitSourceDirs?.size ?: 0}, launcher=$launcher)"
            )
            Diag.info("create-guest", packageName, "Guest ready (splits=${ai.splitSourceDirs?.size ?: 0})")
            guest
        } catch (t: Throwable) {
            Log.e(TAG, "create($packageName) failed at $step", t)
            Diag.fail("create-guest/$step", packageName, t)
            null
        }
    }

    private fun alignGuestAbi(
        hostContext: Context,
        ai: android.content.pm.ApplicationInfo,
        dataDir: File,
    ) {
        val hostPrimaryAbi = (Reflect.get(hostContext.applicationInfo, "primaryCpuAbi") as? String)
            ?.takeIf { it.isNotBlank() }
            ?: if (Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
        val guestPrimaryAbi = Reflect.get(ai, "primaryCpuAbi") as? String
        if (guestPrimaryAbi == hostPrimaryAbi) return

        val guestAbis = AbiChecker.collectGuestAbis(ai)
        if (!guestAbis.contains(hostPrimaryAbi)) {
            Log.w(
                TAG,
                "guest ${ai.packageName} has no $hostPrimaryAbi libs (available=$guestAbis, primary=$guestPrimaryAbi)"
            )
            return
        }

        Reflect.set(ai, "primaryCpuAbi", hostPrimaryAbi)
        Reflect.set(ai, "secondaryCpuAbi", null)

        val archFolder = when (hostPrimaryAbi) {
            "arm64-v8a" -> "arm64"
            "armeabi-v7a", "armeabi" -> "arm"
            else -> hostPrimaryAbi
        }
        val siblingDir = ai.nativeLibraryDir?.let { File(File(it).parentFile, archFolder) }
        val hasSiblingSos = siblingDir?.isDirectory == true &&
            siblingDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }?.isNotEmpty() == true

        var extractedCount = 0
        if (hasSiblingSos && siblingDir != null) {
            ai.nativeLibraryDir = siblingDir.absolutePath
        } else {
            val alignedLibDir = File(dataDir, "lib/$hostPrimaryAbi").apply { mkdirs() }
            val extractFlag = (ai.flags and android.content.pm.ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS) != 0
            if (extractFlag || AbiChecker.hasCompressedLibs(ai, hostPrimaryAbi)) {
                extractedCount = AbiChecker.extractLibsForAbi(ai, hostPrimaryAbi, alignedLibDir)
            }
            ai.nativeLibraryDir = alignedLibDir.absolutePath
        }

        Log.i(
            TAG,
            "aligned guest ABI for ${ai.packageName}: $guestPrimaryAbi -> $hostPrimaryAbi (nativeLibDir=${ai.nativeLibraryDir}, extracted=$extractedCount)"
        )
        Diag.info("align-abi", ai.packageName, "$guestPrimaryAbi -> $hostPrimaryAbi")
    }
}
