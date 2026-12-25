package com.phoneuse.ui.chat

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.77, the owner: "그리고 위에 데이지 누르면 추론수준도 설정가능하게 만들어줘".
 *
 * The "데이지" pill at the top of the chat opens the model sheet, and the five reasoning steps (낮음 · 보통 · 높음 ·
 * 매우 높음 · 최대) now sit at the very top of that sheet as one segmented row — no scrolling past the model list and
 * no trip to Settings. The pill itself shows the step that is set.
 *
 * Read from the source: the wiring is Compose state and a click handler, which do not run on the JVM.
 */
class TopEffortSheetTest {

    private fun source(relative: String): String =
        listOf(File(relative), File("app/$relative")).first { it.isFile }.readText()

    private fun modelSheet() = source("src/main/java/com/phoneuse/ui/chat/ModelSheet.kt")
    private fun chatScreen() = source("src/main/java/com/phoneuse/ui/chat/ChatScreen.kt")
    private fun main() = source("src/main/java/com/phoneuse/ui/MainActivity.kt")

    @Test fun theTopDaisyPillShowsTheStepAndOpensTheModelSheet() {
        val chat = chatScreen()
        val topBar = chat.substringAfter("private fun TopBar(").substringBefore("/** Board UnfoldedSplit")
        assertTrue("the pill opens the sheet", topBar.contains("onCenter = onModelChip"))
        assertTrue("the pill shows the reasoning step", topBar.contains("effortLabel(effort)"))
        assertTrue(topBar.contains("effort: com.phoneuse.app.ReasoningEffort"))
        // The top-pill tap opens the sheet WITH the effort selector (the Settings' 모델 선택 path leaves it out).
        assertTrue(main().contains("onModelChip = { sheetShowEffort = true; sheetOpen = true }"))
        // The chat pane passes the live effort setting down from SettingsStore — v0.0.86: through the freshly built
        // ChatPaneChrome parameter, because the remembered movable chat pane froze captured values.
        assertTrue(main().contains("val effort by settings.reasoningEffort.collectAsState("))
        assertTrue(Regex("ChatPaneChrome\\([\\s\\S]{0,400}effort = effort").containsMatchIn(main()))
        assertTrue(Regex("ChatScreen\\([\\s\\S]{0,600}effort = chrome\\.effort").containsMatchIn(main()))
    }

    @Test fun theFiveStepsSitAtTheTopOfTheModelSheet() {
        val sheet = modelSheet()
        val content = sheet.substringAfter("fun ModelSettingsContent(").substringBefore("private fun ModelSearch(")
        val selectorAt = content.indexOf("EffortSegmented(effort, onEffort")
        val searchAt = content.indexOf("ModelSearch(query")
        assertTrue("the segmented effort row is in the sheet body", selectorAt >= 0)
        assertTrue("the effort row comes before the model list", searchAt > selectorAt)
        assertTrue(content.contains("if (showEffort)"))
        // The options keep the owner's names, with 끄기 (NONE, the v0.0.78 default) first.
        for (label in listOf("\"끄기\"", "\"낮음\"", "\"보통\"", "\"높음\"", "\"매우 높음\"", "\"최대\"")) {
            assertTrue("missing option $label", sheet.contains(label))
        }
        val offAt = sheet.indexOf("ReasoningEffort.NONE to tr(\"Off\", \"끄기\")")
        val lowAt = sheet.indexOf("ReasoningEffort.LOW to tr(\"Low\", \"낮음\")")
        assertTrue("끄기 sits before 낮음", offAt >= 0 && lowAt > offAt)
        assertTrue("끄기 has its hint", sheet.contains("ReasoningEffort.NONE -> tr("))
        // And selecting one calls the same onEffort the settings sheet calls (setReasoningEffort).
        assertTrue(sheet.contains("selectable(selected = on, role = Role.RadioButton) { onEffort(step) }"))
    }

    @Test fun theChoiceIsSavedAsTheReasoningEffortSetting() {
        val sheetCall = main().substringAfter("ModelSheet(").substringBefore("if (effortOpen)")
        assertTrue(sheetCall.contains("onEffort = { scope.launch { settings.setReasoningEffort(it) } }"))
    }

    @Test fun everyChineseOrEnglishFallbackStillHasAKoreanLabel() {
        val sheet = modelSheet()
        for (pair in listOf(
            "ReasoningEffort.NONE to tr(\"Off\", \"끄기\")",
            "ReasoningEffort.LOW to tr(\"Low\", \"낮음\")",
            "ReasoningEffort.MIDDLE to tr(\"Medium\", \"보통\")",
            "ReasoningEffort.HIGH to tr(\"High\", \"높음\")",
            "ReasoningEffort.EXTRA_HIGH to tr(\"Extra high\", \"매우 높음\")",
            "ReasoningEffort.MAX to tr(\"Max\", \"최대\")",
        )) {
            assertTrue("missing $pair", sheet.contains(pair))
        }
    }
}
