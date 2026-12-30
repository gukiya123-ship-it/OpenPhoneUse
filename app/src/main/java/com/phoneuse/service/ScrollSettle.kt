package com.phoneuse.service

/**
 * How long the screen is given to settle after a scroll (v0.0.70).
 *
 * A scroll is not a tap: 빠른 스크롤 on moves the list one screen with the accessibility action (no fling to wait
 * out), and the finger fallback is a 110-150 ms flick. So the wait is shorter than a tap's [SettlePolicy]: the first
 * event or changed screen ends it after a 65 ms quiet, or two equal samples 40 ms apart, and the caps are low. The
 * settings' 조작 속도 scale still multiplies the first-event and cap deadlines (never the quiet/stable gaps, see
 * [SettlePolicy.scaled]).
 */
object ScrollSettle {
    /** The full settle after a scroll (used directly when speculation is off). v0.1.02: tighter again (45 ms quiet / 28 ms gap). */
    val FULL = SettlePolicy(firstEventMs = 80, quietMs = 42, capMs = 360, stableGapMs = 28, animatedCapMs = 170)

    /** The short settle after a scroll while the model thinks (speculation on); the rest is watched, not waited. */
    val QUICK = SettlePolicy(firstEventMs = 60, quietMs = 36, capMs = 190, stableGapMs = 24, animatedCapMs = 120)
}
