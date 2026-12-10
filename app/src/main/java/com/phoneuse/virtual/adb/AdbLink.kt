/*
 * The Android side of the ported adb client (Mika: app/cap/phone/shell/adb/AndroidAdb.kt, Apache-2.0 — see
 * licenses/THIRD_PARTY_NOTICES.md). It holds this app's adb identity, pairs, connects to the phone's own adbd, and
 * runs shell scripts over it.
 */
package com.phoneuse.virtual.adb

import android.content.Context
import android.content.SharedPreferences
import android.net.ssl.SSLSockets
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.phoneuse.virtual.ShellResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The app's own ADB: pairing by code over wireless debugging and a single connection to this phone's adbd, used to run
 * background display commands as the shell user. No `adb` binary and no other app involved.
 *
 * The identity is an RSA key stored wrapped by an Android Keystore key. The connect port is remembered between runs;
 * when it is gone, mDNS and then a sweep of this device's own ports find the new one.
 */
object AdbLink {
    private const val TAG = "PhoneUseAdb"
    private const val PREFS = "adb_link"
    private const val KEY_PORT = "port"
    private const val KEY_PAIRED = "paired"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "phoneuse_adb_key_wrap"

    /** Marks the exit code of a script run over `exec:`; adb does not carry it. */
    private const val EXIT_MARK = "__PHONEUSE_EXIT__"

    private var appContext: Context? = null
    private var sourceRef: AdbIdentitySource? = null
    private val connectLock = Mutex()

    @Volatile private var connection: AdbConnection? = null

    /** Why the last pairing or connection failed, for the screen that shows it. */
    @Volatile var lastError: String? = null
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isConnected(): Boolean = connection?.isClosed == false

    /** Whether a pairing was completed on this phone (the device may still have revoked it). */
    fun isPaired(): Boolean = prefs()?.getBoolean(KEY_PAIRED, false) == true

    /** Where the keystore line for this app is read: Developer options → Wireless debugging → Paired devices. */
    fun identityName(): String = "phoneuse@${Build.MODEL}"

    fun identities(): AdbIdentitySource {
        sourceRef?.let { return it }
        synchronized(this) {
            sourceRef?.let { return it }
            val context = appContext ?: error("AdbLink.init(context) was not called")
            val file = WrappedKeyFile(File(context.noBackupFilesDir, "adb/adbkey.bin")) { wrappingKey() }
            val store = object : AdbKeyStore by file {
                override fun clear() {
                    file.clear()
                    runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
                }
            }
            return AdbIdentitySource(store, { identityName() }) { msg, e -> Log.w(TAG, msg, e) }.also { sourceRef = it }
        }
    }

    private fun tls(identity: AdbIdentity): AdbTls {
        val exporter = KeyingMaterialExporter { socket, label, length ->
            // `adb pair` on the device exports without a context; under TLS 1.3 an empty context is the same thing
            // (RFC 8446 §7.5). The platform call needs Android 12.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw SSLException("keying material export needs Android 12")
            SSLSockets.exportKeyingMaterial(socket, label, ByteArray(0), length) ?: throw SSLException("keying material export failed")
        }
        return AdbTls(identity, exporter)
    }

    /**
     * Pairs with this phone's adbd using the six-digit code from Developer options, then connects. Returns the peer
     * identity the device reported.
     */
    suspend fun pair(host: String, port: Int, code: String): Result<AdbPeerInfo> = withContext(Dispatchers.IO) {
        val clean = code.filter(Char::isDigit)
        if (clean.length !in 6..8) return@withContext Result.failure(IllegalArgumentException("the pairing code is six digits"))
        try {
            val identity = identities().forPairing()
            val peer = AdbPairing(tls(identity)).pair(host, port, clean)
            prefs()?.edit()?.putBoolean(KEY_PAIRED, true)?.remove(KEY_PORT)?.apply()
            lastError = null
            Result.success(peer)
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            Result.failure(e)
        }
    }

    /** Connects to adbd if not already connected; the caller must be on an IO dispatcher. */
    suspend fun connect(): AdbConnection = withContext(Dispatchers.IO) {
        connectLock.withLock {
            connection?.takeIf { !it.isClosed }?.let { return@withLock it }
            val context = appContext ?: throw IllegalStateException("AdbLink was not started")
            val identity = try {
                identities().forConnect()
            } catch (e: AdbKeyUnreadableException) {
                lastError = "the stored adb key cannot be read; pair again"
                throw e
            }
            val tls = tls(identity)
            val picker = AdbConnectPort(
                property = { null },
                finder = NsdAdbServiceFinder(context),
                cache = object : PortCache {
                    override fun load(): Int? = prefs()?.getInt(KEY_PORT, -1)?.takeIf { it in 1..65535 }
                    override fun save(port: Int) { prefs()?.edit()?.putInt(KEY_PORT, port)?.apply() }
                },
                mdnsTimeoutMs = 2_000,
                scan = LocalPortScan(NioPortScanner(), hosts = { listOf(AdbConnectPort.LOCALHOST) }),
            )
            val opened = try {
                picker.connect { host, port -> AdbConnection.open(host, port, tls) }
            } catch (e: Exception) {
                lastError = e.message ?: e.toString()
                throw e
            }
            lastError = null
            connection = opened
            opened
        }
    }

    /** Drops the connection (the key and the pairing stay). */
    fun disconnect() {
        runCatching { connection?.close() }
        connection = null
    }

    /** Unpairs: the key goes too. The device's record is removed by the user in the system's paired-devices list. */
    fun forget() {
        disconnect()
        identities().forget()
        prefs()?.edit()?.putBoolean(KEY_PAIRED, false)?.remove(KEY_PORT)?.apply()
    }

    /**
     * Runs [script] as the shell user through `exec:` and returns its exit code and output. The script travels
     * base64-encoded, so no quoting of the script itself can go wrong on the way to the device's shell.
     */
    suspend fun exec(script: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        if (!isPaired()) return@withContext ShellResult(-1, "not paired with this phone's wireless debugging")
        val first = try {
            connect()
        } catch (e: Exception) {
            return@withContext ShellResult(-1, e.message ?: "cannot connect to adbd")
        }
        try {
            run(first, script, timeoutMs)
        } catch (e: Exception) {
            // The port is gone when wireless debugging is switched off or restarted: reconnect once and try again.
            disconnect()
            val second = try {
                connect()
            } catch (e2: Exception) {
                return@withContext ShellResult(-1, e2.message ?: "cannot connect to adbd")
            }
            try {
                run(second, script, timeoutMs)
            } catch (e2: Exception) {
                ShellResult(-1, e2.message ?: "shell unavailable")
            }
        }
    }

    private fun run(connection: AdbConnection, script: String, timeoutMs: Long): ShellResult {
        val command = shellCommand(script)
        val stream = connection.exec(command)
        val out = ByteArrayOutputStream()
        val started = System.currentTimeMillis()
        try {
            while (true) {
                val left = timeoutMs - (System.currentTimeMillis() - started)
                if (left <= 0) return ShellResult(-1, text(out) + "\ntimed out after ${timeoutMs}ms")
                val chunk = stream.poll(left.coerceAtMost(5_000)) ?: if (stream.ended) break else continue
                out.write(chunk)
                if (out.size() > MAX_OUTPUT) break
            }
        } finally {
            runCatching { stream.close() }
        }
        val text = text(out)
        val marker = text.lastIndexOf(EXIT_MARK)
        if (marker < 0) return ShellResult(0, text.trimEnd())
        val code = text.substring(marker + EXIT_MARK.length).trim().lineSequence().firstOrNull()?.trim()?.toIntOrNull() ?: 0
        return ShellResult(code, text.substring(0, marker).trimEnd())
    }

    private fun text(out: ByteArrayOutputStream): String = out.toString(Charsets.UTF_8.name())

    /**
     * `exec:` hands the command to the device's own shell parser, so the script is carried as base64 and decoded on the
     * device: nothing in the script can be mistaken for quoting, a pipe or a redirection on the way.
     */
    internal fun shellCommand(script: String): String {
        val payload = script + "\nstatus=$?\nprintf '$EXIT_MARK%s\\n' \"\$status\"\n"
        val encoded = java.util.Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
        return "sh -c \"echo $encoded | base64 -d | sh 2>&1\""
    }

    private fun prefs(): SharedPreferences? = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private const val MAX_OUTPUT = 256 * 1024
}
