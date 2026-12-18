package com.phoneuse.ui.settings

import com.phoneuse.i18n.tr
import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import com.phoneuse.phone.PhoneUseNotificationListener
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.accessibility.AccessibilityRequest

enum class PermissionKey { ACCESSIBILITY, ALL_FILES, NOTIFICATIONS, NOTIFICATION_ACCESS, ASSISTANT, BATTERY }

data class PermissionStatus(
    val key: PermissionKey,
    val title: String,
    /** Why the app needs it. */
    val purpose: String,
    val granted: Boolean,
    /** Extra guidance shown while not granted (or always, for the assistant row). */
    val hint: String?,
)

/** The permission checklist of the settings screen: what is granted, and where to grant it. */
object Permissions {
    fun check(context: Context): List<PermissionStatus> = PermissionKey.entries.map { status(context, it) }

    fun status(context: Context, key: PermissionKey): PermissionStatus = when (key) {
        PermissionKey.ACCESSIBILITY -> PermissionStatus(
            key, tr("Accessibility service", "접근성 서비스"), tr("Reads the screen and taps for you", "화면을 읽고 대신 눌러요"), accessibilityOn(context),
            tr("If Daisy is greyed out in the list: Settings › Apps › Daisy › top-right ⋮ › Allow restricted settings, then turn it on again.", "목록에서 데이지가 회색으로 막혀 있으면: 설정 › 애플리케이션 › 데이지 › 오른쪽 위 ⋮ › ‘제한된 설정 허용’ 후 다시 켜 주세요."),
        )
        PermissionKey.ALL_FILES -> PermissionStatus(
            key, tr("All files access", "모든 파일 접근"), tr("Tidies your Downloads and Photos folders", "다운로드·사진 폴더를 정리해요"), Environment.isExternalStorageManager(), null,
        )
        PermissionKey.NOTIFICATIONS -> PermissionStatus(
            key, tr("Notifications", "알림"), tr("Tells you the result even when the app is closed", "앱을 닫아도 작업 결과를 알려줘요"),
            context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true, null,
        )
        PermissionKey.NOTIFICATION_ACCESS -> PermissionStatus(
            key, tr("Notification access", "알림 읽기"), tr("Groups incoming notifications into replies, money and parcels", "받은 알림을 답장·돈·택배로 묶어 요약해요"), PhoneUseNotificationListener.enabled(context),
            tr("Notification text stays on your phone for 7 days and goes to the model only when you ask for a summary.", "알림 내용은 폰 안에만 7일 동안 두고, 요약을 부탁할 때만 모델에 보내요."),
        )
        PermissionKey.ASSISTANT -> PermissionStatus(
            key, tr("Default digital assistant", "기본 디지털 어시스턴트"), tr("Call it with the side button", "측면 버튼으로 바로 불러요"), assistantHeld(context),
            tr("Galaxy: Settings › Advanced features › Side key › Press and hold › choose Wake digital assistant to call it with the side button.", "갤럭시: 설정 › 유용한 기능 › 측면 버튼 › 길게 누르기 › ‘디지털 어시스턴트 깨우기’를 고르면 측면 버튼으로 불러요."),
        )
        PermissionKey.BATTERY -> PermissionStatus(
            key, tr("Battery optimization exemption", "배터리 최적화 예외"), tr("Long tasks and \"데이지야\" keep running", "긴 작업과 \"데이지야\" 호출어가 계속 돌아요"),
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true,
            tr(
                "With it on, the system never freezes Daisy in the background: the accessibility service keeps reading the screen and the wake word keeps listening while you are in another app. Galaxy: Settings › Battery › Background usage limits › make sure Daisy is not in \"Sleeping apps\"; then turn this on.",
                "켜 두면 시스템이 백그라운드에서 데이지를 잠재우지 않아요. 다른 앱을 쓰는 동안에도 접근성 서비스가 화면을 읽고 호출어가 계속 듣습니다. 갤럭시는 설정 › 배터리 › 백그라운드 사용 제한에서 데이지가 '절전 앱'에 들어 있지 않은지 확인한 뒤 이 항목을 켜 주세요.",
            ),
        )
    }

    /** Whether the accessibility service is connected or enabled in the system settings (v0.0.78: also used by the card). */
    fun accessibilityOn(context: Context): Boolean {
        if (PhoneUseAccessibilityService.connected.value) return true
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, PhoneUseAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Whether Daisy is the phone's default digital assistant: by the role where the phone has one, and by the
     *  system's own secure setting (the assistant component) everywhere else. */
    private fun assistantHeld(context: Context): Boolean {
        val rm = context.getSystemService(RoleManager::class.java)
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) return true
        val chosen = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
        return chosen.contains(context.packageName)
    }

    /**
     * "모든 권한 한 번에 켜기": with the app's own ADB connection (무선 디버깅 페어링) every switch is turned on from
     * the shell user at once — accessibility, over other apps, all files, notification access, battery exemption and
     * the runtime permissions this build declares. Without it nothing can be granted from inside the app, so this
     * returns what is still missing and the screen opens those pages one by one instead.
     */
    suspend fun grantAll(context: Context): PermissionKey? {
        val pkg = context.packageName
        val missing = PermissionKey.entries.filter { !status(context, it).granted }
        if (missing.isEmpty()) return null
        if (!com.phoneuse.virtual.ShellAccess.isShellUser()) return missing.first()
        val component = ComponentName(context, PhoneUseAccessibilityService::class.java).flattenToString()
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val services = if (current.split(':').any { it.equals(component, ignoreCase = true) }) current else listOf(current, component).filter { it.isNotBlank() }.joinToString(":")
        val listener = ComponentName(context, PhoneUseNotificationListener::class.java).flattenToString()
        val listenersNow = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val listeners = if (listenersNow.contains(listener)) listenersNow else listOf(listenersNow, listener).filter { it.isNotBlank() }.joinToString(":")
        // Every permission this build declares that Android calls dangerous, not a sample of them: one tap has to
        // leave nothing off (v0.0.54: "모든 권한 리미트 해제").
        val runtime = listOf(
            android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.CAMERA,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.WRITE_CONTACTS,
            android.Manifest.permission.READ_CALENDAR,
            android.Manifest.permission.WRITE_CALENDAR,
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.SEND_SMS,
            android.Manifest.permission.RECEIVE_SMS,
            android.Manifest.permission.RECEIVE_MMS,
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.WRITE_CALL_LOG,
            android.Manifest.permission.CALL_PHONE,
            android.Manifest.permission.ANSWER_PHONE_CALLS,
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.READ_PHONE_NUMBERS,
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            android.Manifest.permission.READ_MEDIA_IMAGES,
            android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            android.Manifest.permission.ACCESS_MEDIA_LOCATION,
            android.Manifest.permission.BLUETOOTH_CONNECT,
        )
        val script = buildString {
            append("settings put secure enabled_accessibility_services '").append(services).append("'; ")
            append("settings put secure accessibility_enabled 1; ")
            append("settings put secure enabled_notification_listeners '").append(listeners).append("'; ")
            append("appops set ").append(pkg).append(" SYSTEM_ALERT_WINDOW allow; ")
            append("appops set ").append(pkg).append(" MANAGE_EXTERNAL_STORAGE allow; ")
            append("appops set ").append(pkg).append(" SCHEDULE_EXACT_ALARM allow; ")
            // v0.0.77 "모든 권한 다 풀어놔": every remaining special access a tool can use — usage stats, full-screen
            // intents (the wake word's sheet), Do Not Disturb access and installing the app's own updates.
            append("appops set ").append(pkg).append(" GET_USAGE_STATS allow; ")
            append("appops set ").append(pkg).append(" USE_FULL_SCREEN_INTENT allow; ")
            append("appops set ").append(pkg).append(" ACCESS_NOTIFICATION_POLICY allow; ")
            append("appops set ").append(pkg).append(" REQUEST_INSTALL_PACKAGES allow; ")
            append("cmd notification allow_listener ").append(listener).append(" 2>/dev/null; ")
            append("dumpsys deviceidle whitelist +").append(pkg).append("; ")
            // The app's own ADB client keeps wireless debugging connected across reboots and sleeps too.
            append("settings put global adb_wifi_enabled 1 2>/dev/null; ")
            // The default digital assistant, where the phone has the role (Android 10+): the same one-tap result the
            // role dialog gives, without the dialog.
            append("cmd role add-role-holder android.app.role.ASSISTANT ").append(pkg).append(" 2>/dev/null; ")
            for (permission in runtime) append("pm grant ").append(pkg).append(' ').append(permission).append(" 2>/dev/null; ")
            append("echo done")
        }
        com.phoneuse.virtual.ShellAccess.exec(script, 20_000)
        return PermissionKey.entries.firstOrNull { !status(context, it).granted }
    }

    /**
     * "모든 권한·제한 한 번에 풀기": [grantAll] plus every limit the app itself keeps — the send/payment confirmation,
     * the AI safety hold and a paused plan are all put back to their v0.0.52 defaults (off / unlimited), so one tap
     * leaves the app with nothing standing between the user's request and the phone. The default of a fresh install is
     * already this state; the tap guarantees it for an install whose switches were changed.
     */
    suspend fun releaseAll(context: Context): PermissionKey? {
        val settings = com.phoneuse.app.AppGraph.settings
        runCatching { settings.setConfirmSend(false) }
        runCatching { settings.setRiskJudge(false) }
        runCatching { settings.setJevAssist(false) }
        runCatching { settings.setPlanPausedUntil(0L) }
        return grantAll(context)
    }

    /**
     * Opens the system screen for [key]; the first intent that resolves wins. The accessibility screen is reached
     * through Google Play's prominent disclosure first ([AccessibilityRequest]): this returns after putting the
     * notice on screen, and the notice's agree button opens the settings itself.
     */
    fun open(context: Context, key: PermissionKey) {
        if (key == PermissionKey.ACCESSIBILITY && AccessibilityRequest.intercept(context)) return
        openSystem(context, key)
    }

    /** The system screen itself, with no disclosure in front of it ([AccessibilityRequest] only, for accessibility). */
    internal fun openSystem(context: Context, key: PermissionKey) {
        val pkg = Uri.parse("package:${context.packageName}")
        val candidates = when (key) {
            PermissionKey.ACCESSIBILITY -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            PermissionKey.ALL_FILES -> listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            )
            PermissionKey.NOTIFICATIONS -> listOf(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg),
            )
            PermissionKey.NOTIFICATION_ACCESS -> listOf(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(context, PhoneUseNotificationListener::class.java).flattenToString(),
                ),
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            )
            PermissionKey.ASSISTANT -> buildList {
                // The system's own "choose the default digital assistant" dialog first: it names Daisy and sets the
                // role in one step. Older phones without the role fall back to the assistant settings screen.
                val rm = context.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    add(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                }
                add(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            PermissionKey.BATTERY -> listOf(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            )
        }
        for (intent in candidates) {
            // A context that is not an activity (the disclosure's stored context, a service) opens its own task.
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        Toast.makeText(context, tr("Couldn't open the settings screen", "설정 화면을 열 수 없어요"), Toast.LENGTH_SHORT).show()
    }

    /**
     * "다른 앱 위에 표시" (SYSTEM_ALERT_WINDOW): the one special access Android accepts as a reason to open an
     * activity from the background, so the wake word's order sheet can come up by itself while the screen is off.
     * Asked for only next to the wake word, never as part of the phone-permission checklist.
     */
    fun openOverlay(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
        }
        Toast.makeText(context, tr("Couldn't open the settings screen", "설정 화면을 열 수 없어요"), Toast.LENGTH_SHORT).show()
    }
}
