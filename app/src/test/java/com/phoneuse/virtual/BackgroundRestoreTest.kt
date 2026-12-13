package com.phoneuse.virtual

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The background display is back (v0.0.54): the second screen, its tools, the prompt line, the manifest entries and
 * the floating button's switch. The tools themselves need a phone, so this pins the wiring that a refactor could drop
 * again without a failing build.
 */
class BackgroundRestoreTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test fun theSecondScreenAndItsToolsExist() {
        assertTrue(file("src/main/java/com/phoneuse/virtual/BackgroundDisplay.kt").contains("object BackgroundDisplay"))
        assertTrue(file("src/main/java/com/phoneuse/agent/BackgroundModule.kt").contains("background_mode"))
        assertTrue(file("src/main/java/com/phoneuse/service/VirtualDisplaySupport.kt").isNotBlank())
        // Every tool the prompt names is declared by the module.
        val module = file("src/main/java/com/phoneuse/agent/BackgroundModule.kt")
        for (tool in listOf(
            "background_mode", "background_status", "background_open_app", "background_tap",
            "background_long_press", "background_swipe", "background_text", "background_key", "background_screenshot",
        )) {
            assertTrue("$tool is not declared", module.contains("\"$tool\""))
        }
    }

    @Test fun theAgentIsToldWhenToUseIt() {
        val prompt = file("src/main/java/com/phoneuse/agent/AgentPrompt.kt")
        assertTrue(prompt.contains("BACKGROUND_HINT"))
        assertTrue(prompt.contains("background_open_app"))
        assertTrue(prompt.contains("stay_in_app=true"))
        assertTrue(file("src/main/java/com/phoneuse/agent/ToolRegistry.kt").contains("BackgroundModule(it)"))
    }

    @Test fun thePhoneDeclaresTheProjectionServiceAndPermission() {
        val manifest = file("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("FOREGROUND_SERVICE_MEDIA_PROJECTION"))
        assertTrue(manifest.contains("ProjectionPermissionActivity"))
        assertTrue(manifest.contains("ProjectionService"))
    }

    @Test fun theFloatingButtonCanTurnItOnAndSeeIt() {
        val panel = file("src/main/java/com/phoneuse/overlay/BubblePanel.kt")
        assertTrue(panel.contains("BackgroundRow("))
        assertTrue(panel.contains("BackgroundDisplay.enable("))
        assertTrue(panel.contains("BackgroundDisplay.screenshot("))
        assertTrue(panel.contains("BackgroundDisplay.disable("))
        // And the settings screen has the same switch.
        assertTrue(file("src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt").contains("\"Background display\", \"백그라운드 화면\""))
    }
}
