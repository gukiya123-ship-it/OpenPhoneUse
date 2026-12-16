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
    /** The full settle after a scroll (used directly when speculation is off). */
    val FULL = SettlePolicy(firstEventMs = 130, quietMs = 65, capMs = 700, stableGapMs = 40, animatedCapMs = 320)

    /** The short settle after a scroll while the model thinks (speculation on); the rest is watched, not waited. */
    val QUICK = SettlePolicy(firstEventMs = 100, quietMs = 60, capMs = 320, stableGapMs = 40, animatedCapMs = 220)
}
