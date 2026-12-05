package com.kamispeed.container

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler

/**
 * Wraps Activity/Application base context so Binder IPC sees host opPackageName/attribution,
 * while guest code sees its own packageName. Also handles Android 13/14+ registerReceiver flags.
 */
class HostContextWrapper(
    base: Context,
    private val hostPackageName: String,
    private val guestPackageName: String,
) : ContextWrapper(base) {

    override fun getOpPackageName(): String = hostPackageName

    override fun getPackageName(): String = guestPackageName

    override fun getContentResolver(): ContentResolver =
        ContextPackage.getHostResolver() ?: super.getContentResolver()

    override fun getAttributionTag(): String? = null

    override fun createAttributionContext(attributionTag: String?): Context {
        val created = super.createAttributionContext(attributionTag)
        return HostContextWrapper(created, hostPackageName, guestPackageName)
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        FakeReceiver.recordReceiver(receiver, filter, this)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            super.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            super.registerReceiver(receiver, filter)
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? {
        FakeReceiver.recordReceiver(receiver, filter, this)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            super.registerReceiver(
                receiver, filter, broadcastPermission, scheduler, Context.RECEIVER_EXPORTED
            )
        } else {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }
    }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        flags: Int,
    ): Intent? {
        FakeReceiver.recordReceiver(receiver, filter, this)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            super.registerReceiver(receiver, filter, ensureExportFlag(flags))
        } else {
            super.registerReceiver(receiver, filter)
        }
    }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? {
        FakeReceiver.recordReceiver(receiver, filter, this)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler, ensureExportFlag(flags))
        } else {
            super.registerReceiver(receiver, filter, broadcastPermission, scheduler)
        }
    }

    private fun ensureExportFlag(flags: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return flags
        val hasExportFlag = (flags and Context.RECEIVER_EXPORTED) != 0 ||
            (flags and Context.RECEIVER_NOT_EXPORTED) != 0
        return if (hasExportFlag) flags else (flags or Context.RECEIVER_EXPORTED)
    }
}
