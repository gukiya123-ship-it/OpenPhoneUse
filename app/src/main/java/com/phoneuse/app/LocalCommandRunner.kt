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
