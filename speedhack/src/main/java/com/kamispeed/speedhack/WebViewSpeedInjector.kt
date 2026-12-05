package com.kamispeed.speedhack

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

/**
 * Injects a continuous virtual-time JS shim into in-app WebViews when EngineMode.NATIVE_JAVA_H5 is active.
 */
object WebViewSpeedInjector {

    private val mainHandler = Handler(Looper.getMainLooper())

    private const val JS_BOOTSTRAP = """
        (function() {
          if (window.__kamispeed && window.__kamispeed.installed) return;
          var origPerfNow = performance.now.bind(performance);
          var origDateNow = Date.now.bind(Date);
          var origRAF = window.requestAnimationFrame ? window.requestAnimationFrame.bind(window) : null;
          var origSetTimeout = window.setTimeout.bind(window);
          var origSetInterval = window.setInterval.bind(window);

          var state = {
            installed: true,
            scale: 1.0,
            enabled: false,
            paused: false,
            anchorRealPerf: origPerfNow(),
            anchorVirtPerf: origPerfNow(),
            anchorRealDate: origDateNow(),
            anchorVirtDate: origDateNow(),
            eff: function() {
              if (this.paused) return 0.0;
              return this.enabled ? this.scale : 1.0;
            },
            reanchor: function() {
              var rp = origPerfNow();
              var rd = origDateNow();
              var e = this.eff();
              this.anchorVirtPerf = this.anchorVirtPerf + (rp - this.anchorRealPerf) * e;
              this.anchorRealPerf = rp;
              this.anchorVirtDate = this.anchorVirtDate + (rd - this.anchorRealDate) * e;
              this.anchorRealDate = rd;
            },
            set: function(scale, enabled, paused) {
              this.reanchor();
              this.scale = Math.max(0.1, Math.min(50.0, Number(scale) || 1.0));
              this.enabled = !!enabled;
              this.paused = !!paused;
              this.reanchor();
            },
            virtPerf: function() {
              var rp = origPerfNow();
              return this.anchorVirtPerf + (rp - this.anchorRealPerf) * this.eff();
            },
            virtDate: function() {
              var rd = origDateNow();
              return Math.floor(this.anchorVirtDate + (rd - this.anchorRealDate) * this.eff());
            }
          };

          performance.now = function() { return state.virtPerf(); };
          Date.now = function() { return state.virtDate(); };
          if (origRAF) {
            window.requestAnimationFrame = function(cb) {
              return origRAF(function() {
                cb(state.virtPerf());
              });
            };
          }
          window.setTimeout = function(fn, delay) {
            var args = Array.prototype.slice.call(arguments, 2);
            var d = Number(delay) || 0;
            var e = state.eff();
            var scaled = (e > 0.01 && d > 0) ? Math.max(1, Math.round(d / e)) : d;
            return origSetTimeout.apply(window, [fn, scaled].concat(args));
          };
          window.setInterval = function(fn, delay) {
            var args = Array.prototype.slice.call(arguments, 2);
            var d = Number(delay) || 0;
            var e = state.eff();
            var scaled = (e > 0.01 && d > 0) ? Math.max(1, Math.round(d / e)) : d;
            return origSetInterval.apply(window, [fn, scaled].concat(args));
          };
          window.__kamispeed = state;
        })();
    """

    fun attachAndSync(activity: Activity, scale: Double, enabled: Boolean, paused: Boolean) {
        mainHandler.post {
            val root = activity.window?.decorView ?: return@post
            val views = ArrayList<WebView>()
            collectWebViews(root, views)
            if (views.isEmpty()) return@post
            val updateJs = "$JS_BOOTSTRAP\nwindow.__kamispeed.set($scale, $enabled, $paused);"
            for (wv in views) {
                try {
                    wv.evaluateJavascript(updateJs, null)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun collectWebViews(view: View, out: MutableList<WebView>) {
        if (view is WebView) {
            out.add(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectWebViews(view.getChildAt(i), out)
            }
        }
    }
}
