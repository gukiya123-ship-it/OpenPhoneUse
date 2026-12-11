package com.phoneuse.agent

import com.phoneuse.i18n.tr
import com.phoneuse.model.ToolSpec
import com.phoneuse.playbook.KoreaApps
import kotlinx.serialization.json.JsonObject

/**
 * `korea_apps`: the 30 Korean apps the phone already knows, and what it knows about one of them.
 *
 * A run that reaches such an app gets that app's guide by itself (`[Korea app · …]`, see
 * [com.phoneuse.playbook.Playbook]); this tool is for the step before: planning a task across apps, or naming the
 * app the user meant ("에브리타임" → which package), without a screen read or a web search. One app's guide at a
 * time keeps the answer small, and the 30-app list is one short line each.
 */
internal class KoreaAppModule : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "korea_apps",
            "The Korean apps this phone already knows (${KoreaApps.COUNT} of them), one line each: " +
                "package | name | kind. Give package to get that app's built-in guide (where its search, send, order " +
                "or directions live), or a name to find its package. These guides are hints: the live screen still " +
                "decides every step.",
            schema(
                props = mapOf(
                    "package" to prop("string", "An app's package name (optional): returns its guide."),
                    "name" to prop("string", "An app's name as the user said it, e.g. \\\"당근\\\" (optional): returns its package and guide."),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != "korea_apps") return ToolResult("ERROR: unknown tool $name", null, null, null)
        val pkg = args.str("package")?.trim()?.takeIf { it.isNotEmpty() }
        val byName = args.str("name")?.trim()?.takeIf { it.isNotEmpty() }?.let { KoreaApps.byName(it) }
        if (pkg != null) {
            val app = KoreaApps.byPackage(pkg)
                ?: return ToolResult(
                    tr(
                        "ERROR: no built-in guide for $pkg. The ${KoreaApps.COUNT} apps covered are listed by calling korea_apps without arguments.",
                        "ERROR: $pkg 에 대한 내장 가이드가 없어요. korea_apps를 인자 없이 부르면 지원하는 ${KoreaApps.COUNT}개 앱 목록이 나와요.",
                    ),
                    null, null, null,
                )
            return ToolResult(KoreaApps.note(app) ?: "ERROR: no guide", null, null, null)
        }
        if (byName != null) {
            return ToolResult(KoreaApps.note(byName) ?: "ERROR: no guide", null, null, null)
        }
        val lines = KoreaApps.apps.joinToString("\n") { "${it.packageName} | ${it.label} | ${it.group.label}" }
        return ToolResult(
            tr(
                "The ${KoreaApps.COUNT} Korean apps with a built-in guide (package | name | kind):\n$lines\n\n" +
                    "Call korea_apps(package=…) for one app's guide.",
                "내장 가이드가 있는 한국 앱 ${KoreaApps.COUNT}개 (패키지 | 이름 | 종류):\n$lines\n\n" +
                    "한 앱의 가이드는 korea_apps(package=…)로 받으세요.",
            ),
            null, null, null,
        )
    }
}
