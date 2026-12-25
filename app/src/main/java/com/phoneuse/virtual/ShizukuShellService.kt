package com.phoneuse.virtual

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Application
import android.app.Instrumentation
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Binder
import android.os.Build
import android.os.Parcel
import android.util.Log
import android.view.Surface
import com.phoneuse.BuildConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** The wire between [ShizukuLink] and the shell process Shizuku starts for this app. */
internal object ShizukuShellProtocol {
    const val DESCRIPTOR = "com.phoneuse.virtual.IShizukuShell"

    /** IBinder.FIRST_CALL_TRANSACTION: run one script and return its exit code and output. */
    const val TRANSACTION_EXEC = 1

    /** v0.0.84: a VirtualDisplay the app's own ImageReader receives frames from (surface in, display id out). */
    const val TRANSACTION_CREATE_DISPLAY = 2

    /** v0.0.84: release that display. */
    const val TRANSACTION_RELEASE_DISPLAY = 3

    /** v0.0.84: start a package on the app's own virtual display (the user's main screen keeps its app). */
    const val TRANSACTION_START_APP = 4

    /**
     * v0.0.88: inject input straight into the virtual display (Mika's ShellInputOps): MotionEvent / KeyEvent through
     * InputManager.injectInputEvent with the event's displayId set, instead of spawning an `input -d` process per
     * action (which took ~0.5-1 s each). One op code follows the display id; the reply is [INJECT_OK] or
     * [INJECT_FAILED] (the caller then runs the shell command as before).
     */
    const val TRANSACTION_INPUT = 5
    const val INPUT_TAP = 1
    const val INPUT_STROKE = 2
    const val INPUT_KEY = 3
    const val INPUT_TEXT = 4

    /**
     * v0.0.90: one live touch event from the PIP's direct-touch mode (Mika's ShellInputOps.sendTouchEvent): action
     * (MotionEvent masks), downTime, eventTime, pointer count, then the ids, xs and ys of every pointer down.
     */
    const val INPUT_TOUCH = 5
    const val TOUCH_MAX_POINTERS = 10
    const val INJECT_OK = 1
    const val INJECT_FAILED = 0

    /**
     * v0.0.90: a task ended — the apps left on the display are moved behind the main screen (kept) or closed (Mika's
     * finishDisplay / AppsAfterTask / SettleBehind). One display id in; kept count, closed count and a note out.
     */
    const val TRANSACTION_SETTLE_AFTER_TASK = 6

    /**
     * v0.0.90: resize the virtual display onto a new ImageReader surface (Mika's resizeDisplay): display id, surface,
     * width, height, dpi in; 1 when resized, 0 when refused (the old display stays).
     */
    const val TRANSACTION_RESIZE_DISPLAY = 7

    /** v0.0.90: how long the preview waits after its last size change before the display is resized (Mika: 180 ms). */
    const val RESIZE_DEBOUNCE_MS = 350L

    /**
     * v0.0.90: mute an app that runs on the virtual display while a task works (Mika's AppMuter / ShellAudioOps):
     * PLAY_AUDIO → deny before it starts, put back at the task's end (or at the next shell start after a crash).
     */
    const val TRANSACTION_AUDIO = 8
    const val AUDIO_MUTE = 1
    const val AUDIO_RESTORE = 2
    const val AUDIO_RESTORE_ALL = 3
    const val AUDIO_MODE = 4

    // InputManager.INJECT_INPUT_EVENT_MODE_* (hidden constants, values as in Mika's ShellService)
    const val INJECT_MODE_ASYNC = 0
    const val INJECT_MODE_WAIT_FOR_RESULT = 1
    const val INJECT_MODE_WAIT_FOR_FINISH = 2
    const val VIRTUAL_KEYBOARD = -1
    const val TAP_MS = 50L
    const val STROKE_MAX_MS = 10_000L

    /** v0.0.89: KEYCODE_PASTE (279) — the clipboard paste key sent into the background display for Korean / emoji text. */
    const val KEYCODE_PASTE = 279

    /** v0.0.89: how long the pasted text gets on the clipboard before the shell user puts the old clipboard back. */
    const val PASTE_SETTLE_MS = 150L

    /**
     * v0.0.89: whether [text] needs the clipboard path. KeyCharacterMap (and `input text`) only type ASCII — Korean,
     * emoji and other non-ASCII text have no key events, so the text goes on the clipboard and KEYCODE_PASTE is sent.
     */
    fun needsClipboard(text: String): Boolean = text.any { it.code > 0x7F }

    /** PowerManager.WAKE_REASON_APPLICATION (hidden constant) */
    const val WAKE_REASON_APPLICATION = 2

    /** How long to wait after waking our display group (while the main screen is off) before injecting. */
    const val WAKE_SETTLE_MS = 500L

    /** Results of [TRANSACTION_START_APP]. */
    const val APP_STARTED = 0
    const val APP_ERROR = -1

    /** The app is open (or the top task) on the user's main screen: starting it on the second display would take it away. */
    const val APP_IN_USE_ON_MAIN = -2
    const val APP_NOT_FOUND = -3

    /** Transaction Shizuku's server uses to ask a user service to end. */
    const val TRANSACTION_DESTROY = 16777115

    /** The same id as it is written in an AIDL file (older servers send this one). */
    const val TRANSACTION_DESTROY_AIDL = 16777114

    // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (several are hidden constants; values from the framework as used by Mika's
    // agent display, which runs on the same shell user).
    const val FLAG_PUBLIC = 1 shl 0
    const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    const val FLAG_TRUSTED = 1 shl 10
    const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    const val FLAG_OWN_FOCUS = 1 shl 14
    const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

    // WindowManager.DISPLAY_IME_POLICY_LOCAL
    const val IME_POLICY_LOCAL = 0

    // PowerManager.USER_ACTIVITY_EVENT_TOUCH
    const val EVENT_TOUCH = 2

    /**
     * Flags for a virtual display that apps can run on. The trusted ones (TRUSTED, OWN_DISPLAY_GROUP, ALWAYS_UNLOCKED,
     * OWN_FOCUS, STEAL_TOP_FOCUS_DISABLED) need the shell to hold ADD_TRUSTED_DISPLAY: a SecurityException retries
     * without them. STEAL_TOP_FOCUS_DISABLED keeps the user's main screen focus while an app starts on our display.
     *
     * v0.0.90 (Mika's ScreenOffFocus): [focusWindow] is for the tiny temporary display that holds a blank focusable
     * window while the main screen is off on Android 16+ — it must be allowed to take the top focus, so
     * STEAL_TOP_FOCUS_DISABLED is left out for it only; the task display always keeps the isolation.
     */
    fun displayFlags(sdk: Int, trusted: Boolean, focusWindow: Boolean = false): Int {
        var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
            FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
        if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            flags = flags or FLAG_TOUCH_FEEDBACK_DISABLED
            if (trusted) flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
        }
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && trusted) {
            flags = flags or FLAG_OWN_FOCUS
            if (!focusWindow) flags = flags or FLAG_STEAL_TOP_FOCUS_DISABLED
        }
        return flags
    }

    /** Only a missing permission (SecurityException, possibly inside an InvocationTargetException) retries untrusted. */
    fun deniedByPermission(t: Throwable): Boolean =
        generateSequence(t) { it.cause }.any { it is SecurityException }

    /** Pure rule (v0.0.88): MainScreen.isOnState — ON/VR/ON_SUSPEND are on, OFF/DOZE are off, anything else falls back. */
    fun mainDisplayStateOn(state: Int?): Boolean? = when (state) {
        android.view.Display.STATE_ON, android.view.Display.STATE_VR, android.view.Display.STATE_ON_SUSPEND -> true
        android.view.Display.STATE_OFF, android.view.Display.STATE_DOZE, android.view.Display.STATE_DOZE_SUSPEND -> false
        else -> null
    }

    /** Pure rule (v0.0.88): the settle wait (ms) before the next injection after waking our group, 0 when none. */
    fun settleWait(nowMs: Long, wokenAtMs: Long?, settleMs: Long = WAKE_SETTLE_MS): Long {
        if (wokenAtMs == null) return 0L
        return (wokenAtMs + settleMs - nowMs).coerceAtLeast(0L)
    }
}

/**
 * A system context for the shell process (uid 2000). System services check that the calling package belongs to the
 * calling uid, so the wrapper reports com.android.shell instead of this app's package. Shizuku starts this user
 * service with app_process; a plain user service may have no ActivityThread yet, so one is made when missing.
 */
private class ShellContext private constructor(base: Context) : ContextWrapper(base) {
    override fun getPackageName(): String = SHELL_PACKAGE
    override fun getOpPackageName(): String = SHELL_PACKAGE

    @Suppress("OVERRIDE_DEPRECATION")
    @SuppressLint("NewApi")
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(SHELL_UID).setPackageName(SHELL_PACKAGE).build()

    override fun getApplicationContext(): Context = this

    companion object {
        const val SHELL_PACKAGE = "com.android.shell"
        const val SHELL_UID = 2000

        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        fun create(): Context {
            val at = Class.forName("android.app.ActivityThread")
            val thread = runCatching { at.getMethod("currentActivityThread").invoke(null) }.getOrNull() ?: newActivityThread(at)
            val system = at.getDeclaredMethod("getSystemContext").invoke(thread) as Context
            val ctx = ShellContext(system)
            if (at.getDeclaredField("mInitialApplication").apply { isAccessible = true }.get(thread) == null) {
                runCatching {
                    val app = Instrumentation.newApplication(Application::class.java, ctx)
                    at.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(thread, app)
                }
            }
            return ctx
        }

        @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
        private fun newActivityThread(at: Class<*>): Any {
            val thread = at.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            at.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, thread)
            at.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(thread, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching {
                val cc = Class.forName("android.app.ConfigurationController")
                val internal = Class.forName("android.app.ActivityThreadInternal")
                val controller = cc.getDeclaredConstructor(internal).apply { isAccessible = true }.newInstance(thread)
                at.getDeclaredField("mConfigurationController").apply { isAccessible = true }.set(thread, controller)
            }
            runCatching {
                val abd = Class.forName("android.app.ActivityThread\$AppBindData")
                val data = abd.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                abd.getDeclaredField("appInfo").apply { isAccessible = true }
                    .set(data, ApplicationInfo().apply { packageName = SHELL_PACKAGE })
                at.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(thread, data)
            }
            return thread
        }
    }
}

/**
 * Runs inside Shizuku's user service: a process Shizuku starts as the shell user (uid 2000 when Shizuku was started
 * over adb, or root when it was started with su). Shizuku loads this class from the app's APK and calls it through
 * binder, so a script started here has exactly the identity the app's own ADB connection gave it — `input -d`,
 * `am start --display`, `screencap -d` and the permission script all work the same way.
 *
 * v0.0.84: it also holds the background VirtualDisplay (the structure of Mika's agent display, which runs on the
 * same shell user): the app hands in an ImageReader surface, the shell user creates a trusted public display with
 * it, and the app receives every frame straight from that display's compositor output (no screenshot command, up to
 * 10 fps). The display sleeps on its own when it is its own display group, so a periodic per-display user activity
 * keeps it awake without touching the user's screen.
 *
 * A plain [Binder] instead of an AIDL interface: only a few calls and Shizuku's fixed `destroy` are needed, and the
 * parcel layout is shared with [ShizukuLink] through [ShizukuShellProtocol].
 */
class ShizukuShellService : Binder() {

    private val displays = HashMap<Int, VirtualDisplay>()
    private val wakeJobs = HashMap<Int, ScheduledFuture<*>>()
    private val lock = Any()

    /** v0.0.90 (Mika's launchLock): app launches and the after-task settling take turns, never both at once. */
    private val launchLock = Any()

    /** v0.0.90 (Mika's DisplayOrientationWatch): the orientation the top task asked for, task id -> orientation. */
    private val requestedOrientations = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    @Volatile
    private var orientationWatch: DisplayOrientationWatch? = null

    /** v0.0.90 (Mika's kept): tasks of a finished task left behind the main screen, task id -> key and keep time. */
    private val kept = HashMap<Int, KeptTask>()
    private val myUser: Int = android.os.Process.myUid() / PER_USER_RANGE

    /** v0.0.90 (Mika's AudioMuteLedger): apps muted while on the virtual display → their PLAY_AUDIO mode before. */
    private val audioLedger by lazy { AudioMuteLedger(File("/data/local/tmp", "daisy_audio_mute")) }

    /** v0.0.90 (Mika's ScreenOffFocus): the blank focus window on a tiny display while the main screen is off (16+). */
    internal val screenOffFocus: ScreenOffFocus? by lazy {
        if (Build.VERSION.SDK_INT >= 36) ScreenOffFocus(
            ownDisplay = ::ownDisplay,
            mainOn = ::mainScreenOn,
            registerMainWatch = ::registerMainScreenWatch,
            openFocus = ::openFocusWindow,
        ) else null
    }

    init {
        // The shell service was killed while an app was muted: put the sound back first (Mika's recoverMuted).
        runCatching { recoverMuted() }
    }

    /** v0.0.88: when the main screen was off and this display's group was last woken (uptimeMillis), for the settle wait. */
    private val wokenAt = HashMap<Int, Long>()

    /** v0.0.88: the system's IPowerManager (per-display userActivity and wakeUpWithDisplayId). */
    @get:SuppressLint("PrivateApi")
    private val powerService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
            Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
        }.onFailure { Log.w(TAG, "power service unavailable: ${it.message}") }.getOrNull()
    }

    /** IPowerManager.userActivity(displayId, time, event, flags): ours only, never the default group's. */
    private val userActivityMethod: Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(
                arrayOf(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
            )
        }
    }

    /** IPowerManager.wakeUpWithDisplayId(time, reason, details, opPackageName, displayId): null on builds without it. */
    private val wakeWithDisplayMethod: Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "wakeUpWithDisplayId" && it.parameterTypes.contentEquals(
                arrayOf(Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, String::class.java, String::class.java, Int::class.javaPrimitiveType!!),
            )
        }.also { if (it == null) Log.i(TAG, "no wakeUpWithDisplayId: only periodic userActivity keeps the display awake") }
    }

    @get:SuppressLint("PrivateApi")
    private val inputManagerInstance: Any? by lazy {
        runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }.getOrNull()
            ?: runCatching { Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null) }.getOrNull()
    }

    private val context: Context by lazy { ShellContext.create() }

    private val displayManager: DisplayManager by lazy {
        // The DisplayManager(Context) constructor (hidden) binds to this context's package, which is the shell package.
        DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)
    }

    private val taskManager: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    private val wakeTimer by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "daisy-display-awake").apply { isDaemon = true } }
    }

    @Volatile
    private var wakeUnavailable = false

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        when (code) {
            ShizukuShellProtocol.TRANSACTION_EXEC -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val script = data.readString().orEmpty()
                val timeoutMs = data.readLong()
                val result = runScript(script, timeoutMs)
                reply?.writeNoException()
                reply?.writeInt(result.code)
                reply?.writeString(result.output)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_CREATE_DISPLAY -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val surface = Surface.CREATOR.createFromParcel(data)
                val width = data.readInt()
                val height = data.readInt()
                val dpi = data.readInt()
                val (id, message) = createDisplay(surface, width, height, dpi)
                reply?.writeNoException()
                reply?.writeInt(id)
                reply?.writeString(message)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_RELEASE_DISPLAY -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val id = data.readInt()
                val ok = releaseDisplay(id)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_START_APP -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val id = data.readInt()
                val pkg = data.readString().orEmpty()
                val result = startApp(id, pkg)
                reply?.writeNoException()
                reply?.writeInt(result)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_INPUT -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val id = data.readInt()
                val op = data.readInt()
                val (ok, reason) = when (op) {
                    ShizukuShellProtocol.INPUT_TAP -> sendTap(id, data.readInt(), data.readInt()) to ""
                    ShizukuShellProtocol.INPUT_STROKE -> sendStroke(
                        id, data.readInt(), data.readInt(), data.readInt(), data.readInt(), data.readLong(),
                    ) to ""
                    ShizukuShellProtocol.INPUT_KEY -> sendKey(id, data.readInt()) to ""
                    ShizukuShellProtocol.INPUT_TEXT -> sendText(id, data.readString().orEmpty()) to ""
                    ShizukuShellProtocol.INPUT_TOUCH -> {
                        val action = data.readInt()
                        val downTime = data.readLong()
                        val eventTime = data.readLong()
                        val n = data.readInt().coerceIn(0, ShizukuShellProtocol.TOUCH_MAX_POINTERS)
                        val ids = IntArray(n) { data.readInt() }
                        val xs = FloatArray(n) { data.readFloat() }
                        val ys = FloatArray(n) { data.readFloat() }
                        sendTouchEvent(id, action, downTime, eventTime, ids, xs, ys)
                    }
                    else -> false to "unknown input op $op"
                }
                reply?.writeNoException()
                reply?.writeInt(if (ok) ShizukuShellProtocol.INJECT_OK else ShizukuShellProtocol.INJECT_FAILED)
                // v0.0.94: the reason travels after the status int (empty when it worked) — see ShizukuLink.touch.
                reply?.writeString(reason)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_SETTLE_AFTER_TASK -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val id = data.readInt()
                val (keptCount, closedCount, note) = settleAfterTask(id)
                reply?.writeNoException()
                reply?.writeInt(keptCount)
                reply?.writeInt(closedCount)
                reply?.writeString(note)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_RESIZE_DISPLAY -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val id = data.readInt()
                val surface = Surface.CREATOR.createFromParcel(data)
                val width = data.readInt()
                val height = data.readInt()
                val dpi = data.readInt()
                val ok = resizeDisplay(id, surface, width, height, dpi)
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_AUDIO -> {
                data.enforceInterface(ShizukuShellProtocol.DESCRIPTOR)
                val op = data.readInt()
                reply?.writeNoException()
                if (op == ShizukuShellProtocol.AUDIO_MODE) {
                    val pkg = data.readString().orEmpty()
                    val user = data.readInt().takeIf { it >= 0 }
                    reply?.writeString(audioMode(pkg, user))
                } else {
                    val ok = when (op) {
                        ShizukuShellProtocol.AUDIO_MUTE -> {
                            val pkg = data.readString().orEmpty()
                            val user = data.readInt().takeIf { it >= 0 }
                            audioMuted(pkg, user, true)
                        }
                        ShizukuShellProtocol.AUDIO_RESTORE -> {
                            val pkg = data.readString().orEmpty()
                            val user = data.readInt().takeIf { it >= 0 }
                            restoreAudio(pkg, user)
                        }
                        ShizukuShellProtocol.AUDIO_RESTORE_ALL -> restoreAllAudio()
                        else -> false
                    }
                    reply?.writeInt(if (ok) 1 else 0)
                }
                return true
            }
            ShizukuShellProtocol.TRANSACTION_DESTROY,
            ShizukuShellProtocol.TRANSACTION_DESTROY_AIDL -> {
                // Release the virtual displays before the process goes, so no display is left behind.
                runCatching { synchronized(lock) { displays.keys.toList() }.forEach { releaseDisplay(it) } }
                // v0.0.90: the apps on the released display stop, so their mute goes back now (not at the next start).
                runCatching { screenOffFocus?.clear() }
                runCatching { restoreAllAudio() }
                // Reply first, then let the process end so Shizuku's removal call does not hang.
                reply?.writeNoException()
                Thread {
                    runCatching { Thread.sleep(50) }
                    exitProcess(0)
                }.apply { isDaemon = true }.start()
                return true
            }
            else -> return super.onTransact(code, data, reply, flags)
        }
    }

    /** Creates the public virtual display the app's ImageReader surface draws to. Returns (displayId, message). */
    private fun createDisplay(surface: Surface, width: Int, height: Int, dpi: Int): Pair<Int, String> {
        if (!surface.isValid) return -1 to "surface is not valid"
        if (width !in 1..4096 || height !in 1..4096 || dpi !in 72..1000) return -1 to "bad display size ${width}x$height/$dpi"
        val sdk = Build.VERSION.SDK_INT
        // v0.0.90: whether this display got the trusted flags (ScreenOffFocus applies only to a trusted display).
        var trusted = true
        val vd: VirtualDisplay = try {
            create(surface, width, height, dpi, ShizukuShellProtocol.displayFlags(sdk, trusted = true))
        } catch (t: Throwable) {
            if (!ShizukuShellProtocol.deniedByPermission(t)) {
                Log.e(TAG, "createVirtualDisplay failed", t)
                return -1 to (t.message ?: t.javaClass.simpleName)
            }
            // The shell lacks ADD_TRUSTED_DISPLAY on this build: retry with only the flags any uid may use.
            try {
                trusted = false
                create(surface, width, height, dpi, ShizukuShellProtocol.displayFlags(sdk, trusted = false))
            } catch (t2: Throwable) {
                Log.e(TAG, "createVirtualDisplay without trusted flags failed", t2)
                return -1 to (t2.message ?: t2.javaClass.simpleName)
            }
        }
        val id = vd.display.displayId
        if (id <= 0) {
            runCatching { vd.release() }
            return -1 to "no display id"
        }
        synchronized(lock) { displays[id] = vd }
        setFullscreen(id)
        setImePolicy(id)
        startAwake(id)
        ensureOrientationWatch()
        // v0.0.90 (Mika's ScreenOffFocus): on Android 16+ the main screen off can leave no focused window; the tiny
        // blank focus display keeps the system updating every display while the user's screen is dark.
        if (trusted) runCatching { screenOffFocus?.add(id) }
        Log.i(TAG, "virtual display $id is up (${width}x$height, ${dpi}dpi)")
        return id to ""
    }

    private fun create(surface: Surface, width: Int, height: Int, dpi: Int, flags: Int): VirtualDisplay =
        displayManager.createVirtualDisplay(NAME, width, height, dpi, surface, flags)

    /** Fullscreen windowing mode for our display only (a new display can default to freeform, shrinking apps). */
    private fun setFullscreen(id: Int) {
        val ok = runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            wm.javaClass.getMethod("setWindowingMode", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(wm, id, 1)
        }.isSuccess
        if (!ok) runCatching { exec("wm set-display-windowing-mode -d $id 1") }
    }

    /** Local IME policy: a keyboard focused on our display comes up there, never over the user's screen. */
    private fun setImePolicy(id: Int) {
        runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            wm.javaClass.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wm, id, ShizukuShellProtocol.IME_POLICY_LOCAL)
        }
    }

    /**
     * A display that is its own display group has its own sleep timer and injected touches do not count as user
     * activity: without a periodic userActivity the display sleeps and stops producing frames or taking taps. It is
     * reported for our display id only, so the user's own screen is never kept awake by this.
     *
     * v0.0.88 (Mika's DisplayAwake): with the main screen off the system also puts this group to sleep and userActivity
     * cannot wake it — the wakeUpWithDisplayId call does (our group only; the main screen stays dark).
     */
    private fun startAwake(id: Int) {
        if (wakeUnavailable) return
        val power = powerService ?: run { wakeUnavailable = true; return }
        val method: Method = userActivityMethod ?: run { wakeUnavailable = true; return }
        val job = runCatching {
            wakeTimer.scheduleWithFixedDelay({
                if (synchronized(lock) { id !in displays }) return@scheduleWithFixedDelay
                if (!mainScreenOn()) wakeDisplayGroup(id)
                else synchronized(lock) { wokenAt.remove(id) }
                runCatching {
                    method.invoke(power, id, android.os.SystemClock.uptimeMillis(), ShizukuShellProtocol.EVENT_TOUCH, 0)
                }
            }, 0, WAKE_PERIOD_MS, TimeUnit.MILLISECONDS)
        }.getOrNull()
        if (job != null) synchronized(lock) { wakeJobs[id] = job }
    }

    /** Whether the user's main screen (display 0) is on, by its own Display state (Mika's MainScreen). */
    private fun mainScreenOn(): Boolean {
        val state = runCatching { displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state }.getOrNull()
        return ShizukuShellProtocol.mainDisplayStateOn(state) ?: runCatching {
            val pm = context.getSystemService(android.os.PowerManager::class.java)
            pm?.isInteractive ?: true
        }.getOrDefault(true)
    }

    /** Wakes only our display's group (wakeUpWithDisplayId); the main screen is left alone. */
    private fun wakeDisplayGroup(id: Int): Boolean {
        val power = powerService ?: return false
        val method = wakeWithDisplayMethod ?: return false
        val ok = runCatching {
            method.invoke(power, android.os.SystemClock.uptimeMillis(), ShizukuShellProtocol.WAKE_REASON_APPLICATION, "daisy:wake", ShellContext.SHELL_PACKAGE, id)
            true
        }.getOrDefault(false)
        if (ok) synchronized(lock) { wokenAt.putIfAbsent(id, android.os.SystemClock.uptimeMillis()) }
        return ok
    }

    /**
     * Before injecting into or starting an app on [id]: with the main screen off, wake our group and wait out the
     * settle time (about 300-450 ms on the phone, 500 ms here) so the display accepts the input.
     */
    private fun awakeBeforeUse(id: Int) {
        if (id <= 0 || synchronized(lock) { id !in displays }) return
        if (mainScreenOn()) {
            synchronized(lock) { wokenAt.remove(id) }
            return
        }
        val at = synchronized(lock) { wokenAt[id] } ?: (if (wakeDisplayGroup(id)) synchronized(lock) { wokenAt[id] } else return)
        val wait = ShizukuShellProtocol.settleWait(android.os.SystemClock.uptimeMillis(), at)
        if (wait > 0) android.os.SystemClock.sleep(wait)
    }

    // ------------------------------------------------------------------------------------------------
    // v0.0.88: input injection (Mika's ShellInputOps): the event's own displayId + InputManager.injectInputEvent
    // ------------------------------------------------------------------------------------------------

    private fun ownDisplay(id: Int): Boolean = synchronized(lock) { id in displays }

    private fun inject(event: android.view.InputEvent, displayId: Int, waitForFinish: Boolean = false): Boolean =
        injectError(event, displayId, waitForFinish) == null

    /**
     * v0.0.94: the same injection as [inject], but says why it failed (null when it went through): a missing
     * InputManager, an injectInputEvent that answered false, or the exception it threw. The direct-touch stream
     * carries this back to the card so a refused touch is visible instead of disappearing.
     */
    private fun injectError(event: android.view.InputEvent, displayId: Int, waitForFinish: Boolean = false): String? = try {
        awakeBeforeUse(displayId)
        event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
        val manager = inputManagerInstance ?: return "no InputManager"
        val mode = when {
            waitForFinish -> ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_FINISH
            event is android.view.KeyEvent -> ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_RESULT
            else -> ShizukuShellProtocol.INJECT_MODE_ASYNC
        }
        val ok = manager.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
            .invoke(manager, event, mode) as Boolean
        if (ok) null else "injectInputEvent=false mode=$mode"
    } catch (t: Throwable) {
        val cause = t.cause ?: t
        Log.w(TAG, "injectInputEvent failed: ${cause.javaClass.simpleName} ${cause.message.orEmpty().take(80)}")
        "inject ${cause.javaClass.simpleName}: ${cause.message.orEmpty().take(70)}"
    }

    /** Targeted injection to the top task's own uid (Android 13+): keys follow the input focus, not the displayId. */
    private fun injectTo(event: android.view.InputEvent, displayId: Int, targetUid: Int): Boolean = try {
        awakeBeforeUse(displayId)
        event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
        val manager = inputManagerInstance ?: return false
        manager.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(manager, event, ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_FINISH, targetUid) as Boolean
    } catch (t: Throwable) {
        false
    }

    /** All tasks on [displayId], newest first, from IActivityTaskManager.getTasks. */
    private fun tasksOn(displayId: Int): List<Any> {
        val methods = taskManager.javaClass.methods.filter { it.name == "getTasks" }
        val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
        val tasks = (if (withDisplay != null) withDisplay.invoke(taskManager, 30, false, false, displayId)
        else methods.first { it.parameterTypes.size == 3 }.invoke(taskManager, 30, false, false)) as List<*>
        val info = Class.forName("android.app.TaskInfo")
        val displayField = info.getField("displayId")
        return tasks.filterNotNull().filter { displayField.getInt(it) == displayId }
    }

    /** The uid that owns the top task's activity on [displayId] (target of a key or text event), or null. */
    @SuppressLint("PrivateApi")
    private fun topTaskUid(displayId: Int): Int? = try {
        val info = Class.forName("android.app.TaskInfo")
        val task = tasksOn(displayId).firstOrNull() ?: return null
        val top = info.getField("topActivity").get(task) as? ComponentName ?: return null
        val userId = info.getField("userId").getInt(task)
        val pm = context.packageManager
        (pm.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(pm, top.packageName, 0, userId) as Int).takeIf { it >= 0 }
    } catch (t: Throwable) {
        null
    }

    private fun sendTap(displayId: Int, x: Int, y: Int): Boolean {
        if (!ownDisplay(displayId)) return false
        val now = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0)
        val up = android.view.MotionEvent.obtain(now, now + ShizukuShellProtocol.TAP_MS, android.view.MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0)
        return try {
            down.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            up.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            inject(down, displayId) && (inject(up, displayId) || inject(up, displayId))
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    /** A straight-line stroke from (x1, y1) to (x2, y2) paced like a finger (a point every ~16 ms over [durationMs]). */
    private fun sendStroke(displayId: Int, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
        if (!ownDisplay(displayId)) return false
        val dur = durationMs.coerceIn(50L, ShizukuShellProtocol.STROKE_MAX_MS)
        val steps = (dur / 16L).toInt().coerceIn(2, 60)
        val down = android.os.SystemClock.uptimeMillis()
        fun event(t: Long, action: Int, px: Float, py: Float): android.view.MotionEvent {
            val props = android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER }
            val coords = android.view.MotionEvent.PointerCoords().apply { x = px; y = py; pressure = 1f; size = 1f }
            return android.view.MotionEvent.obtain(down, down + t, action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        fun send(i: Int, action: Int): Boolean {
            val frac = i / steps.toFloat()
            val t = (dur * frac).toLong()
            val wait = down + t - android.os.SystemClock.uptimeMillis()
            if (wait > 0) android.os.SystemClock.sleep(wait)
            val e = event(t, action, x1 + (x2 - x1) * frac, y1 + (y2 - y1) * frac)
            return try { inject(e, displayId) } finally { e.recycle() }
        }
        if (!send(0, android.view.MotionEvent.ACTION_DOWN)) return false
        for (i in 1 until steps) send(i, android.view.MotionEvent.ACTION_MOVE)
        return send(steps, android.view.MotionEvent.ACTION_UP) || send(steps, android.view.MotionEvent.ACTION_UP)
    }

    /**
     * v0.0.90 (Mika's ShellInputOps.sendTouchEvent): one live touch event streamed from the PIP's direct-touch
     * mode — a tap, a scroll, a two-finger pinch as the finger moves. The action is the Android MotionEvent action
     * (DOWN / POINTER_DOWN / MOVE / POINTER_UP / UP / CANCEL with the pointer index), [pointerIds] are the slot ids,
     * [xs]/[ys] the display's logical pixels. Release and cancel are waited for; moves go on asynchronously.
     */
    private fun sendTouchEvent(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
    ): Pair<Boolean, String> {
        if (!ownDisplay(displayId)) return false to "display $displayId not ours"
        val n = pointerIds.size
        if (n !in 1..ShizukuShellProtocol.TOUCH_MAX_POINTERS || xs.size != n || ys.size != n) {
            return false to "bad pointer arrays n=$n xs=${xs.size} ys=${ys.size}"
        }
        if (pointerIds.any { it !in 0..31 } || pointerIds.toSet().size != n) return false to "bad pointer ids ${pointerIds.toList()}"
        if (xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) return false to "non-finite coordinates"
        val masked = action and android.view.MotionEvent.ACTION_MASK
        val allowed = setOf(
            android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_MOVE, android.view.MotionEvent.ACTION_CANCEL,
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_POINTER_UP,
        )
        if (masked !in allowed) return false to "bad action $action"
        if (action and (android.view.MotionEvent.ACTION_MASK or android.view.MotionEvent.ACTION_POINTER_INDEX_MASK).inv() != 0) {
            return false to "bad action bits $action"
        }
        val actionIndex = (action and android.view.MotionEvent.ACTION_POINTER_INDEX_MASK) ushr android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT
        val validPointers = when (masked) {
            android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP -> n == 1 && actionIndex == 0
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_POINTER_UP -> n >= 2 && actionIndex < n
            else -> actionIndex == 0
        }
        if (!validPointers) return false to "bad pointer count n=$n index=$actionIndex action=$masked"
        val now = android.os.SystemClock.uptimeMillis()
        val safeEventTime = if (eventTime > 0L) eventTime.coerceAtMost(now) else now
        val safeDownTime = if (downTime > 0L) downTime.coerceAtMost(safeEventTime) else safeEventTime
        val props = Array(n) { i ->
            android.view.MotionEvent.PointerProperties().apply {
                id = pointerIds[i]
                toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(n) { i ->
            val released = masked == android.view.MotionEvent.ACTION_UP || masked == android.view.MotionEvent.ACTION_CANCEL ||
                (masked == android.view.MotionEvent.ACTION_POINTER_UP && i == actionIndex)
            android.view.MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = if (released) 0f else 1f
                size = 1f
            }
        }
        val ev = android.view.MotionEvent.obtain(
            safeDownTime, safeEventTime, action, n, props, coords, 0, 0, 1f, 1f, 0, 0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN, 0,
        ) ?: return false to "MotionEvent.obtain returned null"
        return try {
            // Lifting and cancel are handled before control returns; moves keep going asynchronously.
            val error = injectError(ev, displayId, waitForFinish = masked == android.view.MotionEvent.ACTION_UP || masked == android.view.MotionEvent.ACTION_CANCEL)
            if (error == null) true to "" else false to error
        } finally {
            ev.recycle()
        }
    }

    /** A key press on the display's top task (targeted by uid when known); false when nothing took it. */
    private fun sendKey(displayId: Int, keyCode: Int): Boolean {
        if (!ownDisplay(displayId)) return false
        val now = android.os.SystemClock.uptimeMillis()
        val down = android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0, 0, ShizukuShellProtocol.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD)
        val up = android.view.KeyEvent.changeAction(down, android.view.KeyEvent.ACTION_UP)
        return try {
            val uid = topTaskUid(displayId)
            if (uid != null) {
                injectTo(down, displayId, uid) && (injectTo(up, displayId, uid) || injectTo(up, displayId, uid))
            } else {
                inject(down, displayId) && (inject(up, displayId) || inject(up, displayId))
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * ASCII text as keyboard events (KeyCharacterMap.VIRTUAL_KEYBOARD) into the display's top task; false when the
     * text has a character the map cannot type (Korean and other IME text) so the caller keeps the shell command.
     *
     * v0.0.89 ("백그라운드 입력 오류로 이름을 입력하지 못해"): Korean / emoji / other non-ASCII text cannot be typed by a
     * key map — nor by `input text`, which uses the same map — so that text goes on the clipboard as the shell user
     * and KEYCODE_PASTE (279) is sent into the display instead ([pasteText]).
     */
    private fun sendText(displayId: Int, text: String): Boolean {
        if (!ownDisplay(displayId) || text.isEmpty()) return false
        if (ShizukuShellProtocol.needsClipboard(text)) return pasteText(displayId, text)
        val events = try {
            android.view.KeyCharacterMap.load(ShizukuShellProtocol.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        } catch (t: Throwable) {
            null
        } ?: return false
        if (events.isEmpty()) return false
        val uid = topTaskUid(displayId)
        for (e in events) {
            e.source = android.view.InputDevice.SOURCE_KEYBOARD
            val sent = if (uid != null) injectTo(e, displayId, uid) else inject(e, displayId, waitForFinish = true)
            if (!sent) return false
        }
        return true
    }

    /**
     * v0.0.89: the Korean / emoji text path — the clipboard gets [text] as the shell user, KEYCODE_PASTE (279) is
     * injected into the display's focused field, and the old clipboard text is put back after 150 ms.
     */
    private fun pasteText(displayId: Int, text: String): Boolean {
        val saved = shellClipboardText()
        if (!shellSetClipboard(text)) return false
        var ok = sendKey(displayId, ShizukuShellProtocol.KEYCODE_PASTE)
        // The paste key through the shell command when the direct injection did not take, and then Ctrl+V.
        if (!ok) runCatching { ok = exec("input -d $displayId keyevent ${ShizukuShellProtocol.KEYCODE_PASTE}") == 0 }
        if (!ok) runCatching { ok = exec("input -d $displayId keycombination 113 50") == 0 }
        runCatching { Thread.sleep(ShizukuShellProtocol.PASTE_SETTLE_MS) }
        if (saved != null) shellSetClipboard(saved)
        return ok
    }

    /**
     * v0.0.89: the clipboard service called directly as the shell user. The context's own ClipboardManager would use
     * the base context's "android" package and be refused by checkPackage(uid 2000, "android").
     */
    @get:SuppressLint("PrivateApi")
    private val clipboardService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "clipboard")
                ?: return@runCatching null
            Class.forName("android.content.IClipboard\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        }.onFailure { Log.w(TAG, "clipboard service unavailable: ${it.message}") }.getOrNull()
    }

    /** v0.0.89: IClipboard.setPrimaryClip(text) as com.android.shell — the arguments fitted to this Android's overload. */
    private fun shellSetClipboard(text: String): Boolean {
        val service = clipboardService ?: return false
        val clip = android.content.ClipData.newPlainText("daisy", text)
        val methods = service.javaClass.methods
            .filter { it.name == "setPrimaryClip" && it.parameterTypes.firstOrNull() == android.content.ClipData::class.java }
            .sortedBy { it.parameterCount }
        for (m in methods) {
            if (runCatching { m.invoke(service, *clipboardArgs(m, clip)) }.isSuccess) return true
        }
        return false
    }

    /** v0.0.89: the text on the clipboard now (as the shell user), to put back after the paste; null when unreadable. */
    private fun shellClipboardText(): String? {
        val service = clipboardService ?: return null
        val m = service.javaClass.methods.firstOrNull {
            it.name == "getPrimaryClip" && it.parameterTypes.firstOrNull() == String::class.java
        } ?: return null
        val clip = runCatching { m.invoke(service, *clipboardArgs(m, null)) as? android.content.ClipData }.getOrNull() ?: return null
        val item = runCatching { clip.getItemAt(0) }.getOrNull() ?: return null
        return runCatching { item.text?.toString() ?: item.coerceToText(context)?.toString() }.getOrNull()
    }

    /** Fits the call's argument list to the hidden interface's overload: ClipData, (package, attribution), userId, deviceId. */
    private fun clipboardArgs(m: Method, clip: android.content.ClipData?): Array<Any?> {
        val out = ArrayList<Any?>()
        var strings = 0
        for (t in m.parameterTypes) {
            out += when (t) {
                android.content.ClipData::class.java -> clip
                String::class.java -> if (strings++ == 0) ShellContext.SHELL_PACKAGE else null
                Int::class.javaPrimitiveType, Integer::class.java -> 0
                Boolean::class.javaPrimitiveType -> false
                else -> null
            }
        }
        return out.toTypedArray()
    }

    private fun releaseDisplay(id: Int): Boolean {
        synchronized(lock) { wakeJobs.remove(id)?.cancel(false); wokenAt.remove(id) }
        // v0.0.90: the orientation watch (a binder listener + thread) goes with the last display.
        val (vd, watch) = synchronized(lock) {
            val removed = displays.remove(id)
            removed to (if (displays.isEmpty()) orientationWatch.also { orientationWatch = null } else null)
        }
        watch?.close()
        if (watch != null) requestedOrientations.clear()
        runCatching { screenOffFocus?.remove(id) }
        if (vd != null) runCatching { vd.release() }
        return vd != null
    }

    // ------------------------------------------------------------------------------------------------
    // v0.0.90: sound of apps on the virtual display (Mika's AppMuter / AudioMuteLedger / ShellAudioOps)
    // ------------------------------------------------------------------------------------------------

    private fun appops(verb: String, packageName: String, user: Int?, mode: String? = null): Pair<Int, String> {
        val u = (user ?: myUser).toString()
        val cmd = if (mode == null) "appops $verb --user $u $packageName PLAY_AUDIO"
        else "appops $verb --user $u $packageName PLAY_AUDIO $mode"
        val r = runScript(cmd, 8_000)
        return r.code to r.output
    }

    /** Mutes [packageName]'s PLAY_AUDIO (deny), remembering its mode before in the ledger; false when refused. */
    private fun audioMuted(packageName: String, user: Int?, muted: Boolean): Boolean = synchronized(audioLedger) {
        if (packageName.isBlank()) return false
        val key = AppAudioKey.of(packageName, user)
        if (muted) {
            if (packageName == ShellContext.SHELL_PACKAGE || packageName == BuildConfig.APPLICATION_ID) return false
            if (!audioLedger.contains(key)) {
                val (code, out) = appops("get", packageName, user)
                if (code != 0) return false
                audioLedger.put(key, AudioMuteLedger.parseSetMode(out) ?: "default")
            }
            appops("set", packageName, user, AudioMuteLedger.MUTED_MODE).first == 0
        } else {
            val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(audioLedger[key]))
            if (ok) audioLedger.remove(key)
            ok
        }
    }

    /** Puts back one app's sound and removes it from the ledger when the write went through. */
    private fun restoreAudio(packageName: String, user: Int?): Boolean = synchronized(audioLedger) {
        val key = AppAudioKey.of(packageName, user)
        val ok = restoreAudioMode(packageName, user, AudioMuteLedger.restoreMode(audioLedger[key]))
        if (ok) audioLedger.remove(key)
        ok
    }

    private fun restoreAudioMode(packageName: String, user: Int?, mode: String): Boolean {
        val set = appops("set", packageName, user, mode).first == 0
        if (set) return true
        // Some builds refuse shell writes of AppOps: if reading back shows the mode is already what it should be, ok.
        val (code, output) = appops("get", packageName, user)
        return code == 0 && AudioMuteLedger.readMode(output) == mode
    }

    /** Restores every muted app in the ledger; returns true when nothing is left. */
    private fun restoreAllAudio(): Boolean = synchronized(audioLedger) {
        audioLedger.restoreAll restore@{ key, mode ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@restore true
            restoreAudioMode(pkg, user, mode)
        }
    }

    private fun recoverMuted() {
        if (audioLedger.isEmpty()) return
        Log.i(TAG, "recovering ${audioLedger.packages().size} muted app(s)")
        audioLedger.restoreAll restore@{ key, mode ->
            val (pkg, user) = AppAudioKey.parse(key) ?: return@restore true
            restoreAudioMode(pkg, user, mode)
        }
    }

    private fun audioMode(packageName: String, user: Int?): String? {
        val (code, out) = appops("get", packageName, user)
        return if (code == 0) AudioMuteLedger.parseSetMode(out) ?: "default" else null
    }

    // ------------------------------------------------------------------------------------------------
    // v0.0.90: blank focus window while the main screen is off (Mika's ScreenOffFocus)
    // ------------------------------------------------------------------------------------------------

    /** Calls [onChange] when the main screen (display 0) turns on or off — other groups waking do not count. */
    internal fun registerMainScreenWatch(handler: android.os.Handler, onChange: () -> Unit): () -> Unit {
        val defaultDisplay = android.view.Display.DEFAULT_DISPLAY
        val listener = object : DisplayManager.DisplayListener {
            private var last = runCatching { displayManager.getDisplay(defaultDisplay)?.state }.getOrNull()
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != defaultDisplay) return
                val now = runCatching { displayManager.getDisplay(defaultDisplay)?.state }.getOrNull()
                if (now != last) {
                    last = now
                    onChange()
                }
            }
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
        }
        return if (runCatching { displayManager.registerDisplayListener(listener, handler) }.isSuccess) {
            { runCatching { displayManager.unregisterDisplayListener(listener) } }
        } else {
            {}
        }
    }

    /**
     * Opens the tiny temporary display (120x160) holding a blank focusable window of this app ([ScreenOffFocusActivity])
     * while the main screen is off (Mika's ScreenOffFocus.open). Returns how to close it, or null when this build
     * refuses another virtual display — the task display keeps working as it is.
     */
    private fun openFocusWindow(): AutoCloseable? {
        val reader = ImageReader.newInstance(120, 160, PixelFormat.RGBA_8888, 2)
        try {
            val flags = ShizukuShellProtocol.displayFlags(Build.VERSION.SDK_INT, trusted = true, focusWindow = true)
            val vd = displayManager.createVirtualDisplay(ScreenOffFocus.NAME, 120, 160, 160, reader.surface, flags)
            try {
                val id = vd.display.displayId
                if (id <= android.view.Display.DEFAULT_DISPLAY || mainScreenOn()) {
                    runCatching { vd.release() }
                    runCatching { reader.close() }
                    return null
                }
                val page = Intent().setClassName(BuildConfig.APPLICATION_ID, ScreenOffFocusActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle()
                val started = runCatching {
                    val start = taskManager.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size == 12 }
                    (start.invoke(taskManager, null, ShellContext.SHELL_PACKAGE, null, page, null, null, null, 0, 0, null, options, -2) as Int) >= 0
                }.getOrDefault(false)
                if (!started) {
                    runCatching { vd.release() }
                    runCatching { reader.close() }
                    return null
                }
                return AutoCloseable {
                    try { runCatching { vd.release() } } finally { runCatching { reader.close() } }
                }
            } catch (t: Throwable) {
                runCatching { vd.release() }
                runCatching { reader.close() }
                throw t
            }
        } catch (t: Throwable) {
            runCatching { reader.close() }
            throw t
        }
    }

    /**
     * v0.0.90 (Mika's ShellService.resizeDisplay): resize the virtual display onto a new surface (the app's new
     * ImageReader), release the old surface; on any failure put the old size and surface back and say no.
     */
    private fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean = synchronized(lock) {
        val vd = displays[displayId] ?: return@synchronized false
        if (width !in 1..4096 || height !in 1..4096 || dpi !in 72..1000 || !surface.isValid) return@synchronized false
        val old = android.util.DisplayMetrics().also { vd.display.getRealMetrics(it) }
        val oldMode = vd.display.mode
        val oldSurface = vd.surface
        try {
            vd.resize(width, height, dpi)
            vd.surface = surface
            oldSurface?.release()
            Log.i(TAG, "virtual display $displayId resized to ${width}x$height ${dpi}dpi")
            true
        } catch (e: Exception) {
            runCatching {
                vd.resize(oldMode.physicalWidth, oldMode.physicalHeight, old.densityDpi)
                vd.surface = oldSurface
            }
            Log.w(TAG, "resizeDisplay failed", e)
            false
        }
    }

    // ------------------------------------------------------------------------------------------------
    // v0.0.90: orientation watch (Mika's DisplayOrientationWatch / freezeDisplayRotation)
    // ------------------------------------------------------------------------------------------------

    /**
     * STEAL_TOP_FOCUS_DISABLED keeps the main screen's focus, but on some builds the system then no longer honours a
     * background activity's rotation request. With a display up, start the watch that only corrects our own display.
     */
    private fun ensureOrientationWatch() {
        if (Build.VERSION.SDK_INT < 34) return
        if (synchronized(lock) { orientationWatch != null }) return
        val watch = runCatching {
            DisplayOrientationWatch(
                taskManager = taskManager,
                active = { synchronized(lock) { displays.isNotEmpty() } },
                onRequestedOrientation = { taskId, orientation -> requestedOrientations[taskId] = orientation },
                onTaskRemoved = { taskId -> requestedOrientations.remove(taskId) },
                sync = ::syncDisplayOrientations,
            )
        }.onFailure { Log.w(TAG, "display orientation watcher unavailable", it) }.getOrNull() ?: return
        val spare = synchronized(lock) {
            if (orientationWatch == null && displays.isNotEmpty()) {
                orientationWatch = watch
                null
            } else watch
        }
        spare?.close()
    }

    /**
     * Per display on top task: freeze our display to the rotation the app's window wants (Mika's
     * syncDisplayOrientations). Outside the lock: task queries, reflection and the `wm` fallback do not block
     * creating or releasing displays.
     */
    @SuppressLint("PrivateApi")
    private fun syncDisplayOrientations() {
        val ours = synchronized(lock) { displays.toMap() }
        if (ours.isEmpty()) return
        val info = Class.forName("android.app.TaskInfo")
        val top = allTasks().groupBy { info.getField("displayId").getInt(it) }
        for ((id, vd) in ours) runCatching {
            val task = top[id]?.firstOrNull() ?: return@runCatching
            val taskId = info.getField("taskId").getInt(task)
            val compat = runCatching { info.getField("appCompatTaskInfo").get(task) }.getOrNull() ?: task
            val cls = compat.javaClass
            // From Android 15 there is an explicit letterbox flag; on 14 the sizes are only filled in some modes.
            if (runCatching { cls.getField("topActivityBoundsLetterboxed").getBoolean(compat) }.getOrDefault(true).not()) return@runCatching
            val width = runCatching { cls.getField("topActivityLetterboxWidth").getInt(compat) }.getOrDefault(0)
            val height = runCatching { cls.getField("topActivityLetterboxHeight").getInt(compat) }.getOrDefault(0)
            val display = vd.display
            val mode = display.mode
            val rotation = DisplayOrientation.rotation(
                mode.physicalWidth, mode.physicalHeight, display.rotation, width, height,
                requestedOrientations[taskId] ?: android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            ) ?: return@runCatching
            // The display may have been released since the snapshot.
            if (!ownDisplay(id)) return@runCatching
            val ok = runCatching {
                val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
                val method = wm.javaClass.methods.first { it.name == "freezeDisplayRotation" }
                if (method.parameterTypes.size == 3) method.invoke(wm, id, rotation, "daisy") else method.invoke(wm, id, rotation)
            }.isSuccess
            if (!ok) exec("wm user-rotation -d $id lock $rotation")
        }.onFailure { Log.w(TAG, "orientation sync failed on display $id", it) }
    }

    // ------------------------------------------------------------------------------------------------
    // v0.0.90: after a task (Mika's finishDisplay / AppsAfterTask / SettleBehind / kept / resumeKept)
    // ------------------------------------------------------------------------------------------------

    /** All tasks on every display (the getTasks overload with INVALID_DISPLAY does not filter by display). */
    private fun allTasks(): List<Any> {
        val methods = taskManager.javaClass.methods.filter { it.name == "getTasks" }
        val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
        val tasks = (if (withDisplay != null) withDisplay.invoke(taskManager, 30, false, false, -1)
        else methods.first { it.parameterTypes.size == 3 }.invoke(taskManager, 30, false, false)) as List<*>
        return tasks.filterNotNull()
    }

    private fun packagesOf(task: Any): List<String> {
        val info = Class.forName("android.app.TaskInfo")
        val out = LinkedHashSet<String>()
        for (field in listOf("topActivity", "baseActivity")) {
            (runCatching { info.getField(field).get(task) }.getOrNull() as? ComponentName)?.packageName?.let { out += it }
        }
        (runCatching { info.getField("baseIntent").get(task) }.getOrNull() as? Intent)?.let { i ->
            (i.component?.packageName ?: i.`package`)?.let { out += it }
        }
        return out.toList()
    }

    /** The packages of this shell user that belong to Daisy itself — their pages close with the display. */
    private val ownPackages: Set<String> by lazy {
        runCatching { context.packageManager.getPackagesForUid(android.os.Process.myUid())?.toSet() }.getOrNull().orEmpty()
    }

    /** An internal snapshot of the first phase: what was moved, closed, and notes. */
    private class Sorting(
        val moved: MutableList<AppsAfterTask.Fate>,
        val closed: MutableList<String>,
        val notes: MutableSet<String>,
        val hidden: Set<Int>,
    )

    private enum class Behind { OK, HIDDEN, UNSUPPORTED }

    /**
     * v0.0.90 (Mika's finishDisplay, without releasing the display): when a task ends, decide for every task left on
     * [displayId] — keep (move behind the main screen, so it waits in Recents at the page the task reached) or close
     * (playing audio now, own/non-app pages) — move the kept ones behind, wait until they are really out of sight
     * ([SettleBehind]), send the ones still in front back to close. Returns (kept count, closed count, note).
     */
    private fun settleAfterTask(displayId: Int): Triple<Int, Int, String> {
        val sorting = synchronized(launchLock) {
            if (!ownDisplay(displayId)) return Triple(0, 0, "no such display")
            sortAndMove(displayId)
        }
        val settled = settleBehind(sorting.moved.mapTo(LinkedHashSet()) { it.task.id })
        val (keptCount, closedCount) = synchronized(launchLock) { closeOut(displayId, sorting, settled) }
        // v0.0.90 (Mika's AppMuter): the task is over — put the sound of every app muted on the display back.
        runCatching { restoreAllAudio() }
        val note = sorting.notes.joinToString("; ")
        Log.i(TAG, "after task on $displayId: " + AppsAfterTask.diagnosticsLine(keptCount, sorting.closed, note.ifEmpty { null }))
        return Triple(keptCount, closedCount, note)
    }

    /** First phase: decide and move the kept tasks behind the main screen (Mika's sortAndMove). */
    private fun sortAndMove(displayId: Int): Sorting {
        val closed = ArrayList<String>()
        val notes = LinkedHashSet<String>()
        val moved = ArrayList<AppsAfterTask.Fate>()
        val hidden = HashSet<Int>()
        try {
            val playing = playingUids()
            if (playing == null) notes += AppsAfterTask.NOTE_PLAYBACK_UNKNOWN
            val rows = tasksOn(displayId)
            val idField = Class.forName("android.app.TaskInfo").getField("taskId")
            val byId = rows.associateBy { idField.getInt(it) }
            val fates = AppsAfterTask.decide(rows.map { afterTaskRow(it, playing) }, emptySet(), emptySet())
            var supported = true
            for (f in fates) {
                if (!f.keep) {
                    closed += AppsAfterTask.closedEntry(f)
                    continue
                }
                if (!supported) {
                    closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.MoveUnsupported))
                    continue
                }
                when (keepBehind(byId.getValue(f.task.id))) {
                    Behind.OK -> moved += f
                    Behind.HIDDEN -> {
                        moved += f
                        hidden += f.task.id
                    }
                    Behind.UNSUPPORTED -> {
                        supported = false
                        notes += AppsAfterTask.NOTE_MOVE_UNSUPPORTED
                        closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.MoveUnsupported))
                    }
                }
            }
            // One that starts playing after the move (not marked keep) goes back to close with the display.
            val playingNow = if (moved.isEmpty()) null else playingUids()
            val nowLoud = moved.map { f -> AppsAfterTask.recheck(f, taskRow(f.task.id)?.let { playingIn(it, playingNow) }) }.filter { !it.keep }
            for (f in nowLoud) {
                sendBackToClose(f.task.id, displayId)
                moved.removeAll { it.task.id == f.task.id }
                closed += AppsAfterTask.closedEntry(f)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "after task: cannot inspect tasks", t)
            notes += "error ${t.javaClass.simpleName}"
        }
        return Sorting(moved, closed, notes, hidden)
    }

    private fun taskRow(taskId: Int): Any? {
        val idField = Class.forName("android.app.TaskInfo").getField("taskId")
        return runCatching { allTasks().firstOrNull { idField.getInt(it) == taskId } }.getOrNull()
    }

    /** One task in the form [AppsAfterTask.decide] takes: keys, ordinary app page?, ours?, playing now?. */
    private fun afterTaskRow(t: Any, playing: Map<Int, Set<String>>?): AppsAfterTask.Task {
        val info = Class.forName("android.app.TaskInfo")
        val user = runCatching { info.getField("userId").getInt(t) }.getOrDefault(myUser)
        val pkgs = packagesOf(t).distinct()
        val type = runCatching { info.getField("topActivityType").getInt(t) }.getOrNull()
        return AppsAfterTask.Task(
            id = info.getField("taskId").getInt(t),
            keys = pkgs.map { AppsAfterTask.keyOf(it, user, myUser) },
            standard = type == null || type == ACTIVITY_TYPE_UNDEFINED || type == ACTIVITY_TYPE_STANDARD,
            own = pkgs.any { it in ownPackages && it != ShellContext.SHELL_PACKAGE },
            playing = playingIn(t, playing),
            muted = false,
        )
    }

    /** Is this task's app (same user) playing audio now? Null when playback could not be read. */
    private fun playingIn(task: Any, playing: Map<Int, Set<String>>?): Boolean? {
        playing ?: return null
        val info = Class.forName("android.app.TaskInfo")
        val user = runCatching { info.getField("userId").getInt(task) }.getOrNull()
        val pkgs = packagesOf(task)
        return playing.any { (uid, owners) -> (user == null || uid / PER_USER_RANGE == user) && pkgs.any { it in owners } }
    }

    /**
     * Who is playing audio right now: uid -> packages. Asked from AudioManager first (ActivePlaybackConfigurations
     * with the client uid); when the uid is hidden, from `dumpsys audio`. Null when unreadable.
     */
    @SuppressLint("PrivateApi")
    private fun playingUids(): Map<Int, Set<String>>? {
        val uids = runCatching {
            val configs = context.getSystemService(android.media.AudioManager::class.java).activePlaybackConfigurations
            val uidOf = android.media.AudioPlaybackConfiguration::class.java.getMethod("getClientUid")
            val stateOf = android.media.AudioPlaybackConfiguration::class.java.getMethod("getPlayerState")
            val rows = configs.map { (uidOf.invoke(it) as Int) to (stateOf.invoke(it) as Int) }
            if (rows.any { it.first < 0 }) null
            else rows.filter { it.second == AppsAfterTask.PLAYER_STATE_STARTED }.map { it.first }.toSet()
        }.onFailure { Log.w(TAG, "playback configurations unavailable: ${it.message}") }.getOrNull()
            ?: runScript("dumpsys audio", 8_000).takeIf { it.code == 0 }?.output?.let(AppsAfterTask::playingUids)
            ?: return null
        return uids.associateWith { uid ->
            runCatching { context.packageManager.getPackagesForUid(uid)?.toSet() }.getOrNull().orEmpty()
        }
    }

    /**
     * Moves the task [row] to the back of the main screen (Mika's keepBehind): hide it first with a
     * WindowContainerTransaction, move it to display 0, then reorder to the back and unhide in one transaction. The
     * system always puts a moved task on top; hidden, it does not show, take focus or pause the user's page.
     */
    private fun keepBehind(row: Any): Behind {
        val info = Class.forName("android.app.TaskInfo")
        val id = info.getField("taskId").getInt(row)
        val token = runCatching { info.getField("token").get(row) }.getOrNull() ?: return Behind.UNSUPPORTED
        if (!transact { wct -> wctCall(wct, "setHidden", token, true) }) return Behind.UNSUPPORTED
        if (!moveRoot(id, 0)) {
            transact { wct -> wctCall(wct, "setHidden", token, false) }
            return Behind.UNSUPPORTED
        }
        val placed = transact { wct ->
            wctCall(wct, "reorder", token, false)
            wctCall(wct, "setHidden", token, false)
        }
        if (placed) return Behind.OK
        if (transact { wct -> wctCall(wct, "setHidden", token, false) }) return Behind.OK
        Log.w(TAG, "task $id is still hidden on the main screen; resumeKept will unhide it")
        return Behind.HIDDEN
    }

    /** Which of [ids] are on the main screen now and whether they are visible (top of the main screen when unreadable). */
    private fun seenOnMain(ids: Set<Int>): List<SettleBehind.Seen> {
        if (ids.isEmpty()) return emptyList()
        val info = Class.forName("android.app.TaskInfo")
        val idField = info.getField("taskId")
        val visibleField = runCatching { info.getField("isVisible") }.getOrNull()
        return tasksOn(0).withIndex().mapNotNull { (index, row) ->
            val id = idField.getInt(row)
            if (id !in ids) null else SettleBehind.Seen(id, onMain = true, visible = visibleField?.getBoolean(row) ?: (index == 0))
        }
    }

    /** Waits (up to [SettleBehind.TIMEOUT_MS]) for the moved tasks to leave the user's sight; null when unreadable. */
    private fun settleBehind(moved: Set<Int>): SettleBehind.Plan.Done? = try {
        val start = android.os.SystemClock.uptimeMillis()
        var lastReorder: Long? = null
        var watching = moved
        val gone = LinkedHashSet<Int>()
        var done: SettleBehind.Plan.Done? = null
        while (done == null) {
            val now = android.os.SystemClock.uptimeMillis()
            when (val plan = SettleBehind.plan(watching, seenOnMain(watching), now - start, lastReorder?.let { now - it })) {
                is SettleBehind.Plan.Done -> done = plan.copy(gone = plan.gone + gone)
                is SettleBehind.Plan.Wait -> {
                    gone += plan.gone
                    watching = watching - plan.gone
                    if (plan.reorder.isNotEmpty()) {
                        lastReorder = now
                        sendToBack(plan.reorder)
                    }
                    Thread.sleep(SettleBehind.POLL_MS)
                }
            }
        }
        done
    } catch (t: Throwable) {
        Log.w(TAG, "cannot watch moved tasks settle on the main screen", t)
        null
    }

    /** Sends the main-screen tasks in [ids] to the back again (a transition not finished yet is not a failure). */
    private fun sendToBack(ids: Set<Int>) {
        val info = Class.forName("android.app.TaskInfo")
        val idField = info.getField("taskId")
        for (row in tasksOn(0)) {
            val id = idField.getInt(row)
            if (id !in ids) continue
            val token = runCatching { info.getField("token").get(row) }.getOrNull() ?: continue
            transact { wct -> wctCall(wct, "reorder", token, false) }
        }
    }

    /** The last phase inside the lock (Mika's closeOut): what is still in front goes back to close; record what stayed. */
    private fun closeOut(displayId: Int, sorting: Sorting, settled: SettleBehind.Plan.Done?): Pair<Int, Int> {
        val moved = sorting.moved
        val closed = sorting.closed
        if (settled == null) sorting.notes += AppsAfterTask.NOTE_SETTLE_UNKNOWN
        else try {
            val ids = moved.mapTo(LinkedHashSet()) { it.task.id }
            val final = SettleBehind.closeOut(ids, settled.fallback, seenOnMain(ids))
            for (f in moved.filter { it.task.id in final.fallback }) {
                Log.w(TAG, "task ${f.task.id} is still in front on the main screen; closing it with display $displayId")
                sendBackToClose(f.task.id, displayId)
                closed += AppsAfterTask.closedEntry(f.copy(keep = false, why = AppsAfterTask.Why.StillInFront))
            }
            if (final.fallback.isNotEmpty()) sorting.notes += AppsAfterTask.NOTE_STILL_IN_FRONT
            moved.removeAll { it.task.id !in final.kept }
        } catch (t: Throwable) {
            Log.w(TAG, "after task: cannot recheck the main screen", t)
            sorting.notes += "error ${t.javaClass.simpleName}"
        }
        val hidden = moved.count { it.task.id in sorting.hidden }
        if (hidden > 0) sorting.notes += "$hidden ${AppsAfterTask.NOTE_LEFT_HIDDEN}"
        val keptAt = android.os.SystemClock.elapsedRealtime()
        synchronized(kept) { moved.forEach { kept[it.task.id] = KeptTask(it.key, keptAt) } }
        return moved.size to closed.size
    }

    /** A task that is not kept goes back to our display [displayId] to close with it; when it cannot, close it directly. */
    private fun sendBackToClose(taskId: Int, displayId: Int) {
        if (!moveRoot(taskId, displayId)) removeTask(taskId)
    }

    /** IActivityTaskManager.moveRootTaskToDisplay; falls back to `am display move-stack` (the same call). */
    private fun moveRoot(taskId: Int, displayId: Int): Boolean = try {
        taskManager.javaClass.getMethod("moveRootTaskToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(taskManager, taskId, displayId)
        true
    } catch (t: Throwable) {
        exec("am display move-stack $taskId $displayId") == 0
    }

    /** IActivityTaskManager.removeTask (the same as swiping it away in Recents); falls back to `am stack remove`. */
    private fun removeTask(taskId: Int): Boolean = try {
        taskManager.javaClass.getMethod("removeTask", Int::class.javaPrimitiveType).invoke(taskManager, taskId) as Boolean
    } catch (t: Throwable) {
        exec("am stack remove $taskId") == 0
    }

    /** Applies a WindowContainerTransaction through IWindowOrganizerController (false when unsupported). */
    @SuppressLint("PrivateApi")
    private fun transact(build: (Any) -> Unit): Boolean = try {
        val wct = Class.forName("android.window.WindowContainerTransaction").getConstructor().newInstance()
        build(wct)
        val controller = taskManager.javaClass.getMethod("getWindowOrganizerController").invoke(taskManager)!!
        controller.javaClass.methods.first { it.name == "applyTransaction" && it.parameterTypes.size == 1 }.invoke(controller, wct)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "window container transaction failed: ${t.javaClass.simpleName}")
        false
    }

    private fun wctCall(wct: Any, method: String, token: Any, flag: Boolean) {
        wct.javaClass.getMethod(method, Class.forName("android.window.WindowContainerToken"), Boolean::class.javaPrimitiveType)
            .invoke(wct, token, flag)
    }

    /** The tasks we kept behind the main screen for [packageName] that are still there (inkling the user took over). */
    private fun keptOnMain(packageName: String, userId: Int): List<Any> {
        if (synchronized(kept) { kept.isEmpty() }) return emptyList()
        val info = Class.forName("android.app.TaskInfo")
        val idField = info.getField("taskId")
        val displayField = info.getField("displayId")
        val visibleField = runCatching { info.getField("isVisible") }.getOrNull()
        val activeField = runCatching { info.getField("lastActiveTime") }.getOrNull()
        val all = allTasks()
        val ids = synchronized(kept) {
            val alive = all.associateBy { idField.getInt(it) }
            kept.entries.removeAll { (id, k) ->
                val t = alive[id] ?: return@removeAll true
                k.userTookOver(runCatching { activeField?.getLong(t) }.getOrNull())
            }
            kept.keys.toSet()
        }
        return all.filter { t ->
            val user = runCatching { info.getField("userId").getInt(t) }.getOrDefault(myUser)
            idField.getInt(t) in ids && displayField.getInt(t) == 0 &&
                packagesOf(t).any { AppsAfterTask.keyOf(it, user, myUser) == AppsAfterTask.keyOf(packageName, userId, myUser) } &&
                visibleField?.getBoolean(t) != true
        }
    }

    /**
     * v0.0.90 (Mika's resumeKept): the task kept behind the main screen after the last task is moved back to
     * [displayId] so the app continues at the page the last task worked on instead of starting fresh.
     */
    private fun resumeKept(displayId: Int, packageName: String, userId: Int): Boolean {
        val row = runCatching { keptOnMain(packageName, userId).firstOrNull() }.getOrNull() ?: return false
        val info = Class.forName("android.app.TaskInfo")
        val id = info.getField("taskId").getInt(row)
        if (!moveRoot(id, displayId)) return false
        // Unhide in case the settle could not do it last time.
        val token = runCatching { info.getField("token").get(row) }.getOrNull()
        if (token != null && !transact { wct -> wctCall(wct, "setHidden", token, false) }) {
            Log.w(TAG, "task $id is still hidden after moving it back to display $displayId")
        }
        synchronized(kept) { kept.remove(id) }
        Log.i(TAG, "resumed kept task $id ($packageName) on display $displayId")
        return true
    }

    /**
     * Starts [packageName] on our own display. An app already visible on (or topping) the user's main screen is not
     * started: doing so would pull the task away from the user — the answer is APP_IN_USE_ON_MAIN so the caller can
     * fall back to operating the screen in front instead.
     *
     * v0.0.90: one the last task kept behind the main screen (not visible) comes back to our display first, at the
     * page the last task left it (Mika's resumeKept).
     */
    private fun startApp(displayId: Int, packageName: String): Int {
        if (synchronized(lock) { displayId !in displays }) return ShizukuShellProtocol.APP_ERROR
        awakeBeforeUse(displayId)
        if (inUseOnMain(packageName)) return ShizukuShellProtocol.APP_IN_USE_ON_MAIN
        if (runCatching { resumeKept(displayId, packageName, myUser) }.getOrDefault(false)) return ShizukuShellProtocol.APP_STARTED
        val intent = try {
            context.packageManager.getLaunchIntentForPackage(packageName)
        } catch (t: Throwable) {
            null
        } ?: return ShizukuShellProtocol.APP_NOT_FOUND
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        try {
            val start = taskManager.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size == 12 }
            // (caller, callingPackage, callingFeatureId, intent, resolvedType, resultTo, resultWho, requestCode, flags,
            //  profilerInfo, options, userId) — USER_CURRENT = -2
            val result = start.invoke(taskManager, null, ShellContext.SHELL_PACKAGE, null, intent, null, null, null, 0, 0, null, options, -2) as Int
            if (result >= 0) return ShizukuShellProtocol.APP_STARTED
        } catch (t: Throwable) {
            Log.w(TAG, "startActivityAsUser failed, falling back to am start --display", t)
        }
        val component = intent.component?.flattenToShortString() ?: return ShizukuShellProtocol.APP_ERROR
        return if (exec("am start --display $displayId -n $component") == 0) ShizukuShellProtocol.APP_STARTED else ShizukuShellProtocol.APP_ERROR
    }

    /** Whether [packageName] is visible on (or the top task of) the main display right now. */
    @SuppressLint("PrivateApi")
    private fun inUseOnMain(packageName: String): Boolean = try {
        val info = Class.forName("android.app.TaskInfo")
        val tasks = tasksOn(0)
        val displayField = info.getField("displayId")
        val visible = runCatching { info.getField("isVisible") }.getOrNull()
        val baseIntent = runCatching { info.getField("baseIntent") }.getOrNull()
        val topActivity = runCatching { info.getField("topActivity") }.getOrNull()
        tasks.filterNotNull().withIndex().any { (i, t) ->
            if (displayField.getInt(t) != 0) return@any false
            val pkg = (topActivity?.get(t) as? ComponentName)?.packageName
                ?: (baseIntent?.get(t) as? Intent)?.component?.packageName
                ?: (baseIntent?.get(t) as? Intent)?.`package`
            pkg == packageName && (visible?.getBoolean(t) ?: (i == 0))
        }
    } catch (t: Throwable) {
        // Cannot inspect tasks: do not risk taking an app from the user's screen.
        false
    }

    /** Runs a shell script and returns its exit code (merged stdout/stderr is in [exec]). */
    private fun exec(script: String): Int {
        val result = runScript(script, 10_000)
        if (result.code != 0 && result.output.isNotBlank()) Log.w(TAG, "shell: ${result.output.take(200)}")
        return result.code
    }

    /** Runs [script] with `sh -c`, merging stderr into stdout, and waits up to [timeoutMs]. */
    private fun runScript(script: String, timeoutMs: Long): ShellResult {
        val process = try {
            ProcessBuilder("/system/bin/sh", "-c", script)
                .redirectErrorStream(true)
                .apply {
                    // A user service process can start without a usable PATH; the shell's own directories come first.
                    val inherited = environment()["PATH"].orEmpty()
                    val base = "/system/bin:/system/xbin:/vendor/bin:/product/bin"
                    environment()["PATH"] = if (inherited.isBlank()) base else "$base:$inherited"
                }
                .start()
        } catch (e: Exception) {
            return ShellResult(-1, "shell unavailable: ${e.message}")
        }
        val out = ByteArrayOutputStream()
        val lock = Any()
        val reader = Thread {
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (total < ShizukuLink.MAX_OUTPUT) {
                        val n = input.read(buffer, 0, minOf(buffer.size, ShizukuLink.MAX_OUTPUT - total))
                        if (n <= 0) break
                        synchronized(lock) { out.write(buffer, 0, n) }
                        total += n
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }
        return try {
            process.outputStream.close()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(500)
                val text = synchronized(lock) { out.toString(Charsets.UTF_8.name()) }
                ShellResult(-1, text + "\ntimed out after ${timeoutMs}ms")
            } else {
                reader.join(1_000)
                ShellResult(process.exitValue(), synchronized(lock) { out.toString(Charsets.UTF_8.name()) })
            }
        } catch (e: Exception) {
            ShellResult(-1, e.message ?: e.toString())
        } finally {
            runCatching { process.destroy() }
        }
    }

    companion object {
        private const val TAG = "PhoneUse"
        private const val NAME = "daisy-background"
        private const val WAKE_PERIOD_MS = 4_000L

        /** Android's per-user uid range (UserHandle.PER_USER_RANGE). */
        private const val PER_USER_RANGE = 100_000

        // ActivityInfo.TYPE_* / topActivityType hidden constants: the ordinary app activity types.
        private const val ACTIVITY_TYPE_UNDEFINED = 0
        private const val ACTIVITY_TYPE_STANDARD = 1
    }
}
