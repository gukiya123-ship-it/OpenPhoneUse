package com.phoneuse.virtual

import android.os.Binder
import android.os.Parcel
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** The wire between [ShizukuLink] and the shell process Shizuku starts for this app. */
internal object ShizukuShellProtocol {
    const val DESCRIPTOR = "com.phoneuse.virtual.IShizukuShell"

    /** IBinder.FIRST_CALL_TRANSACTION: run one script and return its exit code and output. */
    const val TRANSACTION_EXEC = 1

    /** Transaction Shizuku's server uses to ask a user service to end. */
    const val TRANSACTION_DESTROY = 16777115

    /** The same id as it is written in an AIDL file (older servers send this one). */
    const val TRANSACTION_DESTROY_AIDL = 16777114
}

/**
 * Runs inside Shizuku's user service: a process Shizuku starts as the shell user (uid 2000 when Shizuku was started
 * over adb, or root when it was started with su). Shizuku loads this class from the app's APK and calls it through
 * binder, so a script started here has exactly the identity the app's own ADB connection gave it — `settings put
 * global overlay_display_devices`, `input -d`, `am start --display`, `screencap -d` and the permission script all
 * work the same way.
 *
 * A plain [Binder] instead of an AIDL interface: only one call and Shizuku's fixed `destroy` are needed, and the
 * parcel layout is shared with [ShizukuLink] through [ShizukuShellProtocol].
 */
class ShizukuShellService : Binder() {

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
            ShizukuShellProtocol.TRANSACTION_DESTROY,
            ShizukuShellProtocol.TRANSACTION_DESTROY_AIDL -> {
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
}
