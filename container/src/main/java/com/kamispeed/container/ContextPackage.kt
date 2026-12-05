package com.kamispeed.container

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.lang.reflect.Modifier
import java.util.Locale

object ContextPackage {

    private const val TAG = "Kami-ContextPkg"

    @Volatile private var hostPackage: String? = null
    @Volatile private var hostContext: Context? = null
    @Volatile private var guestPackage: String? = null

    fun init(context: Context) {
        hostContext = context.applicationContext
        hostPackage = context.packageName
    }

    fun getHostResolver(): ContentResolver? = hostContext?.contentResolver

    fun wrapActivity(activity: Activity) {
        val host = hostPackage ?: return
        val base = activity.baseContext ?: return
        if (base is HostContextWrapper) return

        val guest = guestPackageOf(activity, base)
        scrub(guest, base)
        forcePackageFields(base, host, 0)
        scheduleLoadedApkRename(base)
        if (Reflect.set(activity, "mBase", HostContextWrapper(base, host, guest))) {
            Log.i(TAG, "wrapped activity ${activity.javaClass.simpleName} -> guest=$guest")
        }
    }

    fun wrapApplication(application: Application?) {
        val host = hostPackage ?: return
        val app = application ?: return
        val base = app.baseContext ?: return
        if (base is HostContextWrapper) return

        try {
            val guest = base.packageName
            scrub(guest, base)
            forcePackageFields(base, host, 0)
            pointLoadedApkToHost(base)
            Reflect.set(app, "mBase", HostContextWrapper(base, host, guest))
        } catch (t: Throwable) {
            Log.w(TAG, "wrapApplication failed: ${t.message}")
        }
    }

    fun scrubAttributionSource(attrSource: Any?) {
        val host = hostPackage ?: return
        if (attrSource == null) return
        val state = Reflect.get(attrSource, "mAttributionSourceState") ?: return
        val pkg = Reflect.get(state, "packageName") as? String
        if (pkg != null && GuestAppManager.isGuestPackage(pkg)) {
            Reflect.set(state, "packageName", host)
        }
        val next = Reflect.get(attrSource, "mNext")
        if (next != null) {
            scrubAttributionSource(next)
        }
    }

    fun applyGuestTaskDescription(activity: Activity) {
        try {
            val host = hostContext ?: return
            val ai = activity.applicationInfo ?: return
            val guestPkg = ai.packageName
            if (guestPkg.isNullOrEmpty() || guestPkg == hostPackage) return

            val pm = host.packageManager
            val label = ai.loadLabel(pm).toString()
            val iconBmp = drawableToBitmap(ai.loadIcon(pm))

            val td = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, iconBmp)
            } else {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, iconBmp)
            }
            activity.setTaskDescription(td)
        } catch (t: Throwable) {
            Log.w(TAG, "applyGuestTaskDescription failed: ${t.message}")
        }
    }

    private fun drawableToBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null) return drawable.bitmap
        val w = drawable.intrinsicWidth.coerceAtLeast(1)
        val h = drawable.intrinsicHeight.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp
    }

    private fun scrub(guestPkg: String?, target: Any?, depth: Int = 0) {
        val host = hostPackage ?: return
        if (guestPkg.isNullOrEmpty() || target == null || guestPkg == host || depth > 3) return

        var c: Class<*>? = target.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type == String::class.java) {
                    try {
                        f.isAccessible = true
                        if (f.get(target) == guestPkg) {
                            f.set(target, host)
                        }
                    } catch (_: Throwable) {
                    }
                } else {
                    val tn = f.type.name
                    if (tn.contains("Params") || tn.contains("Attribution")) {
                        val v = try {
                            f.isAccessible = true
                            f.get(target)
                        } catch (_: Throwable) {
                            null
                        }
                        if (v != null) scrub(guestPkg, v, depth + 1)
                    }
                }
            }
            c = c.superclass
        }
    }

    private fun forcePackageFields(target: Any, host: String, depth: Int) {
        if (depth > 4) return
        var c: Class<*>? = target.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type == String::class.java) {
                    if (!f.name.lowercase(Locale.ROOT).contains("ackage")) continue
                    try {
                        f.isAccessible = true
                        if (f.get(target) != host) {
                            f.set(target, host)
                        }
                    } catch (_: Throwable) {
                    }
                } else {
                    val tn = f.type.name
                    if (tn.contains("Attribution") || tn.contains("Params")) {
                        val v = try {
                            f.isAccessible = true
                            f.get(target)
                        } catch (_: Throwable) {
                            null
                        }
                        if (v != null) forcePackageFields(v, host, depth + 1)
                    }
                }
            }
            c = c.superclass
        }
    }

    private fun guestPackageOf(activity: Activity, base: Context): String {
        val fromInfo = try {
            (Reflect.get(activity, "mActivityInfo") as? ActivityInfo)?.packageName
        } catch (_: Throwable) {
            null
        }
        if (!fromInfo.isNullOrEmpty() && fromInfo != hostPackage) {
            guestPackage = fromInfo
            return fromInfo
        }
        guestPackage?.let { return it }
        return try {
            base.packageName
        } catch (_: Throwable) {
            hostPackage ?: "android"
        }
    }

    fun pointLoadedApkToHost(context: Context) {
        val host = hostPackage ?: return
        val apk = Reflect.get(context, "mPackageInfo") ?: return
        if (Reflect.get(apk, "mPackageName") != host) {
            Reflect.set(apk, "mPackageName", host)
        }
    }

    private fun scheduleLoadedApkRename(context: Context) {
        Handler(Looper.getMainLooper()).post {
            pointLoadedApkToHost(context)
        }
    }
}
