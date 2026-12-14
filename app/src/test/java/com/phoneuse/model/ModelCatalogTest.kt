package com.phoneuse.model

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model catalog is read for one thing: the rate this app's own server bills, kept apart from every other price in
 * the world. These tests pin the line a model gets, the source header, and the ask-again answer when an id misses.
 */
class ModelCatalogTest {
    private val source = "api.cheaperinference.com/v1/models"

    /** Shaped like `GET /v1/models` on CheaperInference (compact JSON, one object per model, pricing nested). */
    private val catalog = """
        {"object":"list","pricing_version":"sha256:aa","pricing_checked_at":"2026-12-14T16:56:00.121Z","data":[
        {"id":"glm-5.4","context_length":1000000,"max_output_tokens":262144,"object":"model","owned_by":"Z.ai","provider":"Z.ai","type":"text","endpoint":"/v1/chat/completions","supported_endpoints":["/v1/chat/completions","/v1/responses","/v1/messages"],"capabilities":{"vision":true,"video":false,"reasoning":true},"features":["image-input","reasoning","tool-use","structured-output","explicit-caching","context-1m"],"is_free":false,"pricing":{"currency":"USD","input_per_million":"0.910000","cache_read_input_per_million":"0.138600","output_per_million":"2.860000","discount_percent":"35.00","list_input_per_million":"1.400000","list_output_per_million":"4.400000","input_token_price_threshold":1048576,"above_threshold":{"input_token_price_threshold":1048576,"input_per_million":"0.910000","output_per_million":"2.860000"}}},
        {"id":"glm-5.4-mini","context_length":200000,"max_output_tokens":65536,"object":"model","owned_by":"Z.ai","type":"text","endpoint":"/v1/chat/completions","supported_endpoints":["/v1/chat/completions"],"capabilities":{"vision":false},"features":["tool-use"],"is_free":false,"pricing":{"input_per_million":"0.030000","output_per_million":"0.090000","list_input_per_million":"0.030000","list_output_per_million":"0.090000"}},
        {"id":"muse-ember-1.1","context_length":1000000,"object":"model","owned_by":"meta","type":"text","endpoint":"/v1/chat/completions","supported_endpoints":["/v1/chat/completions"],"capabilities":{"vision":true,"reasoning":true},"features":["image-input","reasoning","tool-use"],"is_free":true},
        {"id":"plain-model","object":"model","owned_by":"Someone","type":"text"},
        {"id":"tier-model","context_length":2000000,"object":"model","owned_by":"Tier","type":"text","is_free":false,"pricing":{"input_per_million":"0.300000","output_per_million":"0.900000","list_input_per_million":"0.300000","list_output_per_million":"0.900000","input_token_price_threshold":1048576,"above_threshold":{"input_token_price_threshold":1048576,"input_per_million":"0.600000","output_per_million":"1.800000"}}}
        ]}
    """.trimIndent()

    @Test fun theRateIsTheServersOwnWithItsListPriceAndSource() {
        val out = ModelCatalog.rates(catalog, "glm-5.4", 6, source)
        assertTrue(out, out.startsWith("Source: $source (this server's own rates, USD per 1M tokens, checked 2026-12-14T16:56Z)"))
        assertTrue(out, "\$0.91 in / \$2.86 out per 1M" in out)
        assertTrue(out, "list \$1.40 / \$4.40" in out)
        assertTrue(out, "35% off list" in out)
        assertTrue(out, "cache read \$0.1386" in out)
        assertTrue(out, "ctx 1M" in out)
        assertTrue(out, "max out 262,144" in out)
        assertTrue(out, "vision, reasoning, tools, structured, caching" in out)
        assertTrue(out, "/v1/chat/completions +2" in out)
        // One price, one source: the rule travels with the numbers.
        assertTrue(out, ModelCatalog.ONE_SOURCE in out)
    }

    @Test fun anExactIdWinsOverALongerOneAndNothingElseIsListed() {
        val out = ModelCatalog.rates(catalog, "glm-5.4", 6, source)
        assertTrue(out, "glm-5.4 · Z.ai" in out)
        assertFalse(out, "glm-5.4-mini" in out)
        assertFalse(out, "muse-ember-1.1" in out)
        assertEquals(1, Regex("Source: ").findAll(out).count())
    }

    @Test fun twoIdsAreTwoLinesFromTheSameSource() {
        val out = ModelCatalog.rates(catalog, "glm-5.4, muse-ember-1.1", 6, source)
        assertTrue(out, "glm-5.4 · Z.ai" in out)
        assertTrue(out, "muse-ember-1.1 · meta · \$0 (free)" in out)
        assertEquals(1, Regex("Source: ").findAll(out).count())
    }

    @Test fun aPriceTierAboveTheThresholdIsShownWhenItDiffers() {
        val out = ModelCatalog.rates(catalog, "tier-model", 6, source)
        assertTrue(out, "over 1.05M tokens: \$0.6 in / \$1.8 out" in out)
        // glm-5.4's tier is the same rate, so it is not repeated.
        assertFalse(ModelCatalog.rates(catalog, "glm-5.4", 6, source).contains("tokens: "))
    }

    @Test fun aModelWithoutAPriceSaysNothingIsPublished() {
        val line = ModelCatalog.line(ModelCatalog.objectOf(catalog, "plain-model")!!)
        assertTrue(line, line.startsWith("plain-model · Someone"))
        assertTrue(line, "no rate published in this catalog" in line)
    }

    @Test fun aMissNamesTheClosestIdsForTheNextCall() {
        val out = ModelCatalog.rates(catalog, "glm-5.9", 6, source)
        assertTrue(out, out.startsWith("No model matches 'glm-5.9' in $source (5 models)."))
        assertTrue(out, "Close: glm-5.4, glm-5.4-mini" in out)
        assertTrue(out, "Call again with one of these ids." in out)
    }

    @Test fun aBlankAskListsWhatTheServerHas() {
        val out = ModelCatalog.rates(catalog, "", 6, source)
        assertTrue(out, "5 models" in out)
        assertTrue(out, "free: muse-ember-1.1" in out)
        assertTrue(out, "Sample: glm-5.4, glm-5.4-mini, muse-ember-1.1" in out)
    }

    @Test fun theLimitCapsHowManyModelsComeBack() {
        val out = ModelCatalog.rates(catalog, "model", 1, source)
        assertEquals(1, Regex("\n[a-z0-9.-]+ · ").findAll(out).count())
    }

    @Test fun brokenOrEmptyCatalogsSaySo() {
        assertEquals(ModelCatalog.NOT_JSON, ModelCatalog.rates("{not json", "glm-5.4", 6, source))
        assertEquals(ModelCatalog.NO_BODY, ModelCatalog.rates("   ", "glm-5.4", 6, source))
        assertEquals(ModelCatalog.NO_MODELS, ModelCatalog.rates("""{"data":[]}""", "glm-5.4", 6, ""))
    }

    @Test fun aRateKeepsItsCentsAndIsNeverRoundedToZero() {
        assertEquals("\$0.91", ModelCatalog.money("0.910000"))
        assertEquals("\$1.40", ModelCatalog.money("1.400000"))
        assertEquals("\$0.026", ModelCatalog.money("0.026"))
        assertEquals("\$27.60", ModelCatalog.money("27.600000"))
        assertEquals("\$0", ModelCatalog.money("0"))
        assertNull(ModelCatalog.money(null))
        assertEquals("true", ModelCatalog.objectOf(catalog, "muse-ember-1.1")!!["is_free"]!!.jsonPrimitive.content)
    }
}
