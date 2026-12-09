package com.phoneuse.agent

import android.content.Context
import android.content.pm.PackageManager
import com.phoneuse.playbook.PlaybookStore
import com.phoneuse.phone.AndroidNotificationSource
import com.phoneuse.phone.NotificationStore

/** The app's label as the launcher shows it; the package name when the app cannot be read. */
internal fun appLabelOf(context: Context, packageName: String): String = try {
    val info = context.packageManager.getApplicationInfo(packageName, 0)
    context.packageManager.getApplicationLabel(info).toString()
} catch (e: PackageManager.NameNotFoundException) {
    packageName
} catch (e: Exception) {
    packageName
}

/** The installed app's version name; "unknown" when it cannot be read. */
internal fun versionOf(context: Context, packageName: String): String = try {
    context.packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
} catch (e: PackageManager.NameNotFoundException) {
    "unknown"
} catch (e: Exception) {
    "unknown"
}

/**
 * The app guides on the phone, for the run that reaches an app: the note added to the model's input next to the
 * remembered tips (see [ToolRegistry] and AgentRunner's appTips). Empty when no guide was saved for [packageName].
 */
internal fun playbookNoteFor(context: Context, packageName: String): String? =
    runCatching { PlaybookStore.of(context.filesDir).forPackage(packageName)?.note() }.getOrNull()

/** The notification source the OTP tools read, built the same way the messaging tools build theirs. */
internal fun otpActionFor(context: Context): OtpQuickAction =
    OtpQuickAction(AndroidNotificationSource(context, NotificationStore.get(context)))
