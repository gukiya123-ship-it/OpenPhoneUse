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
     */
    private fun startAwake(id: Int) {
        if (wakeUnavailable) return
        val power = runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
            Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
        }.getOrNull() ?: run { wakeUnavailable = true; return }
        val method: Method = power.javaClass.methods.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.contentEquals(
                arrayOf(Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
            )
        } ?: run { wakeUnavailable = true; return }
        val job = runCatching {
            wakeTimer.scheduleWithFixedDelay({
                runCatching {
                    method.invoke(power, id, android.os.SystemClock.uptimeMillis(), ShizukuShellProtocol.EVENT_TOUCH, 0)
                }
                if (synchronized(lock) { id !in displays }) return@scheduleWithFixedDelay
            }, 0, WAKE_PERIOD_MS, TimeUnit.MILLISECONDS)
        }.getOrNull()
        if (job != null) synchronized(lock) { wakeJobs[id] = job }
    }

    private fun releaseDisplay(id: Int): Boolean {
        synchronized(lock) { wakeJobs.remove(id)?.cancel(false) }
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
        val methods = taskManager.javaClass.methods.filter { it.name == "getTasks" }
        val withDisplay = methods.firstOrNull { it.parameterTypes.size == 4 }
        val tasks = (if (withDisplay != null) withDisplay.invoke(taskManager, 30, false, false, 0)
        else methods.first { it.parameterTypes.size == 3 }.invoke(taskManager, 30, false, false)) as List<*>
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
