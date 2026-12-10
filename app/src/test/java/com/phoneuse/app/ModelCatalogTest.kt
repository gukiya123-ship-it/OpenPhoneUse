package com.phoneuse.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which ids the model picker shows: the newest generation of each family, the rest behind the search box. */
class ModelCatalogTest {
    @Test fun olderGenerationsOfOneFamilyAreLeftOut() {
        val presets = listOf("gpt-6.1-terra", "gpt-6.1-sol", "gpt-6-astra", "gpt-6-luna", "gpt-5.6-terra")
        assertEquals(listOf("gpt-6.1-terra", "gpt-6.1-sol"), ModelCatalog.latest(presets))
    }

    @Test fun aWordAfterTheVersionIsAVariantAndStays() {
        val listed = listOf("gpt-6.1-terra", "gpt-6.1-terra-fast", "gpt-6.2-astra", "gpt-6.2-astra-fast", "gpt-6.1-sol")
        assertEquals(listOf("gpt-6.2-astra", "gpt-6.2-astra-fast"), ModelCatalog.latest(listed))
    }

    @Test fun eachClaudeFamilyKeepsItsOwnNewest() {
        val listed = listOf(
            "claude-opus-5-5", "claude-opus-5-4",
            "claude-sonnet-5-5", "claude-sonnet-5-0",
            "claude-haiku-5-5",
            "claude-fable-5-2", "claude-fable-5-1",
        )
        assertEquals(
            listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-2"),
            ModelCatalog.latest(listed),
        )
    }

    @Test fun oneGenerationsOlderGoFromOtherProvidersToo() {
        val listed = listOf("gemini-4-flash", "gemini-4-pro", "gemini-3-pro", "grok-4", "xai-grok-3")
        // "xai-grok" is its own family: a leading vendor word keeps it apart from "grok".
        assertEquals(listOf("gemini-4-flash", "gemini-4-pro", "grok-4", "xai-grok-3"), ModelCatalog.latest(listed))
        assertEquals("gemini", ModelCatalog.key("gemini-4-flash").family)
    }

    @Test fun theChosenModelIsAlwaysInTheList() {
        val listed = listOf("gpt-6.1-terra", "gpt-6-astra", "gpt-5.6-terra")
        assertEquals(listOf("gpt-6.1-terra", "gpt-6-astra"), ModelCatalog.latest(listed, keep = "gpt-6-astra"))
        assertEquals(listOf("gpt-6.1-terra", "claude-opus-5-5"), ModelCatalog.latest(listed, keep = "claude-opus-5-5"))
    }

    @Test fun aFamilyWithASingleMemberIsUntouched() {
        val listed = listOf("muse-ember-1.1", "jev-1.14.0", "claude-opus-5-5")
        assertEquals(listed, ModelCatalog.latest(listed))
    }

    @Test fun anAliasWithoutAVersionStays() {
        val listed = listOf("muse-ember", "muse-ember-1.1", "gemini-flash-latest")
        assertTrue(ModelCatalog.latest(listed).containsAll(listOf("muse-ember", "muse-ember-1.1", "gemini-flash-latest")))
    }

    @Test fun aSnapshotDateIsNotAVersionStep() {
        val key = ModelCatalog.key("gpt-6.1-terra-2026-01-15")
        assertEquals("gpt", key.family)
        assertEquals(listOf(6, 1), key.version)
        assertEquals(
            listOf("gpt-6.1-terra-2026-01-15"),
            ModelCatalog.latest(listOf("gpt-6.1-terra-2026-01-15", "gpt-5.6-terra-2025-11-02")),
        )
    }

    @Test fun theSameFamilyComparesVersionsNumerically() {
        // 5-10 is a two-digit second step and newer than 5-9.
        assertEquals(listOf("claude-fable-5-10"), ModelCatalog.latest(listOf("claude-fable-5-9", "claude-fable-5-10")))
        assertEquals(listOf(6, 10), ModelCatalog.key("gpt-6.10-sol").version)
    }
}
