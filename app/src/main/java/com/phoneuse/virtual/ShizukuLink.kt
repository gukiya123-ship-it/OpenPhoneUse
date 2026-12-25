package com.phoneuse.virtual

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.view.Surface
import com.phoneuse.BuildConfig
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/** How ready Shizuku is to run shell commands for this app. */
enum class ShizukuState {
    /** Shizuku (or Sui) is not on this phone. */
    NOT_INSTALLED,

    /** Shizuku is installed but its server is not running (it needs a start after every reboot). */
    NOT_RUNNING,

    /** The server is running; this app has not been allowed yet. */
    PERMISSION_DENIED,

    /** Running and allowed: shell commands go through Shizuku. */
    READY,
}

/** Pure ordering of the states, for tests: installed → running → permission → ready. */
internal fun shizukuState(installed: Boolean, running: Boolean, permitted: Boolean): ShizukuState = when {
    !installed -> ShizukuState.NOT_INSTALLED
    !running -> ShizukuState.NOT_RUNNING
    !permitted -> ShizukuState.PERMISSION_DENIED
    else -> ShizukuState.READY
}

/** What the shell service answered to a display request: the id (below 0 on refusal) and why. */
data class DisplayCreate(val id: Int, val message: String)

/** v0.0.94: the shell's answer to one INPUT_TOUCH call — injected or not, and why not. */
data class TouchReply(val ok: Boolean, val reason: String = "")

/** What the one-tap Shizuku row should do for a state (v0.0.80): the permission request flow in one pure place. */
enum class ShizukuStep { INSTALL, OPEN_APP, REQUEST_PERMISSION, READY }

internal fun shizukuStep(state: ShizukuState): ShizukuStep = when (state) {
    ShizukuState.NOT_INSTALLED -> ShizukuStep.INSTALL
    ShizukuState.NOT_RUNNING -> ShizukuStep.OPEN_APP
    ShizukuState.PERMISSION_DENIED -> ShizukuStep.REQUEST_PERMISSION
    ShizukuState.READY -> ShizukuStep.READY
}

/**
 * Shizuku, the other way to be the shell user (v0.0.79). When Shizuku is running on the phone and this app has its
 * permission, shell commands run in a Shizuku user service — a process Shizuku starts from this app's APK as the
 * shell user (or root) — so the background display does not depend on the app's own wireless-debugging pairing,
 * which Wi-Fi changes and Shizuku's own pairing can break.
 *
 * [ShellAccess] asks [isReady] first and falls back to its own [com.phoneuse.virtual.adb.AdbLink] connection when
 * Shizuku is absent, stopped, not allowed, or fails to bind. Nothing here is cached for long: the binder can come
 * and go with Shizuku's server, so the state is re-read at most every [CACHE_NS] nanoseconds and on every binder or
 * permission event.
 */
object ShizukuLink {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    const val PERMISSION_REQUEST_CODE = 0x5348

    /** Output kept from one script, the same cap as the app's own shell ([ShellAccess]). */
    internal const val MAX_OUTPUT = 64_000

    private const val BIND_TIMEOUT_MS = 4_000L
    private const val CACHE_NS = 300_000_000L

    private var appContext: Context? = null
    private val bindLock = Mutex()

    @Volatile private var cachedAt = 0L
    @Volatile private var cachedReady = false

    /** The bound Shizuku user service, when one is connected. */
    @Volatile private var binder: IBinder? = null
    @Volatile private var connection: ServiceConnection? = null

    /** True once this install has asked Shizuku for permission at least once (the "don't ask again" guard). */
    @Volatile private var askedPermission = false

    /** Whether the permission dialog can still be shown; after a permanent denial the Shizuku app must be opened. */
    fun canAskAgain(): Boolean {
        if (!askedPermission) return true
        return runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(true)
    }

    /** Once at app start: the context (for the package and the service component) and the Shizuku listeners. */
    fun init(context: Context) {
        appContext = context.applicationContext
        runCatching {
            Shizuku.addBinderReceivedListener { invalidate() }
            Shizuku.addBinderDeadListener {
                binder = null
                connection = null
                invalidate()
            }
            Shizuku.addRequestPermissionResultListener { _, _ -> invalidate() }
        }
    }

    /** Forgets the cached readiness, so the next [isReady] asks Shizuku again. */
    fun invalidate() {
        cachedAt = 0L
    }

    /** Whether the Shizuku app is on this phone. */
    fun isInstalled(context: Context? = appContext): Boolean {
        val ctx = context ?: return false
        return runCatching {
            ctx.packageManager.getApplicationInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    /** Whether Shizuku's server is running right now (its binder is alive). */
    fun isRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    /** Whether this app has been allowed in Shizuku. */
    fun hasPermission(): Boolean = runCatching {
        !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /** Running and allowed: where commands can go through Shizuku now. */
    fun isReady(): Boolean {
        val now = System.nanoTime()
        val last = cachedAt
        if (last != 0L && now - last in 0..CACHE_NS) return cachedReady
        val ready = isRunning() && hasPermission()
        cachedReady = ready
        cachedAt = now
        return ready
    }

    fun state(context: Context? = appContext): ShizukuState =
        shizukuState(installed = isInstalled(context), running = isRunning(), permitted = hasPermission())

    /**
     * Asks the Shizuku app for this app's permission. Shizuku shows its own dialog; the answer arrives at the
     * permission-result listener (and [invalidate] drops the cached state). Needs the server to be running.
     */
    fun requestPermission(): Boolean {
        invalidate()
        if (!isRunning()) return false
        askedPermission = true
        return runCatching {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            true
        }.getOrDefault(false)
    }

    /** The step this state should take now (v0.0.80): install, open Shizuku, ask for permission, or nothing. */
    fun step(context: Context? = appContext): ShizukuStep = shizukuStep(state(context))

    /** What the permission-denied tap should do: ask again while allowed, else open Shizuku's own app settings. */
    fun requestOrOpen(context: Context): ShizukuStep = when {
        canAskAgain() && requestPermission() -> ShizukuStep.REQUEST_PERMISSION
        else -> {
            openApp(context)
            ShizukuStep.OPEN_APP
        }
    }

    /** Opens the Shizuku app itself (to start the server or manage this app's permission). */
    fun openApp(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /** Opens Shizuku's download page when the app is not installed. */
    fun openDownloadPage(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Runs [script] through the Shizuku user service as the shell user. Returns null when Shizuku cannot take the
     * command right now (not running, not allowed, the service did not bind, or the binder died) so [ShellAccess]
     * can fall back to its own connection; a command that ran comes back as its own [ShellResult], non-zero or not.
     */
    suspend fun exec(script: String, timeoutMs: Long): ShellResult? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeString(script)
                data.writeLong(timeoutMs)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_EXEC, data, reply, 0)) return@withContext null
                reply.readException()
                val code = reply.readInt()
                val output = reply.readString().orEmpty()
                ShellResult(code, output)
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            // The binder died or the service went away: forget it and let the caller try the next route.
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /**
     * v0.0.84: asks the shell service to create a public VirtualDisplay that draws to [surface] (an ImageReader in
     * this process). Null when Shizuku cannot take the call; a display id below 0 carries the service's message.
     */
    suspend fun createDisplay(surface: Surface, width: Int, height: Int, dpi: Int): DisplayCreate? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                surface.writeToParcel(data, 0)
                data.writeInt(width)
                data.writeInt(height)
                data.writeInt(dpi)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_CREATE_DISPLAY, data, reply, 0)) return@withContext null
                reply.readException()
                val id = reply.readInt()
                val message = reply.readString().orEmpty()
                DisplayCreate(id, message)
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /** v0.0.84: releases a virtual display the shell service created. Null when Shizuku could not take the call. */
    suspend fun releaseDisplay(displayId: Int): Boolean? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_RELEASE_DISPLAY, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt() == 1
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /** v0.0.84: starts [packageName] on the shell service's virtual display. Null when the binder call failed. */
    suspend fun startApp(displayId: Int, packageName: String): Int? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                data.writeString(packageName)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_START_APP, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt()
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /**
     * v0.0.88: input injected straight into the virtual display (Mika's ShellInputOps). Returns true when the shell
     * service injected it, false when it could not (the caller runs the shell command instead), and null when the
     * binder call itself failed.
     */
    private suspend fun input(displayId: Int, op: Int, args: (Parcel) -> Unit): Boolean? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                data.writeInt(op)
                args(data)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_INPUT, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt() == ShizukuShellProtocol.INJECT_OK
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    suspend fun tap(displayId: Int, x: Int, y: Int): Boolean? = input(displayId, ShizukuShellProtocol.INPUT_TAP) {
        it.writeInt(x)
        it.writeInt(y)
    }

    suspend fun stroke(displayId: Int, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean? =
        input(displayId, ShizukuShellProtocol.INPUT_STROKE) {
            it.writeInt(x1)
            it.writeInt(y1)
            it.writeInt(x2)
            it.writeInt(y2)
            it.writeLong(durationMs)
        }

    suspend fun key(displayId: Int, keyCode: Int): Boolean? = input(displayId, ShizukuShellProtocol.INPUT_KEY) {
        it.writeInt(keyCode)
    }

    suspend fun text(displayId: Int, text: String): Boolean? = input(displayId, ShizukuShellProtocol.INPUT_TEXT) {
        it.writeString(text)
    }

    /**
     * v0.0.90: one live touch event of the PIP's direct-touch mode (Mika's PipInput.injectTouch): the Android action,
     * the gesture's downTime / this event's eventTime, and the ids / xs / ys of every pointer down. True when the
     * shell service injected it; false when it refused; null when the binder call failed.
     *
     * v0.0.94: returns a [TouchReply] — whether the shell injected it and, when not, its reason (the shell service
     * writes the reason after the status int). A failed binder call is a reply too (`ok=false`, detail in `reason`),
     * so the caller can show why instead of losing it; never throws.
     */
    suspend fun touch(
        displayId: Int,
        action: Int,
        downTime: Long,
        eventTime: Long,
        pointerIds: IntArray,
        xs: FloatArray,
        ys: FloatArray,
    ): TouchReply? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext TouchReply(false, "Shizuku not ready")
        val remote = bind() ?: return@withContext TouchReply(false, "Shizuku service not bound")
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                data.writeInt(ShizukuShellProtocol.INPUT_TOUCH)
                data.writeInt(action)
                data.writeLong(downTime)
                data.writeLong(eventTime)
                data.writeInt(pointerIds.size)
                for (v in pointerIds) data.writeInt(v)
                for (v in xs) data.writeFloat(v)
                for (v in ys) data.writeFloat(v)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_INPUT, data, reply, 0)) {
                    return@withContext TouchReply(false, "binder transact returned false")
                }
                reply.readException()
                val ok = reply.readInt() == ShizukuShellProtocol.INJECT_OK
                val reason = reply.readString().orEmpty()
                TouchReply(ok, reason)
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            android.util.Log.w("PhoneUse", "ShizukuLink.touch failed: ${t.javaClass.simpleName} ${t.message.orEmpty()}")
            binder = null
            connection = null
            invalidate()
            TouchReply(false, "binder ${t.javaClass.simpleName}: ${(t.message ?: "").take(60)}")
        }
    }

    /**
     * v0.0.90: resize the virtual display onto a new ImageReader [surface] (Mika's resizeDisplay). True when resized,
     * false when the shell service refused (the old display and surface stay), null when the binder call failed.
     */
    suspend fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                surface.writeToParcel(data, 0)
                data.writeInt(width)
                data.writeInt(height)
                data.writeInt(dpi)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_RESIZE_DISPLAY, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt() == 1
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /**
     * v0.0.90: a task ended — ask the shell service to settle the apps left on [displayId] (Mika's finishDisplay).
     * Returns (kept count, closed count, note), or null when the binder call could not be made.
     */
    suspend fun settleAfterTask(displayId: Int): Triple<Int, Int, String>? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(displayId)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_SETTLE_AFTER_TASK, data, reply, 0)) return@withContext null
                reply.readException()
                val kept = reply.readInt()
                val closed = reply.readInt()
                val note = reply.readString().orEmpty()
                Triple(kept, closed, note)
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /**
     * v0.0.90 (Mika's AppMuter): mutes [packageName]'s PLAY_AUDIO while it runs on the virtual display (true when
     * muted, false when refused, null when the binder call failed). [userId] -1 is the phone's main user.
     */
    suspend fun muteAudio(packageName: String, userId: Int = -1): Boolean? = audioCall(ShizukuShellProtocol.AUDIO_MUTE) {
        it.writeString(packageName)
        it.writeInt(userId)
    }

    /** v0.0.90: puts back the sound of one app muted by [muteAudio]. */
    suspend fun restoreAudio(packageName: String, userId: Int = -1): Boolean? = audioCall(ShizukuShellProtocol.AUDIO_RESTORE) {
        it.writeString(packageName)
        it.writeInt(userId)
    }

    /** v0.0.90: puts back the sound of every app the shell service still has muted. */
    suspend fun restoreAllAudio(): Boolean? = audioCall(ShizukuShellProtocol.AUDIO_RESTORE_ALL) {}

    /** v0.0.90: the PLAY_AUDIO mode of [packageName] right now ("allow", "deny"…), or null when unreadable. */
    suspend fun audioMode(packageName: String, userId: Int = -1): String? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(ShizukuShellProtocol.AUDIO_MODE)
                data.writeString(packageName)
                data.writeInt(userId)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_AUDIO, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readString()
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    private suspend fun audioCall(op: Int, args: (Parcel) -> Unit): Boolean? = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext null
        val remote = bind() ?: return@withContext null
        try {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ShizukuShellProtocol.DESCRIPTOR)
                data.writeInt(op)
                args(data)
                if (!remote.transact(ShizukuShellProtocol.TRANSACTION_AUDIO, data, reply, 0)) return@withContext null
                reply.readException()
                reply.readInt() == 1
            } finally {
                data.recycle()
                reply.recycle()
            }
        } catch (t: Throwable) {
            binder = null
            connection = null
            invalidate()
            null
        }
    }

    /** The bound user service, binding once (up to [BIND_TIMEOUT_MS]) when there is none yet. */
    private suspend fun bind(): IBinder? {
        binder?.takeIf { it.isBinderAlive && it.pingBinder() }?.let { return it }
        return bindLock.withLock {
            binder?.takeIf { it.isBinderAlive && it.pingBinder() }?.let { return@withLock it }
            val context = appContext ?: return@withLock null
            if (!isReady()) return@withLock null
            val args = userServiceArgs(context)
            var pending: ServiceConnection? = null
            val got = withTimeoutOrNull(BIND_TIMEOUT_MS) {
                suspendCancellableCoroutine<IBinder?> { cont ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName, service: IBinder) {
                            binder = service
                            if (connection === this) connection = null
                            if (cont.isActive) cont.resume(service)
                        }

                        override fun onServiceDisconnected(name: ComponentName) {
                            binder = null
                            if (connection === this) connection = null
                            invalidate()
                        }
                    }
                    pending = conn
                    connection = conn
                    val started = runCatching { Shizuku.bindUserService(args, conn) }.isSuccess
                    if (!started) {
                        connection = null
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
            if (got == null) {
                // Timed out: stop waiting on this connection without killing the service for the next attempt.
                pending?.let { conn -> runCatching { Shizuku.unbindUserService(args, conn, false) } }
            }
            got?.takeIf { it.isBinderAlive }
        }
    }

    private fun userServiceArgs(context: Context): Shizuku.UserServiceArgs =
        Shizuku.UserServiceArgs(ComponentName(context.packageName, ShizukuShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .tag("phoneuse-shell")
            .version(BuildConfig.VERSION_CODE)
            .debuggable(BuildConfig.DEBUG)
}
