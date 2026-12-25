package com.phoneuse.ui.split

import android.content.Context

/**
 * v0.0.84: the task workspace's remembered layout — the split divider's chat share and the floating background window's
 * position (as fractions of the room it can move in) and width (dp). Kept in SharedPreferences so the next launch
 * puts everything back where the user left it.
 */
object WorkspacePrefs {
    private const val PREFS = "daisy_workspace"
    private const val KEY_SPLIT = "split_fraction"
    private const val KEY_MINI_X = "mini_x"
    private const val KEY_MINI_Y = "mini_y"
    private const val KEY_MINI_W = "mini_width_dp"

    /** The floating window's sizes: collapsed card, and the expanded card's default / min / presets. */
    const val MINI_COLLAPSED_W_DP = 78f
    const val MINI_W_DP = 216f

    /** v0.0.85 ("크기를 그냥 내맘대로 조절하게"): the free minimum, and the upper bound is the screen width - 8 dp. */
    const val MINI_MIN_W_DP = 96f
    const val MINI_MAX_W_DP = 360f
    const val MINI_SMALL_W_DP = 150f
    const val MINI_LARGE_W_DP = 300f

    /** The widest the mini window may be made on this device: the screen width minus 8 dp (at least the minimum). */
    fun maxMiniWidthDp(context: Context): Float {
        val dm = context.resources.displayMetrics
        return (dm.widthPixels / dm.density - 8f).coerceAtLeast(MINI_MIN_W_DP)
    }

    fun splitFraction(context: Context): Float {
        val v = prefs(context).getFloat(KEY_SPLIT, SplitLayoutPolicy.LEFT_FRACTION)
        return SplitLayoutPolicy.clampFraction(v)
    }

    fun setSplitFraction(context: Context, fraction: Float) {
        prefs(context).edit().putFloat(KEY_SPLIT, SplitLayoutPolicy.clampFraction(fraction)).apply()
    }

    /** The floating window's top-left corner as fractions (0..1) of the area it can move in. */
    fun miniPosition(context: Context): Pair<Float, Float> {
        val p = prefs(context)
        // v0.0.92: a stored NaN/infinity (a bad drag division in an older build) reads as the default, never NaN —
        // `Float.coerceIn` keeps NaN as NaN, which later throws "Cannot round NaN value" in `Modifier.offset`.
        val x = finiteFraction(p.getFloat(KEY_MINI_X, 1f), 1f)
        val y = finiteFraction(p.getFloat(KEY_MINI_Y, 0.72f), 0.72f)
        return x to y
    }

    fun setMiniPosition(context: Context, x: Float, y: Float) {
        if (!x.isFinite() || !y.isFinite()) return
        prefs(context).edit().putFloat(KEY_MINI_X, x.coerceIn(0f, 1f)).putFloat(KEY_MINI_Y, y.coerceIn(0f, 1f)).apply()
    }

    fun miniWidthDp(context: Context): Float {
        // v0.0.92: a stored NaN reads as the default width instead of NaN.
        val v = prefs(context).getFloat(KEY_MINI_W, MINI_W_DP).takeIf { it.isFinite() } ?: MINI_W_DP
        return v.coerceIn(MINI_MIN_W_DP, maxMiniWidthDp(context))
    }

    fun setMiniWidthDp(context: Context, widthDp: Float) {
        if (!widthDp.isFinite()) return
        prefs(context).edit().putFloat(KEY_MINI_W, widthDp.coerceIn(MINI_MIN_W_DP, maxMiniWidthDp(context))).apply()
    }

    /** The size a pinch or resize should land on: clamped to the allowed range and to the room available. */
    fun clampMiniWidth(widthDp: Float, availableWidthDp: Float): Float {
        // v0.0.92: NaN (a pinch zoom of 0/0, a NaN drag delta) falls back to the default width instead of spreading.
        if (!widthDp.isFinite()) return MINI_W_DP
        val room = if (availableWidthDp.isFinite()) availableWidthDp else MINI_MIN_W_DP
        val hi = room.coerceAtLeast(MINI_MIN_W_DP)
        return widthDp.coerceIn(MINI_MIN_W_DP, hi)
    }

    /** Where a window of [window] px may sit inside [room] px, given a saved fraction [fraction]. */
    fun placeIn(fraction: Float, room: Float, window: Float): Float {
        if (!room.isFinite() || !window.isFinite()) return 0f
        val f = finiteFraction(fraction, 0f)
        val span = (room - window).coerceAtLeast(0f)
        val v = f * span
        return if (v.isFinite()) v.coerceIn(0f, span) else 0f
    }

    /** The fraction for a dragged pixel position (the inverse of [placeIn]). */
    fun fractionOf(position: Float, room: Float, window: Float): Float {
        // v0.0.92: a non-finite position would be stored as NaN (coerceIn keeps NaN); keep the old value instead.
        if (!position.isFinite() || !room.isFinite() || !window.isFinite()) return 0f
        val span = (room - window).coerceAtLeast(1f)
        val f = position / span
        return if (f.isFinite()) f.coerceIn(0f, 1f) else 0f
    }

    private fun finiteFraction(v: Float, fallback: Float): Float =
        if (v.isFinite()) v.coerceIn(0f, 1f) else fallback

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
