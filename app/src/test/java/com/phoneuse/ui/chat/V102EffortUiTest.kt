package com.phoneuse.ui.chat

import com.phoneuse.app.ReasoningEffort
import com.phoneuse.i18n.Lang
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v0.1.02 — the reasoning level is selectable everywhere: all six steps in the sheet, every entry point keeps it. */
class V102EffortUiTest {
    private val saved = Lang.korean

    @After
    fun restore() {
        Lang.korean = saved
    }

    @Test
    fun theSegmentedEffortRowOffersAllSixSteps() {
        for (korean in listOf(true, false)) {
            Lang.korean = korean
            val options = EFFORT_OPTIONS
            assertEquals(6, options.size)
            assertEquals(ReasoningEffort.entries.toList(), options.map { it.first })
        }
    }

    @Test
    fun everyWayIntoTheModelSheetKeepsTheEffortRowAndNoProviderCapsIt() {
        val main = file("src/main/java/com/phoneuse/ui/MainActivity.kt")
        // Chat top pill, Settings' 모델 선택, 마이 탭의 모델 카드 — all open the sheet with the effort row at the top.
        assertTrue(main.contains("onModelChip = { sheetShowEffort = true; sheetOpen = true }"))
        assertTrue(main.contains("onOpenModelSheet = { sheetShowEffort = true; sheetOpen = true }"))
        assertTrue(main.contains("onOpenModel = { sheetShowEffort = true; sheetOpen = true }"))
        // The settings AI choice sheet opens its own effort sheet for the same value.
        val settings = file("src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("ValueRow(REASONING_EFFORT_LABEL, effortLabel(effort), onClick = onOpenEffortSheet)"))
        // No provider ceiling is consulted anywhere (ModelProviders.effortCap returns null for every provider).
        val providers = file("src/main/java/com/phoneuse/app/ModelProviders.kt")
        assertTrue(providers.contains("fun effortCap(mode: AuthMode): String? = null"))
        // The model sheet's effort row is not gated by a provider/model capability flag.
        val sheet = file("src/main/java/com/phoneuse/ui/chat/ModelSheet.kt")
        assertTrue(sheet.contains("if (showEffort) {\n            Text(\n                REASONING_EFFORT_LABEL"))
        assertTrue(sheet.contains("EffortSegmented(effort, onEffort"))
    }

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).first { it.isFile }.readText()
}
