package com.phoneuse.virtual

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Who runs a shell command for this app. */
enum class ShellBackend {
    /** Shizuku is installed and running: commands run as the shell user (uid 2000). */
    SHIZUKU,

    /** Only the app's own uid: no display creation, no input injection into another display. */
    APP,
}

/** What a shell command printed. */
data class ShellResult(val code: Int, val output: String) {
    val ok: Boolean get() = code == 0
}

/**
 * Running commands on this phone, as the shell user when Shizuku is available and as the app's own user otherwise.
 *
 * The background display (see [BackgroundDisplay]) needs the shell user: only uid 2000 may put an overlay display
 * together and inject input into it. Shizuku is reached through its public binder without linking its SDK, so the app
 * still builds and runs when it is not installed.
 */
object ShellAccess {
    private const val SHIZUKU_PACKAGE = "rikka.shizuku"

    /** Which backend a command would use now. */
    fun backend(): ShellBackend = if (shizukuProcess() != null) ShellBackend.SHIZUKU else ShellBackend.APP

    /** Whether commands run as the shell user (the only state in which a background display can be created). */
    fun isShellUser(): Boolean = backend() == ShellBackend.SHIZUKU

    /** Runs [script] with `sh -c` and returns its exit code and output (stdout and stderr together). */
    suspend fun exec(script: String, timeoutMs: Long = 15_000): ShellResult = withContext(Dispatchers.IO) {
        val process = try {
            shizukuProcess()?.invoke(arrayOf("sh", "-c", script), null, null) as? Process
                ?: ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return@withContext ShellResult(-1, "shell unavailable: ${e.message}")
        }
        try {
            process.outputStream.close()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return@withContext ShellResult(-1, "timed out after ${timeoutMs}ms")
            }
            ShellResult(process.exitValue(), readUpTo(process.inputStream, MAX_OUTPUT))
        } catch (e: Exception) {
            ShellResult(-1, e.message ?: e.toString())
        } finally {
            process.destroy()
        }
    }

    /**
     * `Shizuku.newProcess` when the Shizuku app answers, else null. Reflection keeps the SDK out of the build: the
     * class is only present when Shizuku's binder is installed.
     */
    private fun shizukuProcess(): ShizukuNewProcess? = try {
        val shizuku = Class.forName("rikka.shizuku.Shizuku")
        shizuku.getMethod("getBinder").invoke(null) ?: return null
        val method = shizuku.getMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        ShizukuNewProcess { cmd, env, dir -> method.invoke(null, cmd, env, dir) as Process }
    } catch (e: Throwable) {
        null
    }

    /** A Shizuku `newProcess` call, kept as a function so the reflection stays in one place. */
    private fun interface ShizukuNewProcess {
        fun invoke(cmd: Array<String>, env: Array<String>?, dir: String?): Process
    }

    /** The Shizuku package is installed (it may still be stopped). */
    fun shizukuInstalled(): Boolean = try {
        Class.forName("rikka.shizuku.Shizuku")
        true
    } catch (e: Throwable) {
        false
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
