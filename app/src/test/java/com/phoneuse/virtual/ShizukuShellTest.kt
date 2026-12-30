package com.phoneuse.virtual

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.79: the background display (and the one-tap permission script) also run through a running Shizuku when this
 * app is allowed there — beside the app's own wireless-debugging ADB connection. The tools themselves need a phone,
 * so this pins the ordering, the Shizuku state machine, the binder protocol constants and the wiring a refactor
 * could drop again (manifest provider, dependencies, service, settings row).
 */
class ShizukuShellTest {

    private fun file(relative: String): String =
        listOf(File(relative), File("app/$relative"), File("../$relative")).firstOrNull { it.isFile }?.readText()
            ?: error("not found: $relative")

    @Test fun shizukuGoesFirstThenAdbThenTheApp() {
        assertEquals(ShellBackend.SHIZUKU, pickShellBackend(shizukuReady = true, adbConnected = true))
        assertEquals(ShellBackend.SHIZUKU, pickShellBackend(shizukuReady = true, adbConnected = false))
        assertEquals(ShellBackend.ADB, pickShellBackend(shizukuReady = false, adbConnected = true))
        assertEquals(ShellBackend.APP, pickShellBackend(shizukuReady = false, adbConnected = false))
        // Only Shizuku and the shell user's ADB are the shell user; the app's own uid is not.
        assertTrue(ShellBackend.SHIZUKU != ShellBackend.APP)
    }

    @Test fun theStateOrderIsInstalledThenRunningThenPermission() {
        assertEquals(ShizukuState.NOT_INSTALLED, shizukuState(installed = false, running = false, permitted = false))
        assertEquals(ShizukuState.NOT_INSTALLED, shizukuState(installed = false, running = true, permitted = true))
        assertEquals(ShizukuState.NOT_RUNNING, shizukuState(installed = true, running = false, permitted = false))
        assertEquals(ShizukuState.PERMISSION_DENIED, shizukuState(installed = true, running = true, permitted = false))
        assertEquals(ShizukuState.READY, shizukuState(installed = true, running = true, permitted = true))
    }

    @Test fun theBinderProtocolIsPinned() {
        assertEquals(1, ShizukuShellProtocol.TRANSACTION_EXEC)
        // Shizuku's server asks a user service to end with this transaction (16777114 as written in AIDL).
        assertEquals(16777115, ShizukuShellProtocol.TRANSACTION_DESTROY)
        assertTrue(ShizukuShellProtocol.DESCRIPTOR.isNotBlank())
        val service = file("src/main/java/com/phoneuse/virtual/ShizukuShellService.kt")
        assertTrue(service.contains("class ShizukuShellService : Binder()"))
        assertTrue(service.contains("TRANSACTION_DESTROY"))
        assertTrue(service.contains("TRANSACTION_DESTROY_AIDL"))
        assertTrue(service.contains("\"/system/bin/sh\""))
        assertTrue(service.contains("waitFor(timeoutMs"))
    }

    @Test fun theManifestRegistersTheShizukuProvider() {
        val manifest = file("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("rikka.shizuku.ShizukuProvider"))
        assertTrue(manifest.contains("android:authorities=\"\${applicationId}.shizuku\""))
        // ShizukuProvider throws at attachInfo when it is not exported or multiprocess.
        assertTrue(manifest.contains("android:exported=\"true\""))
        assertTrue(manifest.contains("android:multiprocess=\"false\""))
        assertTrue(manifest.contains("android.permission.INTERACT_ACROSS_USERS_FULL"))
    }

    @Test fun theShizukuApiIsADependency() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("implementation(libs.shizuku.api)"))
        assertTrue(build.contains("implementation(libs.shizuku.provider)"))
        val catalog = file("gradle/libs.versions.toml")
        assertTrue(catalog.contains("dev.rikka.shizuku:api"))
        assertTrue(catalog.contains("dev.rikka.shizuku:provider"))
        val proguard = file("app/proguard-rules.pro")
        assertTrue(proguard.contains("-keep class rikka.shizuku.**"))
    }

    @Test fun shellAccessUsesShizukuFirstAndFallsBackToAdb() {
        val access = file("src/main/java/com/phoneuse/virtual/ShellAccess.kt")
        assertTrue(access.contains("SHIZUKU"))
        assertTrue(access.contains("pickShellBackend(ShizukuLink.isReady(), AdbLink.isConnected())"))
        // exec: Shizuku first, then the app's paired ADB, then the app's own user.
        val exec = access.substringAfter("suspend fun exec(").substringBefore("private fun localExec(")
        assertTrue(exec.indexOf("ShizukuLink.isReady()") in 0 until exec.indexOf("AdbLink.isPaired()"))
        assertTrue(exec.contains("ShizukuLink.exec(script, timeoutMs)"))
        assertTrue(exec.contains("AdbLink.exec(script, timeoutMs)"))
        assertTrue(exec.contains("localExec(script, timeoutMs)"))
        // ensureShellUser: Shizuku counts as the shell user before any ADB pairing is tried.
        val ensure = access.substringAfter("suspend fun ensureShellUser()").substringBefore("suspend fun keepConnected()")
        assertTrue(ensure.indexOf("ShizukuLink.isReady()") in 0 until ensure.indexOf("AdbLink.connect()"))
        // keepConnected: with Shizuku ready the app's own ADB is left alone (no pairing fight).
        val keep = access.substringAfter("suspend fun keepConnected()").substringBefore("private const val RETRY_SOON_MS")
        assertTrue(keep.indexOf("ShizukuLink.isReady()") in 0 until keep.indexOf("AdbLink.isPaired()"))
    }

    @Test fun shizukuLinkBindsAUserServiceAndRequestsPermission() {
        val link = file("src/main/java/com/phoneuse/virtual/ShizukuLink.kt")
        assertTrue(link.contains("Shizuku.pingBinder()"))
        assertTrue(link.contains("Shizuku.checkSelfPermission()"))
        assertTrue(link.contains("Shizuku.requestPermission(PERMISSION_REQUEST_CODE)"))
        assertTrue(link.contains("Shizuku.bindUserService(args, conn)"))
        assertTrue(link.contains("Shizuku.unbindUserService(args, conn, false)"))
        assertTrue(link.contains("ShizukuShellService::class.java.name"))
        assertTrue(link.contains("ShizukuShellProtocol.TRANSACTION_EXEC"))
        assertTrue(link.contains("SHIZUKU_PACKAGE = \"moe.shizuku.privileged.api\""))
    }

    @Test fun theToolsAndSettingsKnowAboutShizuku() {
        val module = file("src/main/java/com/phoneuse/agent/BackgroundModule.kt")
        assertTrue(module.contains("ShellBackend.SHIZUKU"))
        assertTrue(module.contains("시주쿠 (Shizuku 실행 중·권한 허용됨)"))
        val display = file("src/main/java/com/phoneuse/virtual/BackgroundDisplay.kt")
        assertTrue(display.contains("Shizuku 앱을 실행해 데이지를 허용"))
        val settings = file("src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("private fun ShizukuRow("))
        assertTrue(settings.contains("ShizukuRow()"))
        assertTrue(settings.contains("ShizukuRow(first = true)"))
        assertTrue(settings.contains("\"시주쿠(Shizuku) 셸\""))
        assertTrue(settings.contains("ShizukuLink.requestOrOpen(context)"))
        assertTrue(settings.contains("ShizukuLink.state(context)"))
        assertTrue(settings.contains("Section(tr(\"Shell access\", \"셸 권한\"))"))
    }

    @Test fun thePermissionFlowHasAStepForEveryState() {
        assertEquals(ShizukuStep.INSTALL, shizukuStep(ShizukuState.NOT_INSTALLED))
        assertEquals(ShizukuStep.OPEN_APP, shizukuStep(ShizukuState.NOT_RUNNING))
        assertEquals(ShizukuStep.REQUEST_PERMISSION, shizukuStep(ShizukuState.PERMISSION_DENIED))
        assertEquals(ShizukuStep.READY, shizukuStep(ShizukuState.READY))
        val link = file("src/main/java/com/phoneuse/virtual/ShizukuLink.kt")
        assertTrue(link.contains("fun canAskAgain()"))
        assertTrue(link.contains("fun requestOrOpen(context: Context): ShizukuStep"))
        assertTrue(link.contains("Shizuku.shouldShowRequestPermissionRationale()"))
        assertTrue(link.contains("askedPermission = true"))
        val settings = file("src/main/java/com/phoneuse/ui/settings/SettingsScreen.kt")
        assertTrue(settings.contains("ShizukuLink.requestOrOpen(context)"))
        assertTrue(settings.contains("시주쿠 앱에서 데이지 권한을 허용해 주세요"))
        // ensureShellUser re-reads Shizuku instead of trusting a stale cache.
        val access = file("src/main/java/com/phoneuse/virtual/ShellAccess.kt")
        val ensure = access.substringAfter("suspend fun ensureShellUser()").substringBefore("suspend fun keepConnected()")
        assertTrue(ensure.trimStart().startsWith("= withContext(Dispatchers.IO) {\n        // Read Shizuku afresh") || ensure.contains("ShizukuLink.invalidate()"))
    }

    @Test fun theVersionAndChangelogAreBumped() {
        val build = file("app/build.gradle.kts")
        assertTrue(build.contains("versionCode = 101"))
        assertTrue(build.contains("versionName = \"0.1.01\""))
        val changelog = file("CHANGELOG.md")
        assertTrue(changelog.contains("## [0.0.88] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.87] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.86] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.85] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.84] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.83] - 2026-12-25"))
        assertTrue(changelog.contains("## [0.0.82] - 2026-12-19"))
        assertTrue(changelog.contains("## [0.0.79] - 2026-12-18"))
        assertTrue(changelog.contains("Shizuku"))
    }
}
