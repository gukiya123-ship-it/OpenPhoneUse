package com.phoneuse.service

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUriPolicyTest {
    private val own = "com.phoneuse"

    @Test fun ordinaryLinksAndIntentsPass() {
        assertNull(OpenUriPolicy.refusal("https://map.naver.com/p/search/카페", own))
        assertNull(OpenUriPolicy.refusal("android.settings.WIFI_SETTINGS", own))
        assertNull(OpenUriPolicy.refusal("intent://scan/#Intent;scheme=zxing;package=com.google.zxing.client.android;end", own))
        assertNull(OpenUriPolicy.refusal("content://media/external/images/media/1", own))
    }

    @Test fun ourOwnFilesAndComponentsAreRefused() {
        // Our attachment provider: never handed to another app.
        assertNotNull(OpenUriPolicy.refusal("content://com.phoneuse.attachments/camera/a.jpg", own))
        assertNotNull(OpenUriPolicy.refusal("CONTENT://COM.PHONEUSE.ATTACHMENTS/x", own))
        assertNotNull(
            OpenUriPolicy.refusal("intent:content://com.phoneuse.attachments/a.jpg#Intent;launchFlags=0x1;component=com.evil/.Grab;end", own),
        )
        // Our non-exported activities (the a11y service runs as our uid).
        assertNotNull(OpenUriPolicy.refusal("intent:#Intent;component=com.phoneuse/.routine.RoutineRunActivity;end", own))
        assertNotNull(OpenUriPolicy.refusal("intent:#Intent;component=com.phoneuse/com.phoneuse.ui.MainActivity;end", own))
        assertNotNull(OpenUriPolicy.refusal("intent:#Intent;action=x;package=com.phoneuse;end", own))
        assertNotNull(OpenUriPolicy.refusal("intent:#Intent;SEL;component=com.phoneuse/.X;end", own))
    }

    // ---- v0.0.80: a file:// URI or an absolute path is a local file, opened through the app's FileProvider ----

    @Test fun localFileUrisAndPathsAreRecognisedForTheFileProvider() {
        assertEquals(
            "/storage/emulated/0/Download/zafiro-release.apk",
            OpenUriPolicy.filePathOf("file:///storage/emulated/0/Download/zafiro-release.apk"),
        )
        // Percent-encoded names are decoded.
        assertEquals("/storage/emulated/0/Download/가.pdf", OpenUriPolicy.filePathOf("file:///storage/emulated/0/Download/%EA%B0%80.pdf"))
        assertEquals("/storage/emulated/0/Download/가.pdf", OpenUriPolicy.filePathOf("file:///storage/emulated/0/Download/가.pdf"))
        assertEquals("/sdcard/Download/a.pdf", OpenUriPolicy.filePathOf("/sdcard/Download/a.pdf"))
        assertNull(OpenUriPolicy.filePathOf("file://host/x"))
        // Links, content URIs and intent URIs are not files.
        assertNull(OpenUriPolicy.filePathOf("https://example.com/a.apk"))
        assertNull(OpenUriPolicy.filePathOf("content://media/external/images/media/1"))
        assertNull(OpenUriPolicy.filePathOf("intent://scan/#Intent;end"))
        assertNull(OpenUriPolicy.filePathOf("file://host/share/a.apk"))
        // A file URI is not refused by the policy itself: open_uri converts it instead of refusing it.
        assertNull(OpenUriPolicy.refusal("file:///storage/emulated/0/Download/zafiro-release.apk", own))
    }

    @Test fun openUriNeverHandsARawFileUriToAnotherApp() {
        val controller = file("src/main/java/com/phoneuse/service/AccessibilityDeviceController.kt")
        val open = controller.substringAfter("override suspend fun openUri(").substringBefore("private fun start(")
        // The file path branch comes before the generic ACTION_VIEW intent and goes to FileOpen.
        assertTrue(open.indexOf("OpenUriPolicy.filePathOf") in 0 until open.indexOf("Intent(Intent.ACTION_VIEW"))
        assertTrue(open.contains("FileOpen.open("))
        // A RuntimeException out of startActivity (FileUriExposedException is one) is a false, never a crash.
        val start = controller.substringAfter("private fun start(").substringBefore("override suspend fun installedApps")
        assertTrue(start.contains("catch (e: RuntimeException)"))
        assertTrue(start.contains("open refused"))
        val fileOpen = file("src/main/java/com/phoneuse/service/FileOpen.kt")
        assertTrue(fileOpen.contains("UpdateInstaller.openInstaller(app, target)"))
        assertTrue(fileOpen.contains("FileProvider.getUriForFile"))
        assertTrue(fileOpen.contains("FLAG_GRANT_READ_URI_PERMISSION"))
        assertTrue(fileOpen.contains("cacheDir, SHARED_DIR"))
        val paths = file("src/main/res/xml/attachment_paths.xml")
        assertTrue(paths.contains("name=\"shared\" path=\"shared/\""))
        assertTrue(paths.contains("name=\"documents\""))
        // The installer path only serves cache/updates, which is where FileOpen copies an APK.
        assertTrue(fileOpen.contains("UpdateInstaller.folder(app)"))
    }

    @Test fun fileOpenNamesAreSafeAndTypesAreRead() {
        assertEquals("zafiro-release.apk", FileOpen.safeName("zafiro-release.apk"))
        assertEquals("a_b.apk", FileOpen.safeName("a/b.apk"))
        assertTrue(FileOpen.safeName("../..").none { it == '/' })
        assertEquals(FileOpen.mimeOf("zafiro-release.apk"), "application/vnd.android.package-archive")
        assertEquals("application/pdf", FileOpen.mimeOf("문서.pdf"))
        assertEquals("image/jpeg", FileOpen.mimeOf("사진.JPG"))
        assertEquals("application/octet-stream", FileOpen.mimeOf("unknown.zzz"))
    }

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test fun settingsPagesClearTheSettingsTaskOtherLinksDoNot() {
        // NEW_TASK alone would just bring back the Settings page already open.
        assertEquals(0x10008000, OpenUriPolicy.launchFlags("android.settings.DISPLAY_SETTINGS"))
        assertEquals(0x10000000, OpenUriPolicy.launchFlags("android.intent.action.VIEW"))
        assertEquals(0x10000000, OpenUriPolicy.launchFlags(null))
    }
}
