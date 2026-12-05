package com.kamispeed.container

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.kamispeed.speedhack.EngineMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

data class GuestFocusEvent(
    val packageName: String,
    val displayId: Int,
    val hasFocus: Boolean,
)

data class GuestStatsState(
    val packageName: String = "",
    val hookedSlots: Int = 0,
    val fps: Float = 0f,
    val virtOffsetMs: Long = 0L,
)

data class GuestErrorEvent(
    val stage: String,
    val packageName: String,
    val detail: String,
)

/**
 * Host-process client for communicating with :guest GuestBridgeService over AIDL.
 */
object GuestClient {

    private const val TAG = "Kami-GuestClient"
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var appContext: Context? = null
    @Volatile private var bridge: IGuestBridge? = null
    @Volatile private var pendingConnect: CompletableDeferred<IGuestBridge?>? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _activePackage = MutableStateFlow<String?>(null)
    val activePackage: StateFlow<String?> = _activePackage.asStateFlow()

    private val _focusState = MutableStateFlow<GuestFocusEvent?>(null)
    val focusState: StateFlow<GuestFocusEvent?> = _focusState.asStateFlow()

    private val _stats = MutableStateFlow(GuestStatsState())
    val stats: StateFlow<GuestStatsState> = _stats.asStateFlow()

    private val _diagnostics = MutableStateFlow(GuestDiagnosticsSnapshot())
    val diagnostics: StateFlow<GuestDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    private val _errors = MutableSharedFlow<GuestErrorEvent>(extraBufferCapacity = 8)
    val errors: SharedFlow<GuestErrorEvent> = _errors.asSharedFlow()

    private val _volumeEvents = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val volumeEvents: SharedFlow<Int> = _volumeEvents.asSharedFlow()

    private var desiredVolumeKeyEnabled = false

    private val callback = object : IGuestCallback.Stub() {
        override fun onGuestFocusChanged(packageName: String, displayId: Int, hasFocus: Boolean) {
            _focusState.value = GuestFocusEvent(packageName, displayId, hasFocus)
            if (packageName.isNotEmpty()) {
                _activePackage.value = packageName
            }
        }

        override fun onGuestStats(packageName: String, hookedSlots: Int, fps: Float, virtOffsetMs: Long) {
            _stats.value = GuestStatsState(packageName, hookedSlots, fps, virtOffsetMs)
        }

        override fun onGuestError(stage: String, packageName: String, detail: String) {
            _errors.tryEmit(GuestErrorEvent(stage, packageName, detail))
        }

        override fun onVolumeKeyAction(action: Int) {
            _volumeEvents.tryEmit(action)
        }

        override fun onGuestStopped(packageName: String) {
            _activePackage.value = null
            _focusState.value = null
            _stats.value = GuestStatsState()
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val b = IGuestBridge.Stub.asInterface(service)
            bridge = b
            _connected.value = true
            try {
                b.registerCallback(callback)
                b.setVolumeKeyEnabled(desiredVolumeKeyEnabled)
                _activePackage.value = b.activePackage
                refreshDiagnosticsInternal(b)
            } catch (t: Throwable) {
                Log.w(TAG, "onServiceConnected init failed: ${t.message}")
            }
            pendingConnect?.complete(b)
            pendingConnect = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bridge = null
            _connected.value = false
            _focusState.value = null
            _activePackage.value = null
            _stats.value = GuestStatsState()
            pendingConnect?.complete(null)
            pendingConnect = null
        }
    }

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        bind()
    }

    fun bind() {
        val ctx = appContext ?: return
        if (bridge != null) return
        val intent = Intent(ctx, GuestBridgeService::class.java)
        try {
            ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (t: Throwable) {
            Log.e(TAG, "bindService failed", t)
        }
    }

    suspend fun ensureConnected(timeoutMs: Long = 3000L): IGuestBridge? {
        bridge?.let { return it }
        val def = CompletableDeferred<IGuestBridge?>()
        pendingConnect = def
        bind()
        return withTimeoutOrNull(timeoutMs) { def.await() }
    }

    suspend fun launchGuest(
        packageName: String,
        preferredActivity: String?,
        scale: Double,
        enabled: Boolean,
        paused: Boolean,
        engineMode: EngineMode,
        scaleIo: Boolean,
        spoofEnabled: Boolean,
    ): Boolean {
        val b = ensureConnected() ?: return false
        return try {
            val ok = b.launchGuest(
                packageName,
                preferredActivity,
                scale,
                enabled,
                paused,
                engineMode.code,
                scaleIo,
                spoofEnabled,
            )
            if (ok) {
                _activePackage.value = packageName
                refreshDiagnosticsInternal(b)
            }
            ok
        } catch (t: Throwable) {
            Log.e(TAG, "launchGuest IPC failed", t)
            _errors.tryEmit(GuestErrorEvent("ipc-launch", packageName, Diag.describe(t)))
            false
        }
    }

    fun updateSpeed(scale: Double, enabled: Boolean, paused: Boolean) {
        val b = bridge ?: return
        try {
            b.updateSpeed(scale, enabled, paused)
        } catch (_: Throwable) {
        }
    }

    fun updateRuntimeConfig(engineMode: EngineMode, scaleIo: Boolean, spoofEnabled: Boolean) {
        val b = bridge ?: return
        try {
            b.updateRuntimeConfig(engineMode.code, scaleIo, spoofEnabled)
        } catch (_: Throwable) {
        }
    }

    fun setVolumeKeyEnabled(enabled: Boolean) {
        desiredVolumeKeyEnabled = enabled
        val b = bridge ?: return
        try {
            b.setVolumeKeyEnabled(enabled)
        } catch (_: Throwable) {
        }
    }

    fun refreshDiagnostics() {
        val b = bridge ?: return
        refreshDiagnosticsInternal(b)
    }

    fun stopGuest() {
        val b = bridge
        _activePackage.value = null
        _focusState.value = null
        _stats.value = GuestStatsState()
        if (b != null) {
            try {
                b.stopGuestProcess()
            } catch (_: Throwable) {
            }
        }
        bridge = null
        _connected.value = false
    }

    private fun refreshDiagnosticsInternal(b: IGuestBridge) {
        try {
            val raw = b.diagnosticsJson
            if (!raw.isNullOrEmpty()) {
                _diagnostics.value = json.decodeFromString(GuestDiagnosticsSnapshot.serializer(), raw)
            }
        } catch (_: Throwable) {
        }
    }
}
