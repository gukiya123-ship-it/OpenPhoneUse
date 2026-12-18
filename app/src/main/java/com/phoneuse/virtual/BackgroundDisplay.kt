package com.phoneuse.virtual

import android.content.Context
import com.phoneuse.i18n.tr
import com.phoneuse.service.KeepAlive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * A second screen the phone renders while the user keeps their own: an Android overlay display (the same mechanism
 * as Developer options' "Simulate secondary displays") that apps are started on, tapped on and captured from, all
 * through the shell user.
 *
 * Nothing here is drawn over the user's screen and nothing steals focus: the app on the background display runs on
 * its own displayId, so the phone in their hand keeps showing what they were doing.
 *
 * It needs the shell user (see [ShellAccess]): Shizuku when it is running on the phone and this app is allowed, or
 * the app's own adb connection paired once over wireless debugging. The app's own uid cannot create an overlay
 * display or inject input into it; without either route the calls say so and change nothing.
 */
object BackgroundDisplay {
    private const val PREFS = "background_display"

    /** The reason the background display holds the process keep-alive (see [KeepAlive]). */
    private const val KEEP_ALIVE = "background"
    private const val KEY_ON = "on"
    private const val KEY_ID = "display_id"
    private const val KEY_SIZE = "size"
    private const val KEY_PREFER = "prefer_background"

    /** The display the background work runs on, or null when no display is up. */
    @Volatile
    var displayId: Int? = null
        private set

    private val _active = MutableStateFlow(false)

    /** Reactive state of whether the secondary background display is currently up. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _preferBackground = MutableStateFlow(false)

    /** Reactive toggle for running floating-button / agent tasks on the background display by default. */
    val preferBackgroundFlow: StateFlow<Boolean> = _preferBackground.asStateFlow()

    private val _runningApp = MutableStateFlow<String?>(null)

    /** Last package launched on the background display, or null when idle/off. */
    val runningApp: StateFlow<String?> = _runningApp.asStateFlow()

    /** Loads persisted preference flags into the in-memory StateFlows. */
    fun initState(context: Context) {
        val p = prefs(context)
        _preferBackground.value = p.getBoolean(KEY_PREFER, false)
        _active.value = p.getBoolean(KEY_ON, false) && displayId != null
    }

    /** Whether background mode is on (a display is up and its id is known). */
    fun isOn(context: Context): Boolean = prefs(context).getBoolean(KEY_ON, false) && displayId != null

    /** Whether tasks should default to the background display so the user can keep using other apps. */
    fun preferBackground(context: Context): Boolean {
        val v = prefs(context).getBoolean(KEY_PREFER, false)
        if (_preferBackground.value != v) _preferBackground.value = v
        return v
    }

    /** Persists and publishes the user's preference for running tasks on the background display. */
    fun setPreferBackground(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREFER, enabled).apply()
        _preferBackground.value = enabled
        // The background display is a background task of its own: with the toggle on it holds the keep-alive
        // (media session + wake lock) so the system does not freeze the apps running on it between runs.
        if (enabled && isOn(context)) KeepAlive.acquire(context, KEEP_ALIVE) else KeepAlive.release(context, KEEP_ALIVE)
    }

    /** Re-discovers an existing overlay display after app restart if background mode was left on. */
    suspend fun syncIfNeeded(context: Context): Int? {
        displayId?.let {
            _active.value = true
            return it
        }
        if (!prefs(context).getBoolean(KEY_ON, false)) return null
        if (!ShellAccess.ensureShellUser()) return null
        val found = discover() ?: return null
        displayId = found
        _active.value = true
        prefs(context).edit().putInt(KEY_ID, found).apply()
        if (_preferBackground.value || preferBackground(context)) KeepAlive.acquire(context, KEEP_ALIVE)
        return found
    }

    /** The display id remembered from the last run, for a status line before anything is created. */
    fun lastDisplayId(context: Context): Int? = prefs(context).getInt(KEY_ID, -1).takeIf { it >= 0 }

    /**
     * Brings a background display up (or reuses the one already up) and returns its id, or a message saying why it
     * could not. The shell user comes from Shizuku when it is ready, otherwise from the app's own ADB.
     */
    suspend fun enable(context: Context, width: Int = 1080, height: Int = 2400, dpi: Int = 420): Result<Int> {
        if (!ShellAccess.ensureShellUser()) {
            return Result.failure(IllegalStateException(noShellMessage()))
        }
        val size = "${width}x$height/$dpi"
        val created = ShellAccess.exec("settings put global overlay_display_devices '$size'", 20_000)
        if (!created.ok) return Result.failure(IllegalStateException(created.output.ifBlank { "display creation failed" }))
        // The system takes a moment to bring the new display up; poll quickly so the first picture is not late.
        var id: Int? = null
        repeat(13) {
            if (id == null) {
                delay(200)
                id = discover()
            }
        }
        val found = id ?: return Result.failure(
            IllegalStateException(
                tr(
                    "The display was set but the system did not report it. Try again, or check that the phone allows secondary displays.",
                    "디스플레이는 설정했지만 시스템이 알려주지 않았어요. 다시 시도하거나 보조 디스플레이 허용 여부를 확인하세요.",
                ),
            ),
        )
        displayId = found
        _active.value = true
        prefs(context).edit().putBoolean(KEY_ON, true).putInt(KEY_ID, found).putString(KEY_SIZE, size).apply()
        // A fresh overlay display starts as freeform on some builds; fullscreen keeps app coordinates equal to pixels.
        ShellAccess.exec("wm set-display-windowing-mode -d $found 1", 8_000)
        // Whatever runs on it is background work the system must not freeze, even between the agent's steps.
        KeepAlive.acquire(context, KEEP_ALIVE)
        return Result.success(found)
    }

    /** Takes the background display down; apps on it are stopped by the system. */
    suspend fun disable(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val result = ShellAccess.exec("settings put global overlay_display_devices null", 15_000)
        displayId = null
        _active.value = false
        _runningApp.value = null
        _preferBackground.value = false
        prefs(context).edit().putBoolean(KEY_ON, false).putBoolean(KEY_PREFER, false).remove(KEY_ID).apply()
        KeepAlive.release(context, KEEP_ALIVE)
        if (result.ok) Result.success(Unit) else Result.failure(IllegalStateException(result.output))
    }

    /** Starts [packageName] on the background display, from its launcher activity. */
    suspend fun openApp(packageName: String): Result<String> {
        val id = displayId ?: return Result.failure(IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")))
        val resolved = ShellAccess.exec(
            "cmd package resolve-activity --brief $packageName | tail -n 1",
            10_000,
        )
        val component = resolved.output.lineSequence().map { it.trim() }.lastOrNull { it.contains('/') }
            ?: return Result.failure(IllegalStateException(resolved.output.ifBlank { "no launcher activity for $packageName" }))
        val start = ShellAccess.exec(
            "am start --display $id -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $component",
            20_000,
        )
        if (!start.ok || "Error" in start.output) return Result.failure(IllegalStateException(start.output.trim()))
        _runningApp.value = packageName
        return Result.success(component)
    }

    suspend fun tap(x: Int, y: Int): Result<Unit> = input("tap $x $y")

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Result<Unit> =
        input("swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(50, 5000)}")

    suspend fun longPress(x: Int, y: Int): Result<Unit> =
        input("swipe $x $y $x $y 700")

    /** Types [text] into whatever has focus on the background display. */
    suspend fun text(value: String): Result<Unit> {
        val escaped = value.replace("%", "%%").replace(" ", "%s").replace("'", "")
        return input("text '$escaped'")
    }

    suspend fun key(code: Int): Result<Unit> = input("keyevent $code")

    /**
     * A PNG of the background display. The file goes through the app's own external files directory, which the shell
     * user may write to and the app may read.
     */
    suspend fun screenshot(context: Context, name: String = "background-display.png"): Result<ByteArray> = withContext(Dispatchers.IO) {
        val id = displayId ?: return@withContext Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        if (!dir.isDirectory) dir.mkdirs()
        val file = File(dir, name)
        if (file.exists()) file.delete()
        val shot = ShellAccess.exec("screencap -d $id -p '${file.absolutePath}'", 20_000)
        if (!shot.ok) return@withContext Result.failure(IllegalStateException(shot.output.trim().ifBlank { "screencap failed" }))
        val bytes = if (file.isFile) file.readBytes() else ByteArray(0)
        if (bytes.isEmpty()) return@withContext Result.failure(IllegalStateException("the display gave no picture"))
        Result.success(bytes)
    }

    /** The displays the phone reports, one line each (for a status line). */
    suspend fun listDisplays(): String {
        val out = ShellAccess.exec("dumpsys display | grep -E 'Display [0-9]+:|mDisplayId=|overlay:' | head -n 40", 15_000)
        return out.output.trim().ifEmpty { "no display information" }
    }

    /**
     * Finds the overlay display the system created, from `dumpsys display`.
     *
     * Only the lines that carry a display's header, id and name are read, and the whole dump is searched: One UI
     * lists enough displays that the overlay can sit far below the first screenful, and cutting the dump to a line
     * count (as this did before) made the app miss it and stay "off" while the system's own second screen was up.
     */
    private suspend fun discover(): Int? {
        displayId?.let { return it }
        val out = ShellAccess.exec(
            "dumpsys display | grep -E 'Display [0-9]+:|mDisplayId=|DisplayInfo' | cut -c1-600",
            20_000,
        ).output
        return DisplayDump.overlayDisplayId(out)
    }

    private suspend fun input(command: String): Result<Unit> {
        val id = displayId ?: return Result.failure(
            IllegalStateException(tr("Background mode is off.", "백그라운드 모드가 꺼져 있어요.")),
        )
        val result = ShellAccess.exec("input -d $id $command", 15_000)
        return if (result.ok) Result.success(Unit) else Result.failure(IllegalStateException(result.output.trim()))
    }

    fun noShellMessage(): String = tr(
        "This needs the shell user: start Shizuku and allow Daisy there (Settings > Shizuku shell), or connect this " +
            "phone's wireless debugging once with its six-digit code (Settings > Connect wireless debugging), then " +
            "turn background mode on again.",
        "셸 권한이 필요해요. Shizuku 앱을 실행해 데이지를 허용하거나(설정 › 시주쿠(Shizuku) 셸), 설정 > 무선 디버깅 " +
            "연결에서 6자리 코드로 한 번만 연결한 뒤 백그라운드 모드를 다시 켜 주세요.",
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
