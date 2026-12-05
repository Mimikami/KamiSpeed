package com.kamispeed.app.data

import kotlin.math.roundToInt

/**
 * Segmented non-linear slider mapping between [0, 1000] and [0.1x, 50.0x]:
 *   - 0..250    -> 0.1x .. 1.0x   (fine slow-motion zone)
 *   - 250..750  -> 1.0x .. 20.0x  (primary gameplay zone)
 *   - 750..1000 -> 20.0x .. 50.0x (turbo zone)
 */
object SpeedSliderMapping {

    const val PROGRESS_MAX = 1000
    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 50.0f
    const val SOFT_WARN_SPEED = 20.0f

    fun progressToSpeed(progress: Int): Float {
        val p = progress.coerceIn(0, PROGRESS_MAX)
        val raw = when {
            p <= 250 -> 0.1f + (p / 250f) * 0.9f
            p <= 750 -> 1.0f + ((p - 250) / 500f) * 19.0f
            else -> 20.0f + ((p - 750) / 250f) * 30.0f
        }
        return (raw * 10f).roundToInt() / 10f
    }

    fun speedToProgress(speed: Float): Int {
        val s = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        val p = when {
            s <= 1.0f -> ((s - 0.1f) / 0.9f) * 250f
            s <= 20.0f -> 250f + ((s - 1.0f) / 19.0f) * 500f
            else -> 750f + ((s - 20.0f) / 30.0f) * 250f
        }
        return p.roundToInt().coerceIn(0, PROGRESS_MAX)
    }

    fun formatSpeed(speed: Float): String = String.format(java.util.Locale.US, "%.1fx", speed)
}
