# Joyride 0.1.27 (fundotinc/joyride) — exact overlay / cursor / caption / voice-bar reference

Source of truth for the v0.1.00 "pixel & timing parity" port. Values are copied 1:1 from
`fundotinc/joyride` (MIT), `kernel/service/src/inc/fun/joyride/skydive/*` and `kernel/runtime/skydive/timing.json`
(checked 2026-12-29, commit `a4afc71`). Screens/gestures are Joyride's; only the behaviour and numbers below are
mirrored here — Daisy keeps its own engine, accessibility service and safety gates.

Units: `d` = `resources.displayMetrics.density` (dp → px helpers use `roundToInt`).

## 1. Cursor idle rock (`CursorIdle`)

- `PERIOD_MS = 4800L`
- Fade out `150f` ms, rest `240L` ms, fade in `480f` ms.
- State: `riseAt`, `fallAt`, `resumeAt` (all 0L initially).
- `reset()` → `resumeAt = 0L`.
- `move(now, duration)`:
  ```kotlin
  if (now >= resumeAt) { riseAt = resumeAt; fallAt = now }
  resumeAt = maxOf(resumeAt, now + duration + 240L)
  ```
  (further moves extend the pause without restarting the fade-out)
- `angle(now)`:
  ```kotlin
  val strength = if (now >= resumeAt) ease((now - resumeAt) / 480f)
                 else ease((now - riseAt) / 480f) * (1f - ease((now - fallAt) / 150f))
  val phase = (now % 4800) * (2 * PI / 4800)
  return (strength * (-3.5 * sin(phase) - 0.75 * sin(2 * phase))).toFloat()
  ```
- `ease(x) = x*x*(3 - 2x)` with `x` clamped to 0..1 (smoothstep).
- Reference tests: `angle(0)=0`, `angle(1200)=-3.5`, `angle(3600)=+3.5`, `|angle| < 4`, per-ms delta `< 0.007`.
- The rotation pivot is the cursor tip `(4d, 4d)`. The rocking `ValueAnimator` runs `0f..1f`, duration
  `4800`, `INFINITE`, and sets `cursor.rotation = idle.angle(it.currentPlayTime)`. Only rotation is animated by it;
  the glide and press own translation and scale. If animators are disabled (`ValueAnimator.areAnimatorsEnabled() == false`)
  the rocking is not started.
- Moving/pressing calls `idle.move(playTime, if (press) maxOf(travelMs, 190L) else travelMs)` only while rocking
  is started and the point moved or pressed. `reset()` happens when the cursor is hidden (not available).

## 2. Pointer (`SkydivePointer`)

- Root: `FrameLayout`, `clipChildren = false`, `importantForAccessibility = NO_HIDE_DESCENDANTS`,
  `layoutDirection = LTR`.
- Cursor: `ImageView`, `44d × 44d`, image = `cursor.png` (copied to `res/drawable-nodpi/joyride_cursor.png`,
  384 px), `pivotX = pivotY = 4d` (the rounded tip of the drawn cursor is at (4, 4) in the 44 dp box).
  Software layer with `setShadowLayer(2.5f*d, 0f, 1f*d, 0xbd10142c)`.
- Pulse ring: custom `View`, `62d × 62d`; on draw: circle at centre, radius `27d`, stroke `5d` colour `0xff161522`
  then stroke `3d` colour `WHITE`. (Played on press: translation `x - 31d`, `y - 31d`, alpha 1, scale 0.25 → 1 with
  alpha 0 over `310` ms.)
- Glide interpolator: `PathInterpolator(0.2f, 0f, 0.15f, 1f)`; default travel `100` ms.
- Press: `PRESS_MS = 190L`; cursor scale during press `scaleX = sx * 0.82f`, `scaleY = sy * 0.74f`, then animate back to
  `(sx, sy)` over `190` ms with `OvershootInterpolator(2f)`.
- Edge flip: `sx = if (x + 41d > width) -1f else 1f`; `sy = if (y + 41d > height) -1f else 1f`.
- Position of the box: `left = x - cursor.pivotX`, `top = y - cursor.pivotY` (the tip is the touch coordinate).
- Move and click often arrive in the same frame: scale is set independently so a click never cancels the trip
  to the point or delays the injected gesture. **Gesture delivery never waits for an animation.**
  If the cursor was hidden (alpha 0), first move snaps (no animation) and alpha becomes 1.
- Park (first show): `startX = width * 0.38f - cursor.measuredWidth / 2f + cursor.pivotX`,
  `startY = height / 3f - 17d + cursor.pivotY`. `move(lastX ?: startX, lastY ?: startY, press=false, 0)`.
- `targetChanged(available)`:
  - cancels pulse, `pulse.alpha = 0`;
  - if `available || connecting` → `showIfReady()`;
  - else → hide: `cursor.animate().cancel(); cursor.alpha = 0f; stopIdle()` (rotation 0, `idle.reset()`), and any
    greeting is dismissed.
- On size change (rotation/resize): cancel cursor animation, alpha 0, `destination = null`, greeting pending again if
  connecting; re-park.
- `point(x, y, press = false, travelMs = 100)`: ignored while not available; calls `dismissGreeting()`; then `move`.
- Connecting / greeting (v0.1.00 removes the automatic voice greeting bubble per the user's instruction; keep the
  API hooks for a connecting status only):
  - `connecting()` → show bubble with "연결 중..." (persistent, dots animate)
  - `greet()` → text greeting for 3000 ms (`GREETING_MS`), beside the cursor
  - `dismissGreeting()` → fade out 160 ms; called on first `point`, on any ink/caption, on `announce`, on target lost.
  - Bubble layout when shown beside cursor: `leftMargin = cursor.x + cursor.width + 8d`, vertically centred on
    `cursor.y + 17d` (`top = cursor.y + 17d - bubble.height / 2`).
  - Greeting bubble sits behind the cursor: `translationZ = -1f`, `setHasOverlappingRendering(false)`.
- `connecting` dots animation (when text ends with "..." and animators enabled): 3 spans, animator duration `1050` ms,
  `INFINITE`, linear; per dot `i`: `phase = fraction - i * 0.18`, `opacity = round(166 + 89 * cos(2*PI*phase))`.

## 3. Caption bubble (`SkydiveBubble`, `SkydiveInk`)

- Shared bubble drawable: text size `17f` (`TEXT_SIZE`), typeface `Typeface.create("sans-serif-medium", NORMAL)`.
- `unit = max(density, textSize / 17f)`.
- padding: `side = round(12 * unit)`; `vertical = round(8 * unit)`; line height target = `textSize * 19 / 17`
  (`lineGap = round(textSize * 19 / 17) - fontMetricsInt(null)`);
  `top = vertical + floorDiv(lineGap, 2)`, `bottom = 2*vertical + lineGap - top`.
- fill colour `0xf5111111` (96 % `#111111`); outline `Paint.STROKE` strokeWidth `1f`, colour `0x26ffffff`
  (15 % white), drawn outside the fill (`-0.5 .. width+0.5`, radius `cornerRadius + 0.5f`);
  shadow layer `8 * density` blur, `0f` dx, `4 * density` dy, colour `0x40000000`.
- corner radius (`fit(lines, height)`): `lines == 1 ? height / 2f : minOf(24 * unit, height / 3f)`.
- Ink layer (`SkydiveInk`, a full-screen `View`):
  - `safeTop = 44 * d`; canvas clipped to `[0, safeTop, width, height]`.
  - caption text paint: `textSize = size.coerceIn(15*d, 32*d)`, typeface medium, colour = requested colour
    (default `white` when text is non-empty, else `blue` `0xff0088ff`); if `Color.luminance(tint) < 0.18f` the
    bubble fill is `0xf5ffffff` instead (keeps dark lettering legible).
  - margin = `round(8*d)`; `maxWidth = (width - 2*(side + margin)).coerceAtLeast(1)`;
    `wrap = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceIn(1, maxWidth)`;
    `StaticLayout.Builder.obtain(text, 0, len, paint, wrap).setIncludePad(false)
       .setLineSpacing(lineGap.toFloat(), 1f).setMaxLines(8).setEllipsize(END)`.
  - `w = wrap + 2*side`; `h = staticLayout.height + top + bottom`.
  - `left = (x.roundToInt() - side).coerceAtMost(width - w - margin).coerceAtLeast(margin)`;
    `top = (y.roundToInt() - top).coerceAtMost(height - h - margin).coerceAtLeast(ceil(safeTop).toInt())`.
  - text drawn translated by `(left + side, top + top)`.
  - `add(params, pictureWidth, pictureHeight)` maps normalized picture coordinates to the window: for each axis
    `position / bound * windowAxis`; size clamped `1..64`, thickness = `size * width / pictureWidth`.
- Ink stroke palette (`inkColor(name)`): red `0xffff383c`, orange `0xffff8d28`, yellow `0xffffcc00`,
  green `0xff34c759`, cyan `0xff00c0e8`, blue `0xff0088ff`, purple `0xffcb30e0`, pink `0xffff2d55`, white, black,
  gray `0xff8e8e93`, accent `0xff007aff`, link `0xff0068da`; stroke cap/join ROUND; rim stroke = colour luminance
  > 0.55 ? `0x99000000` : `0xcaffffff`, width + `1.5f*d`.

## 4. Caption retention (`InkMarks`)

- `DEFAULT_SUPERSEDED_MS = 2_500L`, `DEFAULT_MAX_CAPTIONS = 2`, `DEFAULT_MAX_MARKS = 64`.
- `addCaption(value, box, now)`:
  1. `prune(now)` (remove entries with `expiresAt <= now`);
  2. remove every existing caption whose box `intersects` the new box (`left < other.right && other.left < right &&
     top < other.bottom && other.top < bottom`);
  3. for every remaining caption with `expiresAt > now + 2500`, set `expiresAt = now + 2500` (older captions expire
     2.5 s after a newer one arrives);
  4. while caption count `>= 2`, remove the oldest caption;
  5. trim total marks (`size >= 64` → remove first), then append new caption with `expiresAt = Long.MAX_VALUE`
     (the latest caption stays until cleared).
- Strokes (`addStroke`) never expire by time; they persist until `clear()` (subject to the 64-mark cap).
- `prune(now)` removes `expiresAt <= now`. `nextExpiry()` = earliest `expiresAt` or null.
  The layer schedules `postDelayed(expiry, max(1, next - now))`; `clear()` removes callbacks, clears, invalidates.
- `SkydiveOverlays.draw({clear:true})` → `ink.clear()` + `banner.dismiss()`; any accepted ink add calls
  `pointer.dismissGreeting()`.
- `targetChanged(available)` → `ink.clear(); pointer.targetChanged(available); banner.dismiss()`.
  So switching to another window, losing the target (protected/unsupported window) or ending the session clears
  everything immediately.

## 5. Top announcement banner (`SkydiveAnnouncement`, used as banner)

- Duration = `timing.json overlay.announcementMs = 6500` ms (auto-dismiss).
- Root horizontal `LinearLayout`, `gravity = CENTER_VERTICAL`, background = bubble.
- Cursor icon `ImageView` `24d × 24d` (`cursor.png`, `importantForAccessibility = NO`), text view marginStart `8d`.
- Text: `maxLines = 5`, `ellipsize = END`, `textSize = 17f`, medium, white, `includeFontPadding = false`,
  line spacing `lineGap.toFloat()` multiplier 1f.
- `show(value, persistent = false)`: ignores blank / > 8192 / detached; cancels dots; sets trimmed text; removes
  pending expiry; when first shown: `visibility = VISIBLE; alpha = 0f; translationY = -8d;
  animate().alpha(1f).translationY(0f).setDuration(140).start()`; non-persistent → `postDelayed(expiry, durationMs)`.
- `fadeOut()`: only if visible & not already fading: `animate().alpha(0f).setDuration(160).withEndAction { dismiss() }`.
- `dismiss()`: cancel anim, `visibility = INVISIBLE`, `alpha = 1f`, `words.text = null`, `fading = false`.
- Banner placement in the overlay layer: `FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
  Gravity.TOP or Gravity.CENTER_HORIZONTAL)` with margins `left=16d, top = topInset + 8d, right=16d, bottom=48d`,
  where `topInset = windowInsets.getInsetsIgnoringVisibility(statusBars | displayCutout).top`.

## 6. Voice bars (`VoiceBars`, `VoiceSpectrum`)

- `VoiceSpectrum.BANDS = 5`; `LOW = 200`, `HIGH = 5000`, `FLOOR_DB = -62`, `RANGE_DB = 38` (Hz, dB).
  window size = `Integer.highestOneBit(rate / 24)` (≈ 30 ms; 16 kHz → 512). Hann window. Emits at most 25 updates/s
  (`sinceBands < rate / 25` → null). PCM16 little-endian, mono.
  Noise gate: `peak * 32768`; `gain = min(1, (peak*32768 - 150) / 600)`; if `gain <= 0` → all zeros.
  For band `b`: strongest bin power between `edge(b)` and `edge(b+1)` where `edge(b) = LOW * (HIGH/LOW)^(b/5)`;
  `tilt = 3 * log2(sqrt(edge(b)*edge(b+1)) / LOW)`;
  `db = 10*log10(strongest / (size*size/16.0) + 1e-12) + tilt`;
  `bands[b] = gain * clamp((db - FLOOR_DB) / RANGE_DB, 0, 1)`.
  (FFT = in-place radix-2 Cooley-Tukey with precomputed cos/sin, as in the original.)
- `VoiceBars`: `SPRING_TIME_MS = 52f`; arrays `heights`, `targets`, `velocities` (size 5); `lastUpdate = -1L`.
  - `level(bands, nowMs): Boolean`: `advance(nowMs)`; for each band, if `abs(next - target) >= 0.04f` or
    (`next == 0f && target != 0f`) → update target, changed = true; if `!changed || lastUpdate >= 0` return false;
    `lastUpdate = nowMs; return true`.
  - `advance(nowMs): Boolean`: if `lastUpdate < 0` → false; if `nowMs <= lastUpdate` → true;
    `dt = (nowMs - lastUpdate) / 52f`; `decay = exp(-dt)`; for each band:
    `offset = heights[i] - targets[i]`; `step = (velocities[i] + offset) * dt`;
    `next = (offset + step) * decay`; `velocity = (velocities[i] - step) * decay`;
    if `abs(next) < 0.005f && abs(velocity) < 0.005f` → `heights[i] = targets[i]; velocities[i] = 0f` else
    `heights[i] = targets[i] + next; velocities[i] = velocity; moving = true`.
    `lastUpdate = if (moving) nowMs else -1L; return moving`.
  - No redraw while silent: when `advance` returns false and no new level arrives, stop posting frames.
- Reference tests: `level(silence,0)=false`; peak at 1000 → `advance(1016)` height in 0.01..0.2; after 1040 release
  momentum carries above the release height; settled by ~1400 ms; motion independent of frame cadence (16/8/32 ms
  identical within 0.0001); a full-scale change travels < 13 % per 17 ms frame and is within 0.05..0.15 of target at
  frame 12.

## 7. Session end pill (`SkydiveOverlays.showEndPill`)

- Shown only if the overlay window is still the current one, keyguard not locked, screen interactive.
- First `close()` the overlay (removes cursor/ink/banner layer), then add a non-touchable notice:
  - cursor icon `18d × 18d` as compound drawable start, `compoundDrawablePadding = 7d`
  - text size `14f` sp, `sans-serif-medium`, white, `includeFontPadding = false`, gravity CENTER
  - background `GradientDrawable`: colour `0xff101014`, `cornerRadius = 32d`, stroke `max(1, dp(1)-1)` i.e. 1px,
    colour `0x55ffffff`
  - padding `17d / 8d / 17d / 8d`, `minimumHeight = 36d`
  - `accessibilityLiveRegion = POLITE`
  - window `TYPE_ACCESSIBILITY_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_IN_SCREEN`,
    gravity `TOP | CENTER_HORIZONTAL`, `y = topInset + 6d`, title `"Joyride session end"`
  - kept `5000` ms (`keepEndPill(notice, 5_000L)`).

## 8. Overlay window & target lifecycle

- Full-screen layer `FrameLayout` (`clipChildren = false`, `IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS`),
  children in order: ink (match/match), pointer (match/match), banner (wrap/wrap top-centre).
- Window: `TYPE_ACCESSIBILITY_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN | FLAG_NOT_TOUCHABLE |
  FLAG_KEEP_SCREEN_ON` (so touches pass through), `PixelFormat.TRANSLUCENT`, gravity `TOP | START`,
  `setFitInsetsTypes(0)`, `layoutInDisplayCutoutMode = ALWAYS`.
- On attach: `pointer.connecting()`.
- `connected(voice)`: voice → `pointer.greet()` else `pointer.finishConnecting()`.
- Cursor visibility follows the *eligible focused window*: whenever the focused app window is eligible (not a
  protected/unsupported window — e.g. keyboard/IME, system secure windows) the cursor stays visible and is kept
  continuously through app ↔ IME ↔ dialog changes; when the target becomes ineligible it hides
  (`targetChanged(false)`) and all ink/banner are cleared. Daisy maps this onto its own accessibility
  `TYPE_WINDOW_STATE_CHANGED` / `TYPE_WINDOWS_CHANGED` events and existing `GuideOverlay`/`OverlayManager`.
- Announcements (`announce(value)`) use the top banner (6500 ms) and dismiss the greeting.

## 9. Gesture / speed from `SkydiveGesture` and `timing.json`

- `timing.json`: `skydiveHoldMs = 10000`, `doubleTapGapMs = 60`, `doubleTapLimitMs = 220`,
  `skydiveHandshakeMs = 15000`, `skydiveCallMs = 600000`, `overlay.announcementMs = 6500`.
- Tap stroke: `StrokeDescription(path, 0, 45)` ms (right click 600 ms); drag `phase=""` swipe: duration `200` ms
  line to `(to_x, to_y)`, `overlay.point(endX, endY, press=false, travelMs=200)` while the stroke runs;
  continued drag: down 16 ms, move 32 ms, release 1 ms; hold limit 10000 ms.
- `overlay.point(x, y, press)` is called *before* `dispatchGesture` — never waits for the animation.
- Gesture `skydive_cursor` (move-only) just moves the pointer and returns true immediately.
- Coordinates are scaled `screen.width / pictureWidth`, `screen.height / pictureHeight`; rejects outside `screen`.
- (Daisy's own `AccessibilityDeviceController` / `GestureChain` / `SmoothScroll` gesture timings stay as they are;
  only the pointer/caption/voice-bar animation must never block gesture dispatch.)
