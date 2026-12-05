package com.kamispeed.app.data

import android.content.Context
import android.os.Build
import android.os.Process
import com.kamispeed.app.BuildConfig
import com.kamispeed.container.GuestClient
import com.kamispeed.container.GuestDiagnosticsSnapshot
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HostDeviceReport(
    val appVersion: String,
    val androidVersion: String,
    val apiLevel: Int,
    val manufacturerModel: String,
    val supportedAbis: String,
    val is64BitProcess: Boolean,
    val permissions: PermissionStatus,
    val guestConnected: Boolean,
    val guest: GuestDiagnosticsSnapshot,
)

object DiagnosticsCollector {

    fun collect(context: Context): HostDeviceReport = HostDeviceReport(
        appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        androidVersion = Build.VERSION.RELEASE ?: "?",
        apiLevel = Build.VERSION.SDK_INT,
        manufacturerModel = "${Build.MANUFACTURER} ${Build.MODEL}",
        supportedAbis = Build.SUPPORTED_ABIS.joinToString(", "),
        is64BitProcess = Process.is64Bit(),
        permissions = PermissionChecker.check(context),
        guestConnected = GuestClient.connected.value,
        guest = GuestClient.diagnostics.value,
    )

    fun formatShareableText(report: HostDeviceReport): String = buildString {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        appendLine("=== KamiSpeed Diagnostic Report ===")
        appendLine("Generated: ${df.format(Date())}")
        appendLine("App: ${report.appVersion}")
        appendLine("Device: ${report.manufacturerModel}")
        appendLine("Android: ${report.androidVersion} (API ${report.apiLevel})")
        appendLine("ABIs: ${report.supportedAbis} | 64-bit=${report.is64BitProcess}")
        appendLine("Permissions: overlay=${report.permissions.overlayGranted}, notif=${report.permissions.notificationGranted}, battery=${report.permissions.batteryOptimizationIgnored}")
        appendLine()
        appendLine("--- Guest Process (:guest) ---")
        appendLine("Connected: ${report.guestConnected} | Ready: ${report.guest.processReady}")
        appendLine("Active Package: ${report.guest.activePackage ?: "none"}")
        appendLine("HiddenApiBypass: ${report.guest.hiddenApiBypassed}")
        appendLine("ActivityThreadHook: ${report.guest.activityThreadHooked}")
        appendLine("AM Proxy: ${report.guest.amProxyInstalled} | PM Proxy: ${report.guest.pmProxyInstalled}")
        appendLine("ByteHook Engine: ${report.guest.speedEngineReady} (mode=${report.guest.engineMode}, slots=${report.guest.hookedSlots})")
        if (report.guest.hookedModules.isNotBlank()) {
            appendLine("Hooked Modules: ${report.guest.hookedModules}")
        }
        if (!report.guest.lastError.isNullOrBlank()) {
            appendLine()
            appendLine("--- Last Error (${report.guest.lastErrorStage}) ---")
            appendLine(report.guest.lastError)
        }
        if (report.guest.events.isNotEmpty()) {
            appendLine()
            appendLine("--- Recent Events (${report.guest.events.size}) ---")
            report.guest.events.takeLast(30).forEach { ev ->
                appendLine("[${ev.level}][${ev.stage}] ${ev.pkg ?: "-"}: ${ev.message}")
            }
        }
    }
}
