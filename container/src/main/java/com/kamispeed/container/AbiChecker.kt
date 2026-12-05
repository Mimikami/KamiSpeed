package com.kamispeed.container

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.io.File
import java.util.zip.ZipFile

data class AbiCheckResult(
    val compatible: Boolean,
    val guestAbis: Set<String>,
    val hostIs64Bit: Boolean,
    val deviceSupports32Bit: Boolean,
    val warningType: AbiWarningType,
)

enum class AbiWarningType {
    NONE,
    GUEST_32BIT_ON_64BIT_ONLY_DEVICE,
    GUEST_64BIT_ON_32BIT_PROCESS,
    NO_NATIVE_LIBS,
}

/**
 * Inspects guest APK native ABIs against the host process and device ABI capabilities.
 */
object AbiChecker {

    fun check(context: Context, packageName: String): AbiCheckResult {
        val pm = context.packageManager
        val ai = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (_: Throwable) {
            return AbiCheckResult(
                compatible = true,
                guestAbis = emptySet(),
                hostIs64Bit = Process.is64Bit(),
                deviceSupports32Bit = Build.SUPPORTED_32_BIT_ABIS.isNotEmpty(),
                warningType = AbiWarningType.NONE,
            )
        }
        return evaluate(
            ai = ai,
            hostIs64Bit = Process.is64Bit(),
            supported64 = Build.SUPPORTED_64_BIT_ABIS.toList(),
            supported32 = Build.SUPPORTED_32_BIT_ABIS.toList(),
        )
    }

    fun evaluate(
        ai: ApplicationInfo,
        hostIs64Bit: Boolean,
        supported64: List<String>,
        supported32: List<String>,
    ): AbiCheckResult {
        val abis = collectGuestAbis(ai)
        val primary = Reflect.get(ai, "primaryCpuAbi") as? String
        if (!primary.isNullOrBlank()) {
            abis.add(primary)
        }
        return evaluateAbis(
            guestAbis = abis,
            hostIs64Bit = hostIs64Bit,
            supported64 = supported64,
            supported32 = supported32,
        )
    }

    fun evaluateAbis(
        guestAbis: Set<String>,
        hostIs64Bit: Boolean,
        supported64: List<String>,
        supported32: List<String>,
    ): AbiCheckResult {
        val deviceSupports32 = supported32.isNotEmpty()
        if (guestAbis.isEmpty()) {
            return AbiCheckResult(
                compatible = true,
                guestAbis = emptySet(),
                hostIs64Bit = hostIs64Bit,
                deviceSupports32Bit = deviceSupports32,
                warningType = AbiWarningType.NO_NATIVE_LIBS,
            )
        }
        val has64 = guestAbis.any { it.contains("64") }
        val has32 = guestAbis.any { it == "armeabi-v7a" || it == "armeabi" || it == "x86" }

        if (!has64 && has32 && !deviceSupports32) {
            return AbiCheckResult(
                compatible = false,
                guestAbis = guestAbis,
                hostIs64Bit = hostIs64Bit,
                deviceSupports32Bit = false,
                warningType = AbiWarningType.GUEST_32BIT_ON_64BIT_ONLY_DEVICE,
            )
        }
        if (has64 && !has32 && !hostIs64Bit) {
            return AbiCheckResult(
                compatible = false,
                guestAbis = guestAbis,
                hostIs64Bit = false,
                deviceSupports32Bit = deviceSupports32,
                warningType = AbiWarningType.GUEST_64BIT_ON_32BIT_PROCESS,
            )
        }
        return AbiCheckResult(
            compatible = true,
            guestAbis = guestAbis,
            hostIs64Bit = hostIs64Bit,
            deviceSupports32Bit = deviceSupports32,
            warningType = AbiWarningType.NONE,
        )
    }

    internal fun collectGuestAbis(ai: ApplicationInfo): MutableSet<String> {
        val out = LinkedHashSet<String>()
        for (apk in collectApkPaths(ai)) {
            val f = File(apk)
            if (!f.exists() || !f.canRead()) continue
            try {
                ZipFile(f).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (name.startsWith("lib/") && name.count { it == '/' } >= 2) {
                            val abi = name.substring(4).substringBefore('/')
                            if (abi.isNotBlank()) out.add(abi)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    internal fun hasCompressedLibs(ai: ApplicationInfo, abi: String): Boolean {
        val prefix = "lib/$abi/"
        for (apk in collectApkPaths(ai)) {
            val f = File(apk)
            if (!f.exists() || !f.canRead()) continue
            try {
                ZipFile(f).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.name.startsWith(prefix) && entry.name.endsWith(".so")) {
                            if (entry.method != java.util.zip.ZipEntry.STORED) {
                                return true
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return false
    }

    internal fun extractLibsForAbi(ai: ApplicationInfo, abi: String, targetDir: File): Int {
        targetDir.mkdirs()
        val sourceFile = ai.sourceDir?.let { File(it) }
        val stamp = buildString {
            append(abi).append(':')
            append(ai.sourceDir ?: "").append(':')
            append(sourceFile?.lastModified() ?: 0L).append(':')
            append(sourceFile?.length() ?: 0L).append(':')
            append(ai.splitSourceDirs?.joinToString(",") ?: "")
        }
        val stampFile = File(targetDir, ".abi_stamp")
        val existingSos = targetDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }
        if (stampFile.isFile && !existingSos.isNullOrEmpty()) {
            val prevStamp = runCatching { stampFile.readText() }.getOrNull()
            if (prevStamp == stamp) {
                return existingSos.size
            }
        }

        existingSos?.forEach { it.delete() }
        val prefix = "lib/$abi/"
        var count = 0
        for (apk in collectApkPaths(ai)) {
            val f = File(apk)
            if (!f.exists() || !f.canRead()) continue
            try {
                ZipFile(f).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory || !entry.name.startsWith(prefix) || !entry.name.endsWith(".so")) {
                            continue
                        }
                        val baseName = entry.name.substringAfterLast('/')
                        if (baseName.isBlank() || baseName.contains("..")) continue
                        val outFile = File(targetDir, baseName)
                        zf.getInputStream(entry).use { input ->
                            outFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        count++
                    }
                }
            } catch (_: Throwable) {
            }
        }
        runCatching { stampFile.writeText(stamp) }
        return count
    }

    private fun collectApkPaths(ai: ApplicationInfo): List<String> {
        val paths = ArrayList<String>()
        ai.sourceDir?.let { paths.add(it) }
        ai.splitSourceDirs?.let { paths.addAll(it) }
        return paths
    }
}
