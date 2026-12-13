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
    /** The app's own ADB connection to this phone's adbd (wireless debugging, paired by code): the shell user. */
    ADB,

    /** Only the app's own uid: no display creation, no input injection into another display. */
    APP,
}

/** What a shell command printed. */
data class ShellResult(val code: Int, val output: String) {
    val ok: Boolean get() = code == 0
}

/**
 * Running commands on this phone, as the shell user through the app's own ADB connection when it is paired, and as
 * the app's own user otherwise.
 *
 * The background display (see [BackgroundDisplay]) needs the shell user: only uid 2000 may put an overlay display
 * together and inject input into it. There is one way in, [AdbLink] — the app's own pair-and-connect over wireless
 * debugging, which needs no computer and no other app.
 */
object ShellAccess {

    /** Called once at startup so the ADB side has the app context it stores its key and port in. */
    fun init(context: Context) = AdbLink.init(context)

    /** Which backend a command would use right now. */
    fun backend(): ShellBackend = if (AdbLink.isConnected()) ShellBackend.ADB else ShellBackend.APP

    /** Whether commands run as the shell user (the only state in which a background display can be created). */
    fun isShellUser(): Boolean = backend() != ShellBackend.APP

    /**
     * Makes sure there is a shell user to work with, connecting over the app's own ADB when it was paired before.
     * Returns false when no paired ADB connection is available.
     */
    suspend fun ensureShellUser(): Boolean = withContext(Dispatchers.IO) {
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
     * Keeps a paired connection paired: at app start a connection the system dropped while the app was closed is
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
            if (AdbLink.isPaired()) {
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

    /** Runs [script] with `sh -c` and returns its exit code and output (stdout and stderr together). */
    suspend fun exec(script: String, timeoutMs: Long = 15_000): ShellResult = withContext(Dispatchers.IO) {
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
