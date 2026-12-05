package com.kamispeed.container

import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Exempts hidden Android framework APIs for Android 9–16 (API 28–36) using LSPosed HiddenApiBypass.
 */
object HiddenApi {
    private const val TAG = "Kami-HiddenApi"

    @Volatile
    var applied: Boolean = false
        private set

    fun bypass(): Boolean {
        if (applied) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            applied = true
            return true
        }
        return try {
            val ok = HiddenApiBypass.addHiddenApiExemptions("")
            applied = ok
            Log.i(TAG, "HiddenApiBypass applied=$ok (api=${Build.VERSION.SDK_INT})")
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "HiddenApiBypass failed: ${t.message}")
            Diag.noteReflect("HiddenApiBypass.addHiddenApiExemptions", t)
            false
        }
    }
}
