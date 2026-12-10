package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `jev_locate`: where something is on the screen, from the assistant model's Box answer. The coordinates are
 * checked against the screen before they are returned (fractions of the image become screen pixels, and the
 * element under the box is looked up in the screen tree), so the model gets either a numbered element it can tap
 * with the usual tools or a point it can tap by coordinates - one round trip instead of a screenshot and a guess.
 *
 * Offered only while Jev is configured and switched on (see [ToolDeps.jev]); without it the tool list is exactly
 * what it was, so nothing changes for a user who has not set an assistant up.
 */
internal class JevModule(private val judge: JevJudge, private val device: DeviceController) : ToolModule {
    override val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "jev_locate",
            "Find where something is on the screen (a button, a field, an icon by what it shows) and get its tap " +
                "target: the element number when it lands on one, otherwise the pixel point. Use it when the screen " +
                "list is hard to read (an icon-only toolbar, a canvas, a game) or before a tricky tap.",
            schema(
                required = listOf("target"),
                props = mapOf(
                    "target" to prop(
                        "string",
                        "What to find, in the screen's own words, e.g. \"쿠폰 받기 버튼\" or \"the search field at the top\".",
                    ),
                ),
            ),
        ),
    )

    override suspend fun run(name: String, args: JsonObject, context: ToolContext): ToolResult {
        if (name != "jev_locate") return ToolResult("ERROR: unknown tool $name", null, null, null)
        val target = (args["target"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if (target.isNullOrEmpty()) throw ArgException("target required")
        val screen: CompressedScreen = context.screen ?: return ToolResult(
            "ERROR: no screen yet. Read the screen first (get_screen), then call jev_locate.",
            null, null, null,
        )
        val jpeg = try {
            device.screenshot()
        } catch (e: Exception) {
            null
        }
        val found = judge.locate(target, screen, jpeg)
            ?: return ToolResult(
                "ERROR: jev_locate could not find \"$target\" on this screen. Take a screenshot and look yourself.",
                null, null, null,
            )
        val out = buildJsonObject {
            put("found", true)
            found.index?.let {
                put("index", it)
                put("label", found.label ?: "")
            }
            put(
                "tap",
                buildJsonObject {
                    put("x", found.rect.centerX)
                    put("y", found.rect.centerY)
                },
            )
            put(
                "box",
                buildJsonObject {
                    put("left", found.rect.left)
                    put("top", found.rect.top)
                    put("right", found.rect.right)
                    put("bottom", found.rect.bottom)
                },
            )
            put("confidence", found.confidence)
        }
        val hint = if (found.index != null) {
            "tap(index=${found.index}) 로 누르세요."
        } else {
            "가까운 요소를 찾지 못했어요. tap(x=${found.rect.centerX}, y=${found.rect.centerY}) 로 누르거나 screenshot으로 확인하세요."
        }
        return ToolResult("OK: $out\n$hint", null, jpeg, null)
    }
}
