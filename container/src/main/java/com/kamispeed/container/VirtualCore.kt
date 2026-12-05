package com.kamispeed.container

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.webkit.WebView
import com.kamispeed.speedhack.EngineMode
import com.kamispeed.speedhack.Speed

/**
 * Container core running inside the :guest process.
 */
object VirtualCore {

    private const val TAG = "Kami-VirtualCore"

    @Volatile
    private var hostContext: Context? = null

    @Volatile
    var amProxyInstalled: Boolean = false
        private set

    @Volatile
    var pmProxyInstalled: Boolean = false
        private set

    @Volatile
    var activityThreadHooked: Boolean = false
        private set

    @Volatile
    var activePackage: String? = null
        private set

    fun getHost(): Context =
        hostContext ?: throw IllegalStateException("VirtualCore.attach() not called")

    fun attach(context: Context) {
        if (hostContext != null) return
        val app = context.applicationContext
        hostContext = app

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WebView.setDataDirectorySuffix("guest")
            } catch (_: Throwable) {
            }
        }

        HiddenApi.bypass()
        StubRegistry.init(app)
        GuestAppManager.init(app)
        ContextPackage.init(app)

        activityThreadHooked = ActivityThreadHook.install()
        amProxyInstalled = AmProxy.install()
        pmProxyInstalled = PackageManagerProxy.install(app.packageName)
        val sysProxies = SystemServiceProxy.install()
        Speed.init(EngineMode.NATIVE)

        Log.i(
            TAG,
            "attached (:guest): hiddenApi=${HiddenApi.applied} mH=$activityThreadHooked " +
                "am=$amProxyInstalled pm=$pmProxyInstalled sysProxies=$sysProxies speed=${Speed.ready}"
        )
        Diag.info(
            "attach",
            null,
            "hiddenApi=${HiddenApi.applied} mH=$activityThreadHooked am=$amProxyInstalled pm=$pmProxyInstalled speed=${Speed.ready}"
        )
    }

    fun launch(
        packageName: String,
        preferredActivity: String?,
        speed: Double,
        enableSpeed: Boolean,
        paused: Boolean,
        engineMode: EngineMode,
        scaleIo: Boolean,
        spoofEnabled: Boolean,
    ): Boolean {
        Diag.clear()
        val host = getHost()
        PackageManagerProxy.spoofEnabled = spoofEnabled

        val intent = LaunchTargets.resolveStartIntent(host, packageName, preferredActivity)
        if (intent == null) {
            Diag.fail("resolve-intent", packageName, "No launchable Activity found")
            return false
        }

        val guest = GuestAppManager.getOrCreate(host, packageName)
        if (guest == null) {
            if (Diag.lastError == null) {
                Diag.fail("create-guest", packageName, "GuestAppManager.getOrCreate returned null")
            }
            return false
        }

        val stub = StubRegistry.toStubIntent(guest, intent)
        if (stub == null) {
            Diag.fail("alloc-stub", packageName, "Failed to allocate stub for $intent")
            return false
        }
        stub.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            Speed.apply(
                scaleValue = speed,
                on = enableSpeed,
                isPaused = paused,
                mode = engineMode,
                scaleIo = scaleIo,
            )
            activePackage = packageName
            host.startActivity(stub)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "startActivity failed", t)
            Diag.fail("start-activity", packageName, t)
            false
        }
    }

    fun diagnosticsJson(): String = Diag.snapshotJson(
        processReady = hostContext != null,
        hiddenApi = HiddenApi.applied,
        atHooked = activityThreadHooked,
        amProxy = amProxyInstalled,
        pmProxy = pmProxyInstalled,
        speedReady = Speed.ready,
        engineMode = Speed.engineMode.code,
        hookedSlots = Speed.hookedSlotCount,
        hookedModules = Speed.hookedModulesSummary,
        activePackage = activePackage,
    )
}
