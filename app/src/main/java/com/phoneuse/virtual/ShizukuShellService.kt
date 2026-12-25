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
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.Build
import android.os.Parcel
import android.util.Log
import android.view.Surface
import java.io.ByteArrayOutputStream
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
    const val INJECT_OK = 1
    const val INJECT_FAILED = 0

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
     */
    fun displayFlags(sdk: Int, trusted: Boolean): Int {
        var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
            FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
        if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            flags = flags or FLAG_TOUCH_FEEDBACK_DISABLED
            if (trusted) flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
        }
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && trusted) {
            flags = flags or FLAG_OWN_FOCUS or FLAG_STEAL_TOP_FOCUS_DISABLED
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
                val ok = when (op) {
                    ShizukuShellProtocol.INPUT_TAP -> sendTap(id, data.readInt(), data.readInt())
                    ShizukuShellProtocol.INPUT_STROKE -> sendStroke(
                        id, data.readInt(), data.readInt(), data.readInt(), data.readInt(), data.readLong(),
                    )
                    ShizukuShellProtocol.INPUT_KEY -> sendKey(id, data.readInt())
                    ShizukuShellProtocol.INPUT_TEXT -> sendText(id, data.readString().orEmpty())
                    else -> false
                }
                reply?.writeNoException()
                reply?.writeInt(if (ok) ShizukuShellProtocol.INJECT_OK else ShizukuShellProtocol.INJECT_FAILED)
                return true
            }
            ShizukuShellProtocol.TRANSACTION_DESTROY,
            ShizukuShellProtocol.TRANSACTION_DESTROY_AIDL -> {
                // Release the virtual displays before the process goes, so no display is left behind.
                runCatching { synchronized(lock) { displays.keys.toList() }.forEach { releaseDisplay(it) } }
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
        val vd: VirtualDisplay = try {
            create(surface, width, height, dpi, ShizukuShellProtocol.displayFlags(sdk, trusted = true))
        } catch (t: Throwable) {
            if (!ShizukuShellProtocol.deniedByPermission(t)) {
                Log.e(TAG, "createVirtualDisplay failed", t)
                return -1 to (t.message ?: t.javaClass.simpleName)
            }
            // The shell lacks ADD_TRUSTED_DISPLAY on this build: retry with only the flags any uid may use.
            try {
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

    private fun inject(event: android.view.InputEvent, displayId: Int, waitForFinish: Boolean = false): Boolean = try {
        awakeBeforeUse(displayId)
        event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
        val manager = inputManagerInstance ?: return false
        val mode = when {
            waitForFinish -> ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_FINISH
            event is android.view.KeyEvent -> ShizukuShellProtocol.INJECT_MODE_WAIT_FOR_RESULT
            else -> ShizukuShellProtocol.INJECT_MODE_ASYNC
        }
        manager.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
            .invoke(manager, event, mode) as Boolean
    } catch (t: Throwable) {
        Log.w(TAG, "injectInputEvent failed: ${(t.cause ?: t).javaClass.simpleName}")
        false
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
        val vd = synchronized(lock) { displays.remove(id) }
        if (vd != null) runCatching { vd.release() }
        return vd != null
    }

    /**
     * Starts [packageName] on our own display. An app already visible on (or topping) the user's main screen is not
     * started: doing so would pull the task away from the user — the answer is APP_IN_USE_ON_MAIN so the caller can
     * fall back to operating the screen in front instead.
     */
    private fun startApp(displayId: Int, packageName: String): Int {
        if (synchronized(lock) { displayId !in displays }) return ShizukuShellProtocol.APP_ERROR
        awakeBeforeUse(displayId)
        if (inUseOnMain(packageName)) return ShizukuShellProtocol.APP_IN_USE_ON_MAIN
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
    }
}
