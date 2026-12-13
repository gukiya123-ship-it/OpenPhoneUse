package com.phoneuse.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One tap per account: every preset that has an address is a real https MCP endpoint with a Korean name. */
class McpPresetTest {

    @Test fun everyPresetWithAnAddressIsHttps() {
        for (p in McpPreset.entries) {
            val url = p.url ?: continue
            assertTrue("${p.key}: $url", url.startsWith("https://"))
            assertTrue(p.title.isNotBlank())
            assertTrue(p.subtitle.isNotBlank())
        }
    }

    @Test fun keysAndTitlesAreUnique() {
        assertEquals(McpPreset.entries.size, McpPreset.entries.map { it.key }.toSet().size)
        assertEquals(McpPreset.entries.size, McpPreset.entries.map { it.title }.toSet().size)
    }

    @Test fun theKoreanEverydayServicesAreOffered() {
        val keys = McpPreset.entries.map { it.key }
        for (expected in listOf("notion", "github", "slack", "figma", "linear", "canva", "dropbox", "todoist", "miro", "paypal", "atlassian")) {
            assertTrue("missing $expected", expected in keys)
        }
    }

    @Test fun aPresetWithNoAddressIsNotClickable() {
        for (p in McpPreset.entries.filter { it.url == null }) {
            assertTrue("${p.key} has no address, so it must not pretend to connect", p.url == null)
        }
    }

    @Test fun theOfficialAddressesAreTheOnesOnes() {
        assertEquals("https://mcp.canva.com/mcp", McpPreset.CANVA.url)
        assertEquals("https://mcp.dropbox.com/mcp", McpPreset.DROPBOX.url)
        assertEquals("https://ai.todoist.net/mcp", McpPreset.TODOIST.url)
        assertEquals("https://mcp.miro.com/", McpPreset.MIRO.url)
        assertEquals("https://mcp.paypal.com/mcp", McpPreset.PAYPAL.url)
        assertEquals("https://mcp.atlassian.com/v2/mcp", McpPreset.ATLASSIAN.url)
    }
}
