package com.phoneuse.agent

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings
import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.TimeUnit

/**
 * The tools that read and change the phone itself rather than the screen: the clipboard, how long each app was in
 * front, and a shortcut into a Settings page. None of them touches the accessibility tree, so they work on a locked
 * screen tree, inside a game, or before any screen was read.
 *
 * The phone is read through [context] directly (see [ToolDeps.context]); a run without one does not offer these tools.
 */
internal class DeviceExtrasModule(private val context: Context) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "clipboard_read",
            "The text copied to the clipboard right now, or nothing. Reads on the phone.",
            schema(),
        ),
        ToolSpec(
            "clipboard_write",
            "Copy text to the clipboard so the user can paste it anywhere.",
            schema(required = listOf("text"), props = mapOf("text" to prop("string", "The text to copy."))),
        ),
        ToolSpec(
            "app_usage_stats",
            "How long each app was in front over the last hours: [{package, minutes, last_used_min_ago}], longest " +
                "first. Needs the usage-access permission, asked for from Settings.",
            schema(
                props = mapOf(
                    "hours" to prop("integer", "How far back (default 24, at most 168)."),
                    "limit" to prop("integer", "At most this many apps (default 15, at most 40)."),
                ),
            ),
        ),
        ToolSpec(
            "open_settings",
            "Open a page of the phone's Settings app, e.g. wifi, bluetooth, display, sound, battery, apps, " +
                "notifications, accessibility, usage, developer, location.",
            schema(
                required = listOf("page"),
                props = mapOf(
                    "page" to enumProp(
                        "Which page.",
                        listOf(
                            "settings", "wifi", "bluetooth", "mobile_data", "display", "sound", "battery", "apps",
                            "notifications", "accessibility", "usage", "developer", "location", "security", "language",
                        ),
                    ),
                ),
            ),
        ),
        ToolSpec(
            "background_screenshot",
            "Capture the screen through a mirrored VirtualDisplay instead of the accessibility screenshot: it works " +
                "while another app is in front and on a surface the element tree does not describe. The user allows it " +
                "once with the system's own dialog.",
            schema(props = mapOf("max_edge" to prop("integer", "Longest side of the picture in pixels (default 1280)."))),
        ),
        ToolSpec(
            "list_displays",
            "The displays this phone has: [{id, name, width, height, state, default}]. A second display is a monitor " +
                "or a cast; background_screenshot mirrors the built-in one.",
            schema(),
        ),
    )

    /** The phone's own state and the user's own clipboard, not text someone sent. */
    override val userText: Set<String> = setOf(
        "clipboard_read", "clipboard_write", "app_usage_stats", "open_settings", "list_displays",
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "clipboard_read" -> ToolResult(readClipboard(), null, null, null)
        "clipboard_write" -> {
            val text = args.str("text") ?: throw ArgException("text required")
            writeClipboard(text)
            ToolResult(tr("Copied ${text.length} characters to the clipboard.", "클립보드에 ${text.length}자를 복사했어요."), null, null, null)
        }
        "app_usage_stats" -> ToolResult(usage(args.int("hours") ?: 24, args.int("limit") ?: 15), null, null, null)
        "open_settings" -> ToolResult(openSettings(args.str("page") ?: "settings"), null, null, null)
        "background_screenshot" -> backgroundScreenshot(args.int("max_edge") ?: 1280)
        "list_displays" -> ToolResult(displays(), null, null, null)
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }

    // ---- clipboard ----------------------------------------------------------------------------

    private suspend fun readClipboard(): String = withContext(Dispatchers.Main) {
        val manager = context.getSystemService(ClipboardManager::class.java)
            ?: return@withContext tr("ERROR: no clipboard on this phone", "ERROR: 이 휴대폰에는 클립보드가 없어요")
        // Android 10+ hides the clipboard from an app that is not in front; the message says so rather than "empty".
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasWindowFocus()) {
            return@withContext tr(
                "ERROR: Android only shows the clipboard to the app in front; open OpenPhoneUse first",
                "ERROR: 안드로이드는 화면에 있는 앱에만 클립보드를 보여줘요. OpenPhoneUse를 먼저 열어 주세요",
            )
        }
        val clip = manager.primaryClip ?: return@withContext ""
        val text = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).coerceToText(context)?.toString() }
            .joinToString("\n")
        text.take(MAX_CLIP_CHARS)
    }

    private suspend fun writeClipboard(text: String) = withContext(Dispatchers.Main) {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return@withContext
        manager.setPrimaryClip(ClipData.newPlainText("OpenPhoneUse", text))
    }

    /** Whether one of our activities is in front; the clipboard of another app stays private. */
    private fun hasWindowFocus(): Boolean = com.phoneuse.app.AppGraph.appInFront.value

    // ---- usage --------------------------------------------------------------------------------

    private fun usage(hours: Int, limit: Int): String {
        if (!usageAccess()) {
            return tr(
                "ERROR: usage access is off. Turn it on in Settings > Apps > Special access > Usage access for OpenPhoneUse.",
                "ERROR: 사용 정보 접근이 꺼져 있어요. 설정 > 앱 > 특수 접근 > 사용 정보 접근에서 OpenPhoneUse를 허용해 주세요.",
            )
        }
        val manager = context.getSystemService(UsageStatsManager::class.java)
            ?: return tr("ERROR: usage stats unavailable", "ERROR: 사용 정보를 읽을 수 없어요")
        val now = System.currentTimeMillis()
        val from = now - TimeUnit.HOURS.toMillis(hours.coerceIn(1, 168).toLong())
        val stats = try {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_BEST, from, now)
        } catch (e: SecurityException) {
            return tr("ERROR: usage access was refused", "ERROR: 사용 정보 접근이 거부됐어요")
        } ?: emptyList()
        val byPackage = HashMap<String, Long>()
        val lastUsed = HashMap<String, Long>()
        for (s in stats) {
            if (s.totalTimeInForeground <= 0) continue
            byPackage.merge(s.packageName, s.totalTimeInForeground, Long::plus)
            lastUsed.merge(s.packageName, s.lastTimeUsed) { a, b -> maxOf(a, b) }
        }
        if (byPackage.isEmpty()) {
            return tr("No app was in front in the last $hours hours.", "최근 ${hours}시간 동안 앞에 있던 앱이 없어요.")
        }
        val top = byPackage.entries.sortedByDescending { it.value }.take(limit.coerceIn(1, 40))
        val json = buildJsonArray {
            for ((pkg, ms) in top) {
                val ago = ((now - (lastUsed[pkg] ?: now)).coerceAtLeast(0) / 60_000L).toInt()
                add(
                    buildJsonObject {
                        put("package", pkg)
                        put("minutes", (ms / 60_000L).toInt())
                        put("last_used_min_ago", ago)
                        put("label", label(pkg))
                    },
                )
            }
        }
        return json.toString()
    }

    private fun usageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun label(packageName: String): String = try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        packageName
    }

    // ---- background capture -------------------------------------------------------------------

    /**
     * The mirrored VirtualDisplay's picture (see [com.phoneuse.service.VirtualDisplaySupport]). Without the user's
     * one-time consent the system dialog is opened and the call says so; the next call has the picture.
     */
    private suspend fun backgroundScreenshot(maxEdge: Int): ToolResult {
        if (com.phoneuse.service.VirtualDisplaySupport.projection == null) {
            val started = try {
                com.phoneuse.service.ProjectionPermissionActivity.start(context)
                true
            } catch (e: Exception) {
                false
            }
            return ToolResult(
                if (started) {
                    tr(
                        "The user must allow screen capture once: the system dialog is open. Call background_screenshot again after they allow it.",
                        "화면 캡처를 한 번 허용해야 해요. 시스템 창을 띄웠으니 허용한 뒤 background_screenshot을 다시 부르세요.",
                    )
                } else {
                    tr("ERROR: the capture permission dialog could not be opened", "ERROR: 화면 캡처 허용 창을 열지 못했어요")
                },
                null, null, null,
            )
        }
        val jpeg = com.phoneuse.service.VirtualDisplaySupport.captureJpeg(context, maxEdge.coerceIn(320, 2048))
            ?: return ToolResult(
                tr("ERROR: the mirrored display gave no picture", "ERROR: 미러링된 화면에서 그림을 받지 못했어요"),
                null, null, null,
            )
        return ToolResult(
            tr("OK: the screen as a mirrored VirtualDisplay (no element numbers on it).", "OK: 가상 디스플레이로 미러링한 화면이에요 (요소 번호는 없어요)."),
            null, jpeg, null,
        )
    }

    private fun displays(): String {
        val list = com.phoneuse.service.VirtualDisplaySupport.displays(context)
        if (list.isEmpty()) return tr("No display was reported.", "표시된 화면이 없어요.")
        return list.joinToString("\n") { d ->
            "${d.id} | ${d.name} | ${d.width}x${d.height} | state ${d.state}" + if (d.isDefault) " | default" else ""
        }
    }

    // ---- settings -----------------------------------------------------------------------------
    private fun openSettings(page: String): String {
        val action = SETTINGS_PAGES[page] ?: Settings.ACTION_SETTINGS
        return try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            tr("Opened the $page settings.", "$page 설정을 열었어요.")
        } catch (e: Exception) {
            tr("ERROR: this phone has no Settings page for $page", "ERROR: 이 휴대폰에는 $page 설정 화면이 없어요")
        }
    }

    private companion object {
        const val MAX_CLIP_CHARS = 4000

        val SETTINGS_PAGES = mapOf(
            "settings" to Settings.ACTION_SETTINGS,
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "mobile_data" to Settings.ACTION_DATA_ROAMING_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to "android.settings.BATTERY_SAVER_SETTINGS",
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "notifications" to "android.settings.NOTIFICATION_ASSISTANT_SETTINGS",
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "usage" to Settings.ACTION_USAGE_ACCESS_SETTINGS,
            "developer" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "security" to Settings.ACTION_SECURITY_SETTINGS,
            "language" to Settings.ACTION_LOCALE_SETTINGS,
        )
    }
}
