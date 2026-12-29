package com.phoneuse.overlay

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.text.*
import android.text.style.ForegroundColorSpan
import android.view.*
import android.view.WindowManager.LayoutParams as Window
import android.view.accessibility.AccessibilityWindowInfo
import android.view.animation.LinearInterpolator
import android.widget.*
import com.phoneuse.R
import com.phoneuse.service.PhoneUseAccessibilityService
import kotlin.math.*

internal object JoyOverlay {
    @Volatile private var layer: JoyLayer? = null
    private var notice: TextView? = null
    @Volatile private var live = false
    private var starting = true

    fun open() {
        live = true
        starting = true
        notice?.let { remove(it) }
        PhoneUseAccessibilityService.instance?.let { refresh(it) }
    }

    fun connected() {
        starting = false
        layer?.finishConnecting()
    }

    fun refresh(service: PhoneUseAccessibilityService) {
        if (!live || PhoneUseAccessibilityService.instance !== service) return
        if (layer?.context !== service) {
            layer?.let { remove(it) }
            val view = JoyLayer(service)
            layer = null
            val params = window(-1).apply {
                flags = flags or Window.FLAG_KEEP_SCREEN_ON
                gravity = Gravity.TOP or Gravity.START
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = Window.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (runCatching { service.getSystemService(WindowManager::class.java)!!.addView(view, params) }.isFailure) return
            layer = view
        }
        val target = runCatching {
            if (!unlocked(service)) return@runCatching null
            val windows = service.windows
            val focused = windows.firstOrNull { it.isFocused }
            val app = when (focused?.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> focused
                AccessibilityWindowInfo.TYPE_INPUT_METHOD, null ->
                    windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
                        ?: windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                else -> null
            } ?: return@runCatching null
            val root = app.root ?: return@runCatching null
            val pkg = root.packageName?.toString() ?: return@runCatching null
            if (pkg in setOf(service.packageName, "com.android.systemui", "com.android.permissioncontroller",
                    "com.google.android.permissioncontroller") ||
                root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)?.isPassword == true) null
            else app.id
        }.getOrNull()
        layer?.target(target, starting)
    }

    fun protectedWindow(windowId: Int) = draw { protect(windowId) }

    fun detach(service: PhoneUseAccessibilityService) {
        if (layer?.context === service) {
            layer?.let { remove(it) }
            layer = null
        }
        notice?.takeIf { it.context === service }?.let { remove(it) }
    }

    private fun unlocked(c: Context) = !c.getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked &&
        c.getSystemService(PowerManager::class.java)!!.isInteractive

    private fun window(size: Int) = Window(size, size, Window.TYPE_ACCESSIBILITY_OVERLAY,
        Window.FLAG_NOT_FOCUSABLE or Window.FLAG_LAYOUT_IN_SCREEN or Window.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT)

    private fun remove(v: View) {
        if (v === notice) notice = null
        runCatching { v.context.getSystemService(WindowManager::class.java)!!.removeViewImmediate(v) }
    }

    fun close() {
        live = false
        val old = layer ?: return
        layer = null
        val c = old.context
        val inset = old.inset
        remove(old)
        if (PhoneUseAccessibilityService.instance !== c || !unlocked(c)) return
        fun dp(n: Int) = (n*old.d).roundToInt()
        val pill = TextView(c).apply {
            text = "세션 종료"
            textSize = 14f
            typeface = mediumFace
            setTextColor(Color.WHITE)
            includeFontPadding = false
            gravity = Gravity.CENTER
            val icon = c.getDrawable(R.drawable.joyride_cursor)?.apply { setBounds(0,0,dp(18),dp(18)) }
            setCompoundDrawablesRelative(icon, null, null, null)
            compoundDrawablePadding = dp(7)
            background = GradientDrawable().apply {
                setColor(0xff101014.toInt())
                cornerRadius = 32*old.d
                setStroke(1, 0x55ffffff)
            }
            setPadding(dp(17),dp(8),dp(17),dp(8))
            minimumHeight = dp(36)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val params = window(-2).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = inset + dp(6)
            title = "Joyride session end"
            setFitInsetsTypes(0)
        }
        runCatching {
            c.getSystemService(WindowManager::class.java)!!.addView(pill, params)
            notice = pill
            pill.postDelayed({ if (notice === pill) remove(pill) }, 5000)
        }
    }

    private fun draw(block: JoyLayer.() -> Unit) {
        val view = layer ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) view.block()
        else view.post { if (view === layer) view.block() }
    }
    fun guide(items: List<GuideItem>): Boolean {
        if (layer == null) return false
        draw { addGuide(items) }
        return true
    }
    fun caption(text: String) = draw { captionAt(text) }
    fun announce(text: String) = draw { announceText(text) }
    fun clear() = draw { clearAll() }
    fun point(x: Int, y: Int, press: Boolean, ms: Long = 100) = draw { moveTo(x,y,press,ms) }
    fun active() = live
}

private class JoyLayer(c: Context) : FrameLayout(c) {
    val d = resources.displayMetrics.density
    private fun dp(n: Int) = (n*d).roundToInt()
    private val ink = JoyInk(c)
    private val pointer = JoyPointer(c)
    private var targetId: Int? = null
    private var blocked: Int? = null
    fun protect(windowId: Int) {
        if (targetId == windowId) {
            target(null,false)
            blocked = windowId
        }
    }
    var inset = 0
    private val words = TextView(c).apply {
        textSize = 17f
        typeface = mediumFace
        includeFontPadding = false
        setTextColor(Color.WHITE)
        maxLines = 5
        ellipsize = TextUtils.TruncateAt.END
    }
    private val m = CaptionMetrics(d, words.textSize, words.paint.getFontMetricsInt(null))
    private val banner = object : LinearLayout(c) {
        override fun dispatchDraw(canvas: Canvas) {
            canvas.bubble(RectF(0f,0f,width.toFloat(),height.toFloat()), m.radius(words.lineCount,height), d)
            super.dispatchDraw(canvas)
        }
    }.apply {
        gravity = Gravity.CENTER_VERTICAL
        visibility = INVISIBLE
        setPadding(m.side,m.top,m.side,m.bottom)
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        addView(ImageView(c).apply {
            setImageResource(R.drawable.joyride_cursor)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(24), dp(24))
        words.setLineSpacing(m.gap.toFloat(),1f)
        addView(words, LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(8) })
    }
    private val expire = Runnable { banner.animate().alpha(0f).setDuration(160).withEndAction { dismiss() }.start() }
    private val greeting = object : TextView(c) {
        override fun onDraw(canvas: Canvas) {
            canvas.bubble(RectF(0f,0f,width.toFloat(),height.toFloat()), height/2f, d)
            super.onDraw(canvas)
        }
    }.apply {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        forceHasOverlappingRendering(false)
        translationZ = -1f
        textSize = 17f
        typeface = mediumFace
        includeFontPadding = false
        setTextColor(Color.WHITE)
        setPadding(m.side, m.top, m.side, m.bottom)
        visibility = INVISIBLE
    }
    private var connecting = false
    private val dots = ValueAnimator.ofFloat(0f,1f).apply {
        duration = 1050
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { showDots(it.animatedFraction) }
    }

    init {
        clipChildren = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(ink,-1,-1)
        addView(greeting,-2,-2)
        addView(pointer,-1,-1)
        addView(banner, LayoutParams(-2,-2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(16),dp(8),dp(16),dp(48))
        })
        setOnApplyWindowInsetsListener { _, insets ->
            inset = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            (banner.layoutParams as LayoutParams).topMargin = inset + dp(8)
            banner.requestLayout()
            insets
        }
        addOnLayoutChangeListener { _,_,_,r,b,_,_,oldR,oldB ->
            if (r != oldR || b != oldB) reset()
        }
    }

    fun target(next: Int?, starting: Boolean) {
        if (next != null && next == blocked) return
        if (next != null) blocked = null
        if (targetId == next) return
        targetId = next
        connecting = starting && next != null
        reset()
    }

    private fun reset() {
        clearAll()
        pointer.reset(targetId != null)
        if (connecting && width > 0) {
            greeting.visibility = VISIBLE
            greeting.alpha = 1f
            showDots(0f)
            greeting.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            val cursor = pointer.cursor
            greeting.x = cursor.x + cursor.width + 8*d
            greeting.y = cursor.y + 17*d - greeting.measuredHeight/2f
            if (ValueAnimator.areAnimatorsEnabled()) dots.start()
        }
    }

    private fun showDots(fraction: Float) {
        val text = SpannableString("연결 중...")
        for (i in 0..2) {
            val a = (166 + 89*cos(2*PI*(fraction-i*.18))).roundToInt()
            text.setSpan(ForegroundColorSpan(Color.argb(a,255,255,255)), 4+i,5+i,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        greeting.text = text
    }

    fun finishConnecting() {
        if (!connecting) return
        connecting = false
        dots.cancel()
        greeting.animate().alpha(0f).setDuration(160).withEndAction { greeting.visibility = INVISIBLE }.start()
    }

    private fun dismiss() {
        removeCallbacks(expire)
        banner.animate().cancel()
        banner.visibility = INVISIBLE
        banner.alpha = 1f
        words.text = null
    }

    fun clearAll() {
        dots.cancel()
        greeting.animate().cancel()
        greeting.visibility = INVISIBLE
        ink.clear()
        dismiss()
    }

    fun announceText(text: String) {
        if (targetId == null || !isAttachedToWindow || text.isBlank() || text.length > 8192) return
        finishConnecting()
        removeCallbacks(expire)
        banner.animate().cancel()
        words.text = text.trim()
        if (banner.visibility != VISIBLE) {
            banner.visibility = VISIBLE
            banner.alpha = 0f
            banner.translationY = -8*d
        }
        banner.animate().alpha(1f).translationY(0f).setDuration(140).start()
        postDelayed(expire,6500)
    }

    fun addGuide(items: List<GuideItem>) {
        if (targetId == null) return
        finishConnecting()
        for (item in items) {
            when (item.kind) {
                GuideKind.POINT, GuideKind.RIPPLE -> moveTo(item.x,item.y,item.kind == GuideKind.RIPPLE,100)
                GuideKind.TEXT -> Unit
                else -> ink.stroke(item)
            }
            item.text?.let { ink.caption(it, item.x.toFloat(), item.y.toFloat()) }
        }
    }

    fun captionAt(text: String) {
        if (targetId == null) return
        finishConnecting()
        ink.caption(text, pointer.cursor.x + 52*d, pointer.cursor.y + 17*d)
    }

    fun moveTo(x: Int,y: Int,press: Boolean,ms: Long) {
        if (targetId == null) return
        finishConnecting()
        pointer.move(x.toFloat(), y.toFloat(), press, ms)
    }

    override fun onDetachedFromWindow() {
        target(null,false)
        clearAll()
        super.onDetachedFromWindow()
    }
}
