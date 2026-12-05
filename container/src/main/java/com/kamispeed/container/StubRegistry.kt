package com.kamispeed.container

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

object StubRegistry {

    private const val TAG = "Kami-StubRegistry"
    const val KEY_TOKEN = "_sm_token_"

    val stubClasses: Array<String> = Array(16) { i ->
        "com.kamispeed.container.StubActivity$i"
    }

    private val records = ConcurrentHashMap<Long, StubRecord>()
    private val counter = AtomicLong(0L)

    @Volatile
    private var hostPackage: String = "com.kamispeed.app"

    fun init(host: Context) {
        hostPackage = host.packageName
    }

    fun hostPackageName(): String = hostPackage

    fun isStubComponent(component: ComponentName?): Boolean {
        if (component == null) return false
        return component.packageName == hostPackage && stubClasses.contains(component.className)
    }

    fun isStubClassName(className: String?): Boolean =
        className != null && stubClasses.contains(className)

    fun byStubName(className: String?): StubRecord? {
        if (className == null) return null
        var best: StubRecord? = null
        for (r in records.values) {
            if (r.stub.className == className && (best == null || r.token > best.token)) {
                best = r
            }
        }
        return best
    }

    fun toStubIntent(guest: GuestApp, target: Intent): Intent? {
        val activityClass = target.component?.className
            ?: guest.queryActivity(target)
            ?: run {
                Log.w(TAG, "cannot resolve activity of $target")
                return null
            }

        val token = counter.incrementAndGet()
        val info = guest.activityInfo(activityClass)
        val launchMode = info?.launchMode ?: ActivityInfo.LAUNCH_MULTIPLE
        val idx = if (launchMode == ActivityInfo.LAUNCH_MULTIPLE) {
            (token % stubClasses.size).toInt()
        } else {
            activityClass.hashCode().mod(stubClasses.size)
        }

        val stub = ComponentName(hostPackage, stubClasses[idx])
        val stubIntent = Intent(target).apply {
            component = stub
            putExtra(KEY_TOKEN, token)
            if (launchMode == ActivityInfo.LAUNCH_SINGLE_TOP) {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            } else if (
                launchMode == ActivityInfo.LAUNCH_SINGLE_TASK ||
                launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE
            ) {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        records[token] = StubRecord(
            token = token,
            guest = guest,
            stub = stub,
            targetIntent = Intent(target),
            activityClass = activityClass,
            isLauncherActivity = activityClass == guest.launcherActivity,
            started = false,
        )
        Log.i(TAG, "alloc token=$token stub=${stub.className} -> ${guest.packageName}/$activityClass (mode=$launchMode)")
        return stubIntent
    }

    fun byToken(token: Long): StubRecord? = records[token]

    fun recordOf(stubIntent: Intent?): StubRecord? {
        if (stubIntent == null) return null
        val token = stubIntent.getLongExtra(KEY_TOKEN, -1L)
        return if (token > 0L) records[token] else null
    }

    fun toGuestIntent(stubIntent: Intent?): Intent? {
        if (stubIntent == null) return null
        val token = stubIntent.getLongExtra(KEY_TOKEN, -1L)
        if (token <= 0L) return null
        val rec = records[token] ?: return null
        return Intent(rec.targetIntent).apply {
            putExtra(KEY_TOKEN, token)
            if (!rec.isLauncherActivity) {
                if (action == Intent.ACTION_MAIN) {
                    action = null
                }
                removeCategory(Intent.CATEGORY_LAUNCHER)
            }
        }
    }

    fun markStarted(token: Long) {
        records[token]?.started = true
    }

    fun release(token: Long) {
        records.remove(token)
    }
}
