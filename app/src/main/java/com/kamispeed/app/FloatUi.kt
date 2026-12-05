package com.kamispeed.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import com.kamispeed.app.data.AppSettings
import com.kamispeed.app.data.SpeedSliderMapping
import com.kamispeed.app.databinding.PanelSpeedBinding
import com.kamispeed.container.GuestFocusEvent
import com.kamispeed.container.GuestStatsState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Event-driven in-game floating UI:
 *   - Shows ONLY when enabled && guestFocused && !hostForeground.
 *   - Attaches to the exact Display where the guest Activity lives (MuMu / multi-display / foldables).
 *   - Supports compact 2-row panel (0.1x-50x segmented slider, 0x pause, preset chips, mini HUD, lock)
 *     and auto-fading edge-snapped ball with percentage Y memory.
 */
object FloatUi {

    var enabled: Boolean = true
        private set

    private var collapsed = false
    private var hostForeground = false
    private var guestWindowFocused = false
    private var currentGuestPackage: String? = null
    private var currentDisplayId: Int = 0
    private var pendingAnchor = false

    @Volatile
    private var gameDisplayContext: Context? = null

    private var appContext: Context? = null
    private var panel: FloatPanel? = null
    private var ball: FloatBall? = null
    private var currentSettings: AppSettings = AppSettings()
    private var currentStats: GuestStatsState = GuestStatsState()

    private fun statePrefs() =
        appContext?.getSharedPreferences("kamispeed_float_pos_v2", Context.MODE_PRIVATE)

    fun attach(context: Context) {
        val app = context.applicationContext
        appContext = app
        collapsed = statePrefs()?.getBoolean("collapsed", false) ?: false
        if (panel == null) panel = FloatPanel(app)
        if (ball == null) ball = FloatBall(app)
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        refresh()
    }

    fun setHostForeground(foreground: Boolean) {
        hostForeground = foreground
        refresh()
    }

    fun applySettings(settings: AppSettings) {
        currentSettings = settings
        panel?.applySettings(settings)
        ball?.applySettings(settings)
    }

    fun collapseToBall() {
        collapsed = true
        statePrefs()?.edit()?.putBoolean("collapsed", true)?.apply()
        refresh()
    }

    fun expandToPanel() {
        collapsed = false
        statePrefs()?.edit()?.putBoolean("collapsed", false)?.apply()
        pendingAnchor = true
        refresh()
    }

    fun onGuestFocusChanged(event: GuestFocusEvent?) {
        if (event == null) {
            guestWindowFocused = false
            refresh()
            return
        }
        guestWindowFocused = event.hasFocus
        if (event.hasFocus) {
            if (event.packageName.isNotEmpty()) {
                currentGuestPackage = event.packageName
            }
            if (event.displayId != currentDisplayId || gameDisplayContext == null) {
                currentDisplayId = event.displayId
                resolveDisplayContext(event.displayId)
            }
        }
        refresh()
    }

    fun syncSpeed(snap: RuntimeSpeedSnapshot) {
        panel?.sync(snap)
        ball?.sync(snap)
    }

    fun updateStats(stats: GuestStatsState) {
        currentStats = stats
        panel?.updateStats(stats)
    }

    fun flashBadge(text: String) {
        ball?.flashBadge(text)
    }

    fun destroy() {
        panel?.hide()
        ball?.hide()
        panel = null
        ball = null
    }

    private fun resolveDisplayContext(displayId: Int) {
        val ctx = appContext ?: return
        try {
            val dm = ctx.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(displayId) ?: dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            if (display != null) {
                gameDisplayContext = ctx.createDisplayContext(display)
            }
        } catch (_: Throwable) {
        }
    }

    private fun refresh() {
        val show = enabled && guestWindowFocused && !hostForeground
        val ctx = if (show) gameDisplayContext else null
        if (show && !collapsed && pendingAnchor) {
            val anchor = ball?.anchorForPanel(currentGuestPackage)
            if (anchor != null || currentGuestPackage != null) {
                pendingAnchor = false
                anchor?.let { (ax, ay) -> panel?.setAnchor(ax, ay) }
            }
        }
        panel?.let {
            if (show && !collapsed) {
                it.showOn(ctx)
                it.applySettings(currentSettings)
                it.sync(SpeedState.state.value)
                it.updateStats(currentStats)
            } else {
                it.hide()
            }
        }
        ball?.let {
            if (show && collapsed) {
                it.showOn(ctx, currentGuestPackage)
                it.applySettings(currentSettings)
                it.sync(SpeedState.state.value)
            } else {
                it.hide()
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/*  Compact 2-Row Floating Panel                                      */
/* ------------------------------------------------------------------ */

@SuppressLint("ClickableViewAccessibility", "InflateParams")
class FloatPanel(private val context: Context) {

    private val themed = ContextThemeWrapper(context, R.style.Theme_KamiSpeed)
    private var wm: WindowManager? = null
    private var binding: PanelSpeedBinding? = null
    private var params: WindowManager.LayoutParams? = null

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0

    private var anchorX: Int? = null
    private var anchorY: Int? = null
    private var locked = false
    private var settings: AppSettings = AppSettings()

    private fun posPrefs() =
        context.getSharedPreferences("kamispeed_float_pos_v2", Context.MODE_PRIVATE)

    private fun loadPanelPct(): Pair<Float, Float>? {
        val p = posPrefs()
        val xPct = p.getFloat("panel_xPct", -1f)
        val yPct = p.getFloat("panel_yPct", -1f)
        return if (xPct < 0f || yPct < 0f) null else Pair(xPct.coerceIn(0f, 1f), yPct.coerceIn(0f, 1f))
    }

    private fun savePanelPos(x: Int, y: Int, viewW: Int, viewH: Int, sw: Int, sh: Int) {
        val maxX = (sw - viewW).coerceAtLeast(1)
        val maxY = (sh - viewH).coerceAtLeast(1)
        val xPct = (x.toFloat() / maxX.toFloat()).coerceIn(0f, 1f)
        val yPct = (y.toFloat() / maxY.toFloat()).coerceIn(0f, 1f)
        posPrefs().edit()
            .putFloat("panel_xPct", xPct)
            .putFloat("panel_yPct", yPct)
            .apply()
    }

    fun showOn(displayContext: Context?) {
        val target = displayContext ?: context
        val newWm = target.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (binding != null && wm === newWm) return
        if (binding != null) hide()

        val b = PanelSpeedBinding.inflate(LayoutInflater.from(themed))
        val (sw, sh) = screenSize(newWm, target)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = anchorX ?: 24
            y = anchorY ?: (sh / 3)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        b.sbPanel.max = SpeedSliderMapping.PROGRESS_MAX
        b.sbPanel.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || locked) return
                SpeedState.setSpeed(SpeedSliderMapping.progressToSpeed(progress))
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        b.swPanel.setOnCheckedChangeListener { _, checked ->
            if (!locked && SpeedState.enabled != checked) {
                SpeedState.setEnabled(checked)
            }
        }
        b.btnPause.setOnClickListener {
            if (!locked) SpeedState.togglePaused()
        }
        b.btnMinus.setOnClickListener {
            if (!locked) SpeedState.stepSpeed(-settings.fineStep)
        }
        b.btnPlus.setOnClickListener {
            if (!locked) SpeedState.stepSpeed(settings.fineStep)
        }
        b.btnLock.setOnClickListener {
            setLocked(!locked, b)
        }
        b.btnPanelHome.setOnClickListener {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }
        b.btnPanelClose.setOnClickListener { FloatUi.collapseToBall() }
        b.headerBar.setOnTouchListener { _, event ->
            if (locked) true else onDrag(event, b)
        }

        try {
            newWm.addView(b.root, lp)
            wm = newWm
            binding = b
            params = lp
            b.root.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val pw = b.root.measuredWidth
            val ph = b.root.measuredHeight
            val savedPct = if (anchorX == null || anchorY == null) loadPanelPct() else null
            val targetX = when {
                anchorX != null -> anchorX!!
                savedPct != null -> ((sw - pw).coerceAtLeast(0) * savedPct.first).roundToInt()
                else -> 24
            }
            val targetY = when {
                anchorY != null -> anchorY!!
                savedPct != null -> ((sh - ph).coerceAtLeast(0) * savedPct.second).roundToInt()
                else -> sh / 3
            }
            lp.x = targetX.coerceIn(0, (sw - pw).coerceAtLeast(0))
            lp.y = targetY.coerceIn(0, (sh - ph).coerceAtLeast(0))
            anchorX = lp.x
            anchorY = lp.y
            newWm.updateViewLayout(b.root, lp)
            savePanelPos(lp.x, lp.y, pw, ph, sw, sh)
            rebuildPresetChips(b)
            setLocked(locked, b)
            sync(SpeedState.state.value)
        } catch (_: Throwable) {
            binding = null
            params = null
        }
    }

    fun applySettings(newSettings: AppSettings) {
        val presetsChanged = settings.presetSpeeds != newSettings.presetSpeeds
        settings = newSettings
        val b = binding ?: return
        b.tvPanelHud.visibility = if (newSettings.floatShowHud) View.VISIBLE else View.INVISIBLE
        if (presetsChanged) rebuildPresetChips(b)
    }

    private fun rebuildPresetChips(b: PanelSpeedBinding) {
        b.chipContainer.removeAllViews()
        val d = context.resources.displayMetrics.density
        val activeSpeed = SpeedState.speed
        for (preset in settings.presetSpeeds) {
            val tv = TextView(themed).apply {
                text = if (preset == preset.toInt().toFloat()) "${preset.toInt()}x" else "${preset}x"
                textSize = 11f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding((8 * d).roundToInt(), (4 * d).roundToInt(), (8 * d).roundToInt(), (4 * d).roundToInt())
                val selected = abs(activeSpeed - preset) < 0.05f
                setTextColor(if (selected) 0xFF0D1117.toInt() else 0xFFE2E8F0.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 10f * d
                    setColor(if (selected) 0xFF2EE588.toInt() else 0xFF1F2937.toInt())
                }
                setOnClickListener {
                    if (!locked) {
                        SpeedState.setSpeed(preset)
                        if (!SpeedState.enabled) SpeedState.setEnabled(true)
                        if (SpeedState.paused) SpeedState.setPaused(false)
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (5 * d).roundToInt()
            }
            b.chipContainer.addView(tv, lp)
        }
    }

    private fun setLocked(isLocked: Boolean, b: PanelSpeedBinding) {
        locked = isLocked
        b.btnLock.text = if (isLocked) "🔒" else "🔓"
        b.sbPanel.isEnabled = !isLocked
        b.btnMinus.isEnabled = !isLocked
        b.btnPlus.isEnabled = !isLocked
        b.btnPause.isEnabled = !isLocked
        b.swPanel.isEnabled = !isLocked
    }

    fun setAnchor(x: Int, y: Int) {
        anchorX = x
        anchorY = y
        val b = binding ?: return
        val m = wm ?: return
        val lp = params ?: return
        val (sw, sh) = screenSize(m, b.root.context)
        b.root.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val pw = b.root.measuredWidth
        val ph = b.root.measuredHeight
        lp.x = x.coerceIn(0, (sw - pw).coerceAtLeast(0))
        lp.y = y.coerceIn(0, (sh - ph).coerceAtLeast(0))
        anchorX = lp.x
        anchorY = lp.y
        savePanelPos(lp.x, lp.y, pw, ph, sw, sh)
        try {
            m.updateViewLayout(b.root, lp)
        } catch (_: Throwable) {
        }
    }

    fun hide() {
        val b = binding ?: return
        val m = wm ?: return
        params?.let { lp ->
            val (sw, sh) = screenSize(m, b.root.context)
            val w = b.root.width.takeIf { it > 0 } ?: b.root.measuredWidth
            val h = b.root.height.takeIf { it > 0 } ?: b.root.measuredHeight
            savePanelPos(lp.x, lp.y, w, h, sw, sh)
        }
        try {
            m.removeView(b.root)
        } catch (_: Throwable) {
        }
        binding = null
        params = null
        wm = null
    }

    fun sync(snap: RuntimeSpeedSnapshot) {
        val b = binding ?: return
        b.tvPanelSpeed.text = if (snap.paused) "0.0x ⏸" else SpeedSliderMapping.formatSpeed(snap.speed)
        val color = when {
            snap.paused -> 0xFFEF4444.toInt()
            !snap.enabled -> 0xFF8A97A8.toInt()
            snap.speed < 1.0f -> 0xFFF59E0B.toInt()
            else -> 0xFF2EE588.toInt()
        }
        b.tvPanelSpeed.setTextColor(color)
        b.tvPanelTitle.setTextColor(color)
        b.btnPause.text = if (snap.paused) "▶" else "⏸"
        b.sbPanel.progress = SpeedSliderMapping.speedToProgress(snap.speed)
        if (b.swPanel.isChecked != snap.enabled) {
            b.swPanel.isChecked = snap.enabled
        }
        b.tvTurboWarn.visibility =
            if (snap.enabled && !snap.paused && snap.speed > SpeedSliderMapping.SOFT_WARN_SPEED) {
                View.VISIBLE
            } else {
                View.GONE
            }
        rebuildPresetChips(b)
    }

    fun updateStats(stats: GuestStatsState) {
        val b = binding ?: return
        if (!settings.floatShowHud) return
        val fpsText = if (stats.fps > 0.5f) "${stats.fps.roundToInt()} FPS" else "-- FPS"
        b.tvPanelHud.text = "$fpsText · ${stats.hookedSlots} hooks"
    }

    private fun onDrag(event: MotionEvent, b: PanelSpeedBinding): Boolean {
        val lp = params ?: return false
        val m = wm ?: return false
        val (sw, sh) = screenSize(m, b.root.context)
        val w = b.root.width.takeIf { it > 0 } ?: b.root.measuredWidth
        val h = b.root.height.takeIf { it > 0 } ?: b.root.measuredHeight
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = lp.x
                startY = lp.y
                true
            }
            MotionEvent.ACTION_MOVE -> {
                lp.x = (startX + (event.rawX - downX).roundToInt()).coerceIn(0, (sw - w).coerceAtLeast(0))
                lp.y = (startY + (event.rawY - downY).roundToInt()).coerceIn(0, (sh - h).coerceAtLeast(0))
                try {
                    m.updateViewLayout(b.root, lp)
                } catch (_: Throwable) {
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                anchorX = lp.x
                anchorY = lp.y
                savePanelPos(lp.x, lp.y, w, h, sw, sh)
                if (abs(event.rawX - downX) < 8 && abs(event.rawY - downY) < 8) {
                    b.root.performClick()
                }
                true
            }
            else -> false
        }
    }
}

/* ------------------------------------------------------------------ */
/*  Auto-Fading Edge-Snapped Floating Ball                            */
/* ------------------------------------------------------------------ */

@SuppressLint("ClickableViewAccessibility")
class FloatBall(private val context: Context) {

    private var wm: WindowManager? = null
    private val density = context.resources.displayMetrics.density
    private val size = (54 * density).roundToInt()
    private val baseTextSize = 11f
    private val minTextSize = 7f

    private var view: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var settings: AppSettings = AppSettings()

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var snapped = false

    private var lastX: Int? = null
    private var lastY: Int? = null
    private var guestPackage: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val fadeRunnable = Runnable {
        view?.animate()?.alpha(0.38f)?.setDuration(250)?.start()
    }
    private val badgeResetRunnable = Runnable {
        sync(SpeedState.state.value)
    }

    private fun posPrefs() = context.getSharedPreferences("kamispeed_float_pos_v2", Context.MODE_PRIVATE)

    private fun loadPos(pkg: String?): Pair<String, Float>? {
        val p = posPrefs()
        val globalSide = p.getString("ball_side", null)
        val globalYPct = p.getFloat("ball_yPct", -1f)
        if (globalSide != null && globalYPct >= 0f) {
            return Pair(globalSide, globalYPct.coerceIn(0f, 1f))
        }
        if (pkg != null) {
            val side = p.getString("$pkg.side", null) ?: return null
            val yPct = p.getFloat("$pkg.yPct", -1f)
            if (yPct >= 0f) return Pair(side, yPct.coerceIn(0f, 1f))
        }
        return null
    }

    private fun savePos(pkg: String?, x: Int, y: Int, sw: Int, sh: Int) {
        val centerX = x + size / 2
        val side = if (centerX < sw / 2) "L" else "R"
        val maxY = (sh - size).coerceAtLeast(1)
        val yPct = (y.toFloat() / maxY.toFloat()).coerceIn(0f, 1f)
        posPrefs().edit().apply {
            putString("ball_side", side)
            putFloat("ball_yPct", yPct)
            if (pkg != null) {
                putString("$pkg.side", side)
                putFloat("$pkg.yPct", yPct)
            }
            apply()
        }
    }

    fun applySettings(newSettings: AppSettings) {
        settings = newSettings
        scheduleFade()
    }

    fun showOn(displayContext: Context?, guestPackage: String?) {
        val target = displayContext ?: context
        val newWm = target.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (view != null && wm === newWm) return
        if (view != null) hide()
        this.guestPackage = guestPackage

        val (sw, sh) = screenSize(newWm, target)
        val saved = if (lastX == null) loadPos(guestPackage) else null
        val initX = lastX
            ?: saved?.let { (side, _) -> if (side == "R") sw - size / 2 else -size / 2 }
            ?: -size / 2
        val initY = (lastY ?: saved?.let { (_, pct) -> ((sh - size) * pct).roundToInt() } ?: (sh * 2 / 5))
            .coerceIn(0, (sh - size).coerceAtLeast(0))
        lastX = initX
        lastY = initY

        val tv = TextView(target).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xEB12171F.toInt())
                setStroke((1.5f * density).roundToInt(), 0xFF2EE588.toInt())
            }
            setTextColor(Color.WHITE)
            textSize = baseTextSize
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            alpha = 0.94f
        }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initX
            y = initY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        tv.setOnTouchListener { v, event -> onTouch(v, event) }

        try {
            newWm.addView(tv, lp)
            wm = newWm
            view = tv
            params = lp
            sync(SpeedState.state.value)
            applySnappedStyle(tv, newWm, target)
            scheduleFade()
        } catch (_: Throwable) {
            view = null
            params = null
        }
    }

    fun hide() {
        handler.removeCallbacks(fadeRunnable)
        handler.removeCallbacks(badgeResetRunnable)
        val v = view ?: return
        val m = wm ?: return
        params?.let { lp ->
            val (sw, sh) = screenSize(m, v.context)
            savePos(guestPackage, lp.x, lp.y, sw, sh)
        }
        try {
            m.removeView(v)
        } catch (_: Throwable) {
        }
        view = null
        params = null
        wm = null
    }

    fun sync(snap: RuntimeSpeedSnapshot) {
        val v = view ?: return
        val ringColor = when {
            snap.paused -> 0xFFEF4444.toInt()
            !snap.enabled -> 0xFF64748B.toInt()
            snap.speed < 1.0f -> 0xFFF59E0B.toInt()
            else -> 0xFF2EE588.toInt()
        }
        (v.background as? GradientDrawable)?.setStroke((1.5f * density).roundToInt(), ringColor)
        v.text = when {
            snap.paused -> "⏸\n0.0x"
            !snap.enabled -> "⚡\nOFF"
            else -> "⚡\n" + SpeedSliderMapping.formatSpeed(snap.speed)
        }
        v.animate().cancel()
        v.alpha = if (snap.enabled || snap.paused) 0.95f else 0.65f
        if (snapped) {
            wm?.let { applySnappedStyle(v, it, v.context) }
        }
        scheduleFade()
    }

    fun flashBadge(text: String) {
        val v = view ?: return
        handler.removeCallbacks(badgeResetRunnable)
        v.animate().cancel()
        v.alpha = 1.0f
        v.text = "⚡\n$text"
        if (snapped) {
            wm?.let { applySnappedStyle(v, it, v.context) }
        }
        handler.postDelayed(badgeResetRunnable, 1200)
        scheduleFade()
    }

    private fun scheduleFade() {
        handler.removeCallbacks(fadeRunnable)
        if (settings.floatAutoFadeSec > 0 && view != null) {
            handler.postDelayed(fadeRunnable, settings.floatAutoFadeSec * 1000L)
        }
    }

    private fun onTouch(v: View, event: MotionEvent): Boolean {
        val lp = params ?: return false
        val tv = v as TextView
        val m = wm ?: return false
        val (sw, sh) = screenSize(m, tv.context)

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handler.removeCallbacks(fadeRunnable)
                tv.animate().cancel()
                tv.alpha = 0.96f
                downX = event.rawX
                downY = event.rawY
                startX = lp.x
                startY = lp.y
                moved = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downX).roundToInt()
                val dy = (event.rawY - downY).roundToInt()
                if (abs(dx) > 8 || abs(dy) > 8) moved = true
                if (moved) {
                    styleFull(tv)
                    lp.x = (startX + dx).coerceIn(-size / 2, sw - size / 2)
                    lp.y = (startY + dy).coerceIn(0, (sh - size).coerceAtLeast(0))
                    try {
                        m.updateViewLayout(tv, lp)
                    } catch (_: Throwable) {
                    }
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) {
                    FloatUi.expandToPanel()
                    return true
                }
                snapToEdge(tv, lp, m, sw, sh)
                scheduleFade()
                true
            }
            else -> false
        }
    }

    private fun snapToEdge(tv: TextView, lp: WindowManager.LayoutParams, m: WindowManager, sw: Int, sh: Int) {
        val center = lp.x + size / 2
        lp.x = if (center < sw / 2) -size / 2 else sw - size / 2
        applySnappedStyle(tv, m, tv.context)
        lastX = lp.x
        lastY = lp.y
        savePos(guestPackage, lp.x, lp.y, sw, sh)
        try {
            m.updateViewLayout(tv, lp)
        } catch (_: Throwable) {
        }
    }

    fun anchorForPanel(guestPackage: String?): Pair<Int, Int>? {
        val pos = resolvePosition(guestPackage) ?: return null
        val m = wm ?: (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        val (sw, _) = screenSize(m, view?.context ?: context)
        val ay = (pos.second - (50 * density).roundToInt()).coerceAtLeast(0)
        return if (pos.first + size / 2 < sw / 2) Pair(0, ay) else Pair(sw, ay)
    }

    private fun resolvePosition(guestPackage: String?): Pair<Int, Int>? {
        params?.let { return Pair(it.x, it.y) }
        val m = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (sw, sh) = screenSize(m, context)
        loadPos(guestPackage)?.let { (side, yPct) ->
            val x = if (side == "R") sw - size / 2 else -size / 2
            val y = ((sh - size) * yPct).roundToInt()
            return Pair(x, y)
        }
        if (lastX != null && lastY != null) return Pair(lastX!!, lastY!!)
        return null
    }

    private fun applySnappedStyle(tv: TextView, m: WindowManager, ctx: Context) {
        val lp = params ?: return
        val (sw, _) = screenSize(m, ctx)
        val center = lp.x + lp.width / 2
        val inset = (6 * density).roundToInt()
        val avail = (size / 2 - inset).coerceAtLeast((12 * density).roundToInt())

        var ts = baseTextSize
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, ts)
        val lines = tv.text.toString().split("\n")
        var maxW = lines.maxOfOrNull { tv.paint.measureText(it) } ?: 0f
        while (maxW > avail && ts > minTextSize) {
            ts -= 0.5f
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, ts)
            maxW = lines.maxOfOrNull { tv.paint.measureText(it) } ?: 0f
        }

        lp.width = size
        lp.height = size
        if (center < sw / 2) {
            tv.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            tv.setPadding(0, 0, inset, 0)
            lp.x = -size / 2
        } else {
            tv.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            tv.setPadding(inset, 0, 0, 0)
            lp.x = sw - size / 2
        }
        snapped = true
        try {
            m.updateViewLayout(tv, lp)
        } catch (_: Throwable) {
        }
    }

    private fun styleFull(tv: TextView) {
        tv.gravity = Gravity.CENTER
        tv.setPadding(0, 0, 0, 0)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseTextSize)
        params?.let {
            it.width = size
            it.height = size
        }
        snapped = false
    }
}

private fun overlayType(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    else
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

private fun screenSize(wm: WindowManager, ctx: Context): Pair<Int, Int> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bounds = wm.currentWindowMetrics.bounds
        return Pair(bounds.width(), bounds.height())
    }
    val dm = ctx.resources.displayMetrics
    return Pair(dm.widthPixels, dm.heightPixels)
}
