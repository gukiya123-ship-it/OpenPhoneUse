package com.phoneuse.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.phoneuse.agent.GlobalAction
import com.phoneuse.agent.LocalFastStart
import com.phoneuse.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The handset side of a [LocalFastStart] command: the few actions a phone can take on its own, done before any model
 * is asked, so "설정 열어" opens Settings in about a quarter of a second instead of after a round trip and a step.
 *
 * [run] returns the line Daisy answers with when the command is finished, and null when it is not: the action failed
 * (no such app, the phone is busy), or this is a search inside an app — the app is opened and the agent carries on
 * with the screen it shows, so the answer comes from there.
 */
object LocalCommandRunner {

    /** Carries out [command]; the sentence to answer with, or null when the run has to go on by itself. */
    suspend fun run(context: Context, command: LocalFastStart.Command): String? = when (command) {
        LocalFastStart.Command.Back -> {
            val done = runCatching { LiveDeviceController.globalAction(GlobalAction.BACK) }.getOrDefault(false)
            if (done) tr("Went back.", "뒤로 이동했어요.") else null
        }

        LocalFastStart.Command.Home -> {
            val done = runCatching { LiveDeviceController.globalAction(GlobalAction.HOME) }.getOrDefault(false)
            if (done) tr("Went home.", "홈으로 이동했어요.") else null
        }

        is LocalFastStart.Command.OpenApp -> launch(context, command.name)
            ?.let { label -> tr("Opened $label.", "$label 열었어요.") }

        is LocalFastStart.Command.WebSearch -> {
            val done = open(context, Uri.parse(command.url))
            if (done) {
                tr(
                    "Searched ${command.site} for \"${command.words}\".",
                    "${command.site}에서 '${command.words}'를 검색했어요.",
                )
            } else {
                null
            }
        }

        // The app is opened and the screen handed to the agent: the search itself needs the app's own screen.
        is LocalFastStart.Command.AppSearch -> {
            launch(context, command.app)
            null
        }

        // The device itself, through the system's own APIs and intents: no model, no screen, about a tenth of a second.
        is LocalFastStart.Command.Volume -> setVolume(context, command)

        is LocalFastStart.Command.Alarm -> setAlarm(context, command)

        is LocalFastStart.Command.Timer -> setTimer(context, command)

        is LocalFastStart.Command.Dial -> dial(context, command)

        is LocalFastStart.Command.SettingsPanel -> openPanel(context, command)
    }

    /** The media volume to [LocalFastStart.Command.Volume.level] percent, or one step up/down. */
    private fun setVolume(context: Context, command: LocalFastStart.Command.Volume): String? {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return null
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val now = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        val target = when {
            command.step > 0 -> (now + max / 10).coerceAtMost(max)
            command.step < 0 -> (now - max / 10).coerceAtLeast(0)
            else -> Math.round(max * command.level / 100f)
        }
        val done = runCatching {
            audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, android.media.AudioManager.FLAG_SHOW_UI)
        }.isSuccess
        if (!done) return null
        val percent = Math.round(target * 100f / max)
        return tr("Media volume is at $percent%.", "미디어 볼륨을 $percent%로 맞췄어요.")
    }

    /** The phone's own alarm clock: the system app rings it, so a reboot and Doze keep it. */
    private fun setAlarm(context: Context, command: LocalFastStart.Command.Alarm): String? {
        val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(android.provider.AlarmClock.EXTRA_HOUR, command.hour)
            .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, command.minute)
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, tr("Daisy alarm", "데이지 알람"))
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) return null
        return tr(
            "Alarm set for %02d:%02d.".format(command.hour, command.minute),
            "알람을 %02d:%02d로 맞췄어요.".format(command.hour, command.minute),
        )
    }

    /** The phone's own countdown timer. */
    private fun setTimer(context: Context, command: LocalFastStart.Command.Timer): String? {
        val intent = Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, command.seconds)
            .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
            .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, tr("Daisy timer", "데이지 타이머"))
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) return null
        val minutes = command.seconds / 60
        val text = if (command.seconds % 60 == 0 && minutes > 0) tr("$minutes min", "${minutes}분") else tr("${command.seconds} sec", "${command.seconds}초")
        return tr("Timer set for $text.", "타이머를 ${text}로 맞췄어요.")
    }

    /** The dialer with the number in it: the call itself is the user's own press (no CALL_PHONE needed). */
    private fun dial(context: Context, command: LocalFastStart.Command.Dial): String? {
        val number = command.number.filter { it.isDigit() || it == '+' }
        if (number.isEmpty()) return null
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) return null
        return tr("Dialed $number.", "$number 번호를 눌러 뒀어요. 통화 버튼만 누르면 돼요.")
    }

    /**
     * The Wi-Fi or Bluetooth panel: Android does not let an app flip these switches any more, so the phone opens the
     * switch itself and says so — one tap instead of an answer that pretends it was done.
     */
    private fun openPanel(context: Context, command: LocalFastStart.Command.SettingsPanel): String? {
        val action = if (command.kind == "bluetooth") android.provider.Settings.ACTION_BLUETOOTH_SETTINGS else android.provider.Settings.ACTION_WIFI_SETTINGS
        val opened = runCatching {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!opened) return null
        return if (command.kind == "bluetooth") {
            tr("Opened Bluetooth settings: the switch there is one tap.", "블루투스 설정을 열었어요. 거기 스위치만 누르면 돼요.")
        } else {
            tr("Opened Wi-Fi settings: the switch there is one tap.", "와이파이 설정을 열었어요. 거기 스위치만 누르면 돼요.")
        }
    }

    /**
     * Opens the app whose label matches [name] (an exact label first, then one that contains it), and returns the label
     * it opened; null when no installed app matches, so the agent can look for another way. A package that will not
     * start is null too.
     */
    private suspend fun launch(context: Context, name: String): String? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
            .distinctBy { it.activityInfo.packageName }
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().equals(name, ignoreCase = true) }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().contains(name, ignoreCase = true) }
            ?: return@withContext null
        val label = hit.loadLabel(pm).toString()
        val start = pm.getLaunchIntentForPackage(hit.activityInfo.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return@withContext null
        val opened = runCatching { context.startActivity(start) }.isSuccess
        if (opened) label else null
    }

    /** Opens [uri] in whichever app takes it; false when nothing does or the phone refuses it. */
    private suspend fun open(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val view = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(view) }.isSuccess
    }
}
