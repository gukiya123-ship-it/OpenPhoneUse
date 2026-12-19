package com.phoneuse.virtual

import android.content.Context
import com.phoneuse.virtual.adb.AdbLink
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Who runs a shell command for this app. */
enum class ShellBackend {
    /** Shizuku is running and this app is allowed: commands run as the shell user through its user service. */
    SHIZUKU,

    /** The app's own ADB connection to this phone's adbd (wireless debugging, paired by code): the shell user. */
    ADB,

    /** Only the app's own uid: no display creation, no input injection into another display. */
    APP,
}

/**
 * Which way a command would go: a running, allowed Shizuku first; then the app's own connected ADB connection; the
 * app's own uid only when neither is there.
 */
internal fun pickShellBackend(shizukuReady: Boolean, adbConnected: Boolean): ShellBackend = when {
    shizukuReady -> ShellBackend.SHIZUKU
    adbConnected -> ShellBackend.ADB
    else -> ShellBackend.APP
}

/** What a shell command printed. */
data class ShellResult(val code: Int, val output: String) {
    val ok: Boolean get() = code == 0
}

/**
 * Running commands on this phone: as the shell user through Shizuku when it is running and this app is allowed
 * (v0.0.79), otherwise through the app's own ADB connection when it is paired, and as the app's own user when
 * neither is available.
 *
 * The background display (see [BackgroundDisplay]) needs the shell user: only uid 2000 (or root) may put an overlay
 * display together and inject input into it. There are two ways in: [ShizukuLink] — the phone's running Shizuku
 * server, which survives Wi-Fi changes and does not compete for wireless debugging pairing — and [AdbLink], the
 * app's own pair-and-connect over wireless debugging, which needs no other app. Both end in the same shell user;
 * [backend] says which one is in use right now.
 */
object ShellAccess {

    /** Called once at startup so the ADB side has the app context it stores its key and port in, and Shizuku's
     *  listeners are registered. */
    fun init(context: Context) {
        AdbLink.init(context)
        ShizukuLink.init(context)
    }

    /** Which backend a command would use right now. */
    fun backend(): ShellBackend = pickShellBackend(ShizukuLink.isReady(), AdbLink.isConnected())

    /** Whether commands run as the shell user (the only state in which a background display can be created). */
    fun isShellUser(): Boolean = backend() != ShellBackend.APP

    /**
     * Makes sure there is a shell user to work with: Shizuku when it is running and allowed, otherwise the app's own
     * ADB connection (connecting when it was paired before). Returns false when neither is available.
     */
    suspend fun ensureShellUser(): Boolean = withContext(Dispatchers.IO) {
        // Read Shizuku afresh: it may have been started or allowed since the last check.
        ShizukuLink.invalidate()
        if (ShizukuLink.isReady()) return@withContext true
        if (AdbLink.isConnected()) return@withContext true
        if (!AdbLink.isPaired()) return@withContext false
        try {
            AdbLink.connect()
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Keeps the route that is in use warm: while Shizuku is ready a cheap command through it is the heartbeat, and
     * the app's own adb is left alone so it does not fight Shizuku's wireless-debugging pairing. Without Shizuku a
     * paired connection stays paired: at app start a connection the system dropped while the app was closed is
     * picked up again (mDNS finds the new port), and while the app runs an idle connection is re-established and a
     * cheap command keeps it from going stale. Wireless debugging drops idle peers by itself, so without this the
     * first background-display tap after a while had to pair all over again.
     *
     * A phone whose wireless debugging was switched off (a restart, Wi-Fi off) cannot be reached: this then waits and
     * tries less often, and nothing is shown — the screens that need the shell user say so when they are used.
     */
    suspend fun keepConnected(): Nothing {
        var backoff = RETRY_SOON_MS
        while (true) {
            if (ShizukuLink.isReady()) {
                // Shizuku holds its own shell (adb or root): only a heartbeat through it is needed.
                runCatching { exec("echo 1", 5_000) }
                backoff = RETRY_SLOW_MS
            } else if (AdbLink.isPaired()) {
                if (!AdbLink.isConnected()) {
                    val ok = runCatching { AdbLink.connect() }.isSuccess
                    backoff = if (ok) RETRY_SLOW_MS else minOf(backoff * 2, RETRY_MAX_MS)
                } else {
                    // A heartbeat instead of a new connection: the same exec path, and a dead socket is replaced by it.
                    runCatching { exec("echo 1", 5_000) }
                    backoff = RETRY_SLOW_MS
                }
            } else {
                backoff = RETRY_MAX_MS
            }
            kotlinx.coroutines.delay(backoff)
        }
    }

    /** How soon a dropped connection is retried first, then slower: the port changes, mDNS is not free. */
    private const val RETRY_SOON_MS = 15_000L
    private const val RETRY_SLOW_MS = 120_000L
    private const val RETRY_MAX_MS = 300_000L

    /**
     * Runs [script] with `sh -c` and returns its exit code and output (stdout and stderr together). A ready Shizuku
     * goes first; if it cannot take the command (binding fails or its binder dies) the app's own paired ADB
     * connection is tried, and the app's own user last.
     */
    suspend fun exec(script: String, timeoutMs: Long = 15_000): ShellResult = withContext(Dispatchers.IO) {
        if (ShizukuLink.isReady()) {
            ShizukuLink.exec(script, timeoutMs)?.let { return@withContext it }
        }
        if (AdbLink.isPaired()) return@withContext AdbLink.exec(script, timeoutMs)
        localExec(script, timeoutMs)
    }

    private fun localExec(script: String, timeoutMs: Long): ShellResult {
        val process = try {
            ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return ShellResult(-1, "shell unavailable: ${e.message}")
        }
        return await(process, timeoutMs)
    }

    private fun await(process: Process, timeoutMs: Long): ShellResult = try {
        process.outputStream.close()
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            ShellResult(-1, "timed out after ${timeoutMs}ms")
        } else {
            ShellResult(process.exitValue(), readUpTo(process.inputStream, MAX_OUTPUT))
        }
    } catch (e: Exception) {
        ShellResult(-1, e.message ?: e.toString())
    } finally {
        process.destroy()
    }

    private fun readUpTo(stream: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream(minOf(limit, 32 * 1024))
        val buffer = ByteArray(8192)
        var total = 0
        while (total < limit) {
            val n = stream.read(buffer, 0, minOf(buffer.size, limit - total))
            if (n <= 0) break
            out.write(buffer, 0, n)
            total += n
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private const val MAX_OUTPUT = 64_000
}
