package com.kamispeed.container

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.ArrayDeque

@Serializable
data class DiagEvent(
    val timestampMs: Long,
    val level: String,
    val stage: String,
    val pkg: String?,
    val message: String,
)

@Serializable
data class GuestDiagnosticsSnapshot(
    val processReady: Boolean = false,
    val hiddenApiBypassed: Boolean = false,
    val activityThreadHooked: Boolean = false,
    val amProxyInstalled: Boolean = false,
    val pmProxyInstalled: Boolean = false,
    val speedEngineReady: Boolean = false,
    val engineMode: Int = 0,
    val hookedSlots: Int = 0,
    val hookedModules: String = "",
    val activePackage: String? = null,
    val lastError: String? = null,
    val lastErrorStage: String? = null,
    val events: List<DiagEvent> = emptyList(),
)

/**
 * Structured ring-buffer diagnostics for container & speedhack hooks.
 */
object Diag {

    private const val MAX_EVENTS = 100
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val events = ArrayDeque<DiagEvent>(MAX_EVENTS)

    @Volatile var lastError: String? = null
        private set
    @Volatile var lastStage: String? = null
        private set
    @Volatile var lastPackage: String? = null
        private set
    @Volatile var lastReflectError: String? = null
        private set

    fun clear() {
        lastError = null
        lastStage = null
        lastPackage = null
        lastReflectError = null
    }

    fun info(stage: String, pkg: String?, message: String) {
        record("INFO", stage, pkg, message)
    }

    fun warn(stage: String, pkg: String?, message: String) {
        record("WARN", stage, pkg, message)
    }

    fun noteReflect(target: String, t: Throwable) {
        val msg = "$target -> ${t.javaClass.simpleName}: ${t.message}"
        lastReflectError = msg
        record("WARN", "reflect", null, msg)
    }

    fun fail(stage: String, packageName: String?, t: Throwable) {
        lastStage = stage
        lastPackage = packageName
        val detail = "[${stage}] ${packageName ?: "-"}\n${describe(t)}"
        lastError = detail
        record("ERROR", stage, packageName, detail)
    }

    fun fail(stage: String, packageName: String?, message: String) {
        lastStage = stage
        lastPackage = packageName
        val detail = "[${stage}] ${packageName ?: "-"}\n$message"
        lastError = detail
        record("ERROR", stage, packageName, detail)
    }

    fun report(): String {
        val err = lastError ?: return "No recorded error"
        val refl = lastReflectError
        return if (refl.isNullOrEmpty()) err else "$err\n--- Suppressed reflection error ---\n$refl"
    }

    fun snapshotJson(
        processReady: Boolean,
        hiddenApi: Boolean,
        atHooked: Boolean,
        amProxy: Boolean,
        pmProxy: Boolean,
        speedReady: Boolean,
        engineMode: Int,
        hookedSlots: Int,
        hookedModules: String,
        activePackage: String?,
    ): String {
        val copy = synchronized(events) { events.toList() }
        val snap = GuestDiagnosticsSnapshot(
            processReady = processReady,
            hiddenApiBypassed = hiddenApi,
            activityThreadHooked = atHooked,
            amProxyInstalled = amProxy,
            pmProxyInstalled = pmProxy,
            speedEngineReady = speedReady,
            engineMode = engineMode,
            hookedSlots = hookedSlots,
            hookedModules = hookedModules,
            activePackage = activePackage,
            lastError = lastError,
            lastErrorStage = lastStage,
            events = copy,
        )
        return json.encodeToString(snap)
    }

    private fun record(level: String, stage: String, pkg: String?, msg: String) {
        synchronized(events) {
            if (events.size >= MAX_EVENTS) {
                events.removeFirst()
            }
            events.addLast(
                DiagEvent(
                    timestampMs = System.currentTimeMillis(),
                    level = level,
                    stage = stage,
                    pkg = pkg,
                    message = msg.take(600),
                )
            )
        }
    }

    fun describe(t: Throwable): String = buildString {
        append(t.javaClass.name).append(": ").append(t.message).append('\n')
        t.stackTrace.take(12).forEach { append("    at ").append(it).append('\n') }
        var cause = t.cause
        var depth = 0
        while (cause != null && depth < 3 && cause !== t) {
            append("Caused by: ").append(cause.javaClass.name).append(": ").append(cause.message).append('\n')
            cause.stackTrace.take(6).forEach { append("    at ").append(it).append('\n') }
            cause = cause.cause
            depth++
        }
    }
}
