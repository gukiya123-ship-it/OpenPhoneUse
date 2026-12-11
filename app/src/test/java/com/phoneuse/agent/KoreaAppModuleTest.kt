package com.phoneuse.agent

import com.phoneuse.screen.CompressedScreen
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** korea_apps: the compact list, one app's guide, and a name turned into its package. */
class KoreaAppModuleTest {
    private val context = object : ToolContext {
        override val screen: CompressedScreen? = null
        override suspend fun settled(head: String, afterTool: String?, launched: String?) = ToolResult(head, null, null, null)
    }

    private fun run(vararg pairs: Pair<String, String>) = kotlinx.coroutines.runBlocking {
        val args: JsonObject = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }
        KoreaAppModule().run("korea_apps", args, context)
    }

    @Test fun theListIsOneLinePerApp() {
        val out = run().output
        val lines = out.lines().filter { line -> Regex("^[A-Za-z][A-Za-z0-9_.]* \\| ").containsMatchIn(line) }
        assertEquals(30, lines.size)
        assertTrue(lines.any { it.startsWith("com.kakao.talk | 카카오톡 | 메신저·소통") })
        assertTrue(lines.any { it.startsWith("com.coupang.mobile | 쿠팡 | 쇼핑·커머스") })
        assertTrue(out.contains("30개"))
    }

    @Test fun oneAppComesBackWithItsGuide() {
        val out = run("package" to "com.nhn.android.nmap").output
        assertTrue(out.startsWith("[한국 앱 · com.nhn.android.nmap]"))
        assertTrue(out.contains("길찾기"))
        assertTrue(out.contains("nmap://search"))
        // Another app's guide is not in it.
        assertTrue(!out.contains("com.coupang.mobile"))
    }

    @Test fun aNameFindsItsPackage() {
        // The short names people really use (배민, 카톡, 에타) are aliases of the registry.
        assertTrue(run("name" to "배민").output.contains("com.sampleapp"))
        assertTrue(run("name" to "토스").output.contains("viva.republica.toss"))
        assertTrue(run("name" to "카톡").output.contains("com.kakao.talk"))
        // A name that is no app falls through to the list, which says what is covered.
        assertTrue(run("name" to "없는앱").output.contains("30개"))
    }

    @Test fun anAppOutsideTheRegistryIsSaidSo() {
        val out = run("package" to "com.example.none").output
        assertTrue(out.startsWith("ERROR"))
        assertTrue(out.contains("com.example.none"))
    }
}
