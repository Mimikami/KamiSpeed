package com.kamispeed.container

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Handler
import android.os.Message
import android.util.Log

/**
 * Hooks ActivityThread.mH and Instrumentation to restore StubActivity intents/ActivityInfo
 * into the real guest Activity, including Android 15/16 ClientTransaction.getTransactionItems().
 */
object ActivityThreadHook {

    private const val TAG = "Kami-ATHook"
    private const val LAUNCH_ACTIVITY = 100
    private const val NEW_INTENT = 112
    private const val EXECUTE_TRANSACTION = 159

    @Volatile
    var installed: Boolean = false
        private set

    fun install(): Boolean {
        if (installed) return true
        return try {
            val atClass = Class.forName("android.app.ActivityThread")
            val at = Reflect.callStatic(atClass, "currentActivityThread")
                ?: throw IllegalStateException("ActivityThread.currentActivityThread() == null")
            val mH = Reflect.get(at, "mH") as? Handler
                ?: throw IllegalStateException("ActivityThread.mH == null")

            val original = Reflect.get(mH, "mCallback") as? Handler.Callback
            Reflect.set(mH, "mCallback", Handler.Callback { msg -> onMessage(msg, original) })
            installInstrumentation(at)
            installed = true
            Log.i(TAG, "hook installed (api=${Build.VERSION.SDK_INT})")
            true
        } catch (t: Throwable) {
            Log.e(TAG, "install failed", t)
            Diag.fail("hook-activitythread", null, t)
            false
        }
    }

    private fun installInstrumentation(at: Any) {
        val current = Reflect.get(at, "mInstrumentation") as? Instrumentation ?: return
        if (current is ContainerInstrumentation) return
        Reflect.set(at, "mInstrumentation", ContainerInstrumentation(current))
        Log.i(TAG, "instrumentation replaced: ${current.javaClass.name}")
    }

    private fun onMessage(msg: Message, original: Handler.Callback?): Boolean {
        try {
            when (msg.what) {
                LAUNCH_ACTIVITY, NEW_INTENT -> patchRecord(msg.obj)
                EXECUTE_TRANSACTION -> patchTransaction(msg.obj)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "handle msg ${msg.what} failed: ${t.message}")
            Diag.fail("patch-message/${msg.what}", null, t)
        }
        return original?.handleMessage(msg) ?: false
    }

    private fun patchRecord(record: Any?) {
        if (record == null) return
        val rawIntent = Reflect.get(record, "intent") as? Intent ?: return
        val rec = StubRegistry.recordOf(rawIntent) ?: return
        val guestIntent = StubRegistry.toGuestIntent(rawIntent) ?: return
        Reflect.set(record, "intent", guestIntent)
        val info = rec.guest.activityInfo(rec.activityClass)
        if (info != null) {
            Reflect.set(record, "activityInfo", info)
            Log.i(TAG, "patched -> ${rec.guest.packageName}/${rec.activityClass}")
        } else {
            Diag.fail("resolve-activityinfo", rec.guest.packageName, "Missing ActivityInfo for ${rec.activityClass}")
        }
    }

    private fun patchTransaction(transaction: Any?) {
        if (transaction == null) return
        val items = LinkedHashSet<Any>()
        (Reflect.call(transaction, "getTransactionItems") as? List<*>)?.filterNotNullTo(items)
        (Reflect.get(transaction, "mTransactionItems") as? List<*>)?.filterNotNullTo(items)
        (Reflect.call(transaction, "getCallbacks") as? List<*>)?.filterNotNullTo(items)
        (Reflect.get(transaction, "mActivityCallbacks") as? List<*>)?.filterNotNullTo(items)

        for (item in items) {
            val name = item.javaClass.name
            when {
                name.endsWith("LaunchActivityItem") -> patchLaunchItem(item)
                name.endsWith("NewIntentItem") -> patchNewIntentItem(item)
                name.endsWith("RelaunchActivityItem") -> patchRelaunchItem(item)
            }
        }
    }

    private fun patchLaunchItem(item: Any) {
        val rawIntent = Reflect.get(item, "mIntent") as? Intent ?: return
        val rec = StubRegistry.recordOf(rawIntent) ?: return
        val guestIntent = StubRegistry.toGuestIntent(rawIntent) ?: return
        Reflect.set(item, "mIntent", guestIntent)
        val info = rec.guest.activityInfo(rec.activityClass)
        if (info != null) {
            if (!Reflect.set(item, "mInfo", info)) {
                Reflect.set(item, "mActivityInfo", info)
            }
            Log.i(TAG, "patched -> ${rec.guest.packageName}/${rec.activityClass}")
        } else {
            Diag.fail("resolve-activityinfo", rec.guest.packageName, "Missing ActivityInfo for ${rec.activityClass}")
        }
    }

    private fun patchNewIntentItem(item: Any) {
        @Suppress("UNCHECKED_CAST")
        val intents = Reflect.get(item, "mIntents") as? MutableList<Any?> ?: return
        for (i in intents.indices) {
            val raw = intents[i] as? Intent ?: continue
            val guest = StubRegistry.toGuestIntent(raw)
            if (guest != null) {
                intents[i] = guest
            }
        }
    }

    private fun patchRelaunchItem(item: Any) {
        val info = Reflect.get(item, "mActivityInfo") as? ActivityInfo ?: return
        if (!StubRegistry.isStubClassName(info.name)) return
        val rec = StubRegistry.byStubName(info.name) ?: return
        val guestInfo = rec.guest.activityInfo(rec.activityClass) ?: return
        Reflect.set(item, "mActivityInfo", guestInfo)
    }
}
