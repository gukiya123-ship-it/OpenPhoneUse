package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.playbook.Playbook
import com.phoneuse.playbook.PlaybookStore
import com.phoneuse.playbook.RoutineRecorderHub
import kotlinx.serialization.json.JsonObject

/**
 * App guides: a routine the user demonstrates once, or a guide the model writes, kept as markdown for one app and
 * offered again whenever a later task reaches that app (see [Playbook.note]).
 *
 * Recording is switched on and off by the model at the user's request; while it runs, the accessibility service
 * hands every tap and screen the user makes to [RoutineRecorderHub], which keeps labels only. The saved guide is
 * read back before it is stored, so a guide that could not be read is refused.
 */
internal class PlaybookModule(
    private val store: PlaybookStore,
    private val appLabel: (String) -> String,
    private val version: (String) -> String,
) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "routine_record_start",
            "Start recording what the user does in an app, to keep it as a guide for next time. Call it when the " +
                "user says they will show you a routine. While it records, they use the app themselves: only the " +
                "buttons they tap and the screens that open are kept, never what they type.",
            schema(),
        ),
        ToolSpec(
            "routine_record_stop",
            "Stop the recording and save it as this app's guide. Returns the saved guide text.",
            schema(),
        ),
        ToolSpec(
            "save_playbook",
            "Save a guide for an app from what you learned on its screens, so a later task in that app starts " +
                "with it. body is markdown: one short numbered line per step, naming the buttons the way the app " +
                "shows them.",
            schema(
                required = listOf("package", "body"),
                props = mapOf(
                    "package" to prop("string", "The app's package name, e.g. com.kakaobank.channel."),
                    "app" to prop("string", "The app's label (optional; taken from the phone when left out)."),
                    "body" to prop("string", "The steps, as markdown lines."),
                ),
            ),
        ),
        ToolSpec(
            "playbook_list",
            "The app guides saved on the phone: [{package, app, tested_version, steps}], newest first.",
            schema(),
        ),
        ToolSpec(
            "playbook_delete",
            "Delete the guide saved for an app.",
            schema(required = listOf("package"), props = mapOf("package" to prop("string", "The app's package name."))),
        ),
    )

    /** The user's own demonstration, read back to them, is not third-party text. */
    override val userText: Set<String> = setOf("routine_record_start", "routine_record_stop", "playbook_list", "playbook_delete")

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult = when (name) {
        "routine_record_start" -> {
            if (RoutineRecorderHub.start()) {
                ToolResult(
                    tr(
                        "Recording. Ask the user to do the routine in the app now, then call routine_record_stop.",
                        "녹화를 시작했어요. 지금 앱에서 하실 동작을 해 달라고 하고, 끝나면 routine_record_stop을 부르세요.",
                    ),
                    null, null, null,
                )
            } else {
                ToolResult(
                    tr("Recording was already on (${RoutineRecorderHub.stepCount} steps so far).", "이미 녹화 중이에요 (지금까지 ${RoutineRecorderHub.stepCount}단계)."),
                    null, null, null,
                )
            }
        }
        "routine_record_stop" -> {
            val recorder = RoutineRecorderHub.stop()
                ?: return ToolResult(tr("ERROR: no recording is running", "ERROR: 녹화 중이 아니에요"), null, null, null)
            val draft = recorder.build(appLabel, version).getOrElse { e ->
                return ToolResult("ERROR: ${e.message}", null, null, null)
            }
            val parsed = PlaybookStore.parse("${draft.packageName}.md", draft.text).getOrElse { e ->
                return ToolResult("ERROR: ${e.message}", null, null, null)
            }
            val saved = store.save(parsed).getOrElse { e ->
                return ToolResult("ERROR: ${e.message}", null, null, null)
            }
            ToolResult(
                tr(
                    "Saved the guide for ${draft.app} (${draft.packageName}, ${draft.steps} of ${draft.recorded} steps) to ${saved.name}.\n\n${parsed.body}",
                    "${draft.app}(${draft.packageName}) 가이드를 저장했어요 (${draft.recorded}단계 중 ${draft.steps}단계).\n\n${parsed.body}",
                ),
                null, null, null,
            )
        }
        "save_playbook" -> {
            val pkg = args.str("package") ?: throw ArgException("package required")
            val body = args.str("body") ?: throw ArgException("body required")
            val app = args.str("app")?.takeIf { it.isNotBlank() } ?: appLabel(pkg)
            val guide = Playbook(app, pkg, version(pkg), body.trim())
            PlaybookStore.parse("$pkg.md", PlaybookStore.render(guide))
                .getOrElse { return ToolResult("ERROR: ${it.message}", null, null, null) }
            store.save(guide).getOrElse { return ToolResult("ERROR: ${it.message}", null, null, null) }
            ToolResult(tr("Saved the guide for $app ($pkg).", "$app($pkg) 가이드를 저장했어요."), null, null, null)
        }
        "playbook_list" -> {
            val all = store.all()
            if (all.isEmpty()) {
                ToolResult(tr("No app guides are saved.", "저장된 앱 가이드가 없어요."), null, null, null)
            } else {
                ToolResult(all.joinToString("\n") { "${it.packageName} | ${it.app} | ${it.testedVersion} | ${it.body.lines().count { l -> l.isNotBlank() }} lines" }, null, null, null)
            }
        }
        "playbook_delete" -> {
            val pkg = args.str("package") ?: throw ArgException("package required")
            val removed = store.delete(pkg)
            ToolResult(
                if (removed) tr("Deleted the guide for $pkg.", "$pkg 가이드를 지웠어요.") else tr("No guide was saved for $pkg.", "$pkg 가이드가 없어요."),
                null, null, null,
            )
        }
        else -> ToolResult(tr("ERROR: unknown tool ", "ERROR: 알 수 없는 도구 ") + name, null, null, null)
    }
}
