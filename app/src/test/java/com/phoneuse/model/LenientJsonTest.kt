package com.phoneuse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LenientJsonTest {

    @Test fun readsJSONInAFence() {
        val fixed = LenientJson.repair("```json\n{\"index\": 3}\n```")
        assertEquals("{\"index\": 3}", fixed)
    }

    @Test fun dropsATrailingCommaAndAFullWidthComma() {
        assertEquals("{\"a\": 1}", LenientJson.repair("{\"a\": 1,}"))
        assertEquals("{\"a\": 1, \"b\": 2}", LenientJson.repair("{\"a\": 1， \"b\": 2}"))
    }

    @Test fun skipsTheSentenceBeforeTheObject() {
        assertEquals("{\"text\": \"안녕\"}", LenientJson.repair("I'll send this: {\"text\": \"안녕\"}"))
    }

    @Test fun skipsTheLabelBeforeTheObject() {
        assertEquals("{\"index\": 2}", LenientJson.repair("arguments: {\"index\": 2}"))
    }

    @Test fun aRealAnswerIsNotJSON() {
        assertNull(LenientJson.repair("오늘 서울은 맑고 3도입니다."))
        assertNull(LenientJson.repair(""))
    }

    @Test fun readsACallWrittenAsText() {
        val tools = setOf("tap", "type_text", "finish")
        val one = TextToolCalls.parse("""{"name": "tap", "arguments": {"index": 4}}""", tools)
        assertEquals(listOf(TextToolCalls.Parsed("tap", "{\"index\":4}")), one)
    }

    @Test fun readsACallInAFenceOrOpenAiShape() {
        val tools = listOf("open_app")
        val fenced = TextToolCalls.parse("```json\n{\"name\": \"open_app\", \"arguments\": {\"name\": \"카카오톡\"}}\n```", tools)
        assertEquals(1, fenced.size)
        assertEquals("open_app", fenced[0].name)
        val wrapped = TextToolCalls.parse(
            """{"function": {"name": "open_app", "arguments": "{\"name\":\"설정\"}"}}""",
            tools,
        )
        assertEquals("{\"name\":\"설정\"}", wrapped.single().argumentsJson)
    }

    @Test fun argumentsMayBeAStringOrMissing() {
        val tools = setOf("get_screen")
        assertEquals("{\"a\": 1}", TextToolCalls.parse("""{"tool": "get_screen", "parameters": "{\"a\": 1}"}""", tools)
            .single().argumentsJson)
        assertEquals("{}", TextToolCalls.parse("""{"tool": "get_screen"}""", tools).single().argumentsJson)
    }

    @Test fun aNameThatIsNotOfferedIsLeftAlone() {
        assertTrue(TextToolCalls.parse("""{"name": "launch_rocket", "arguments": {}}""", setOf("tap")).isEmpty())
    }

    @Test fun anAnswerAroundTheJSONIsNotACall() {
        val answer = "이렇게 보내면 돼요: {\"name\": \"tap\", \"arguments\": {\"index\": 2}}"
        assertTrue(TextToolCalls.parse(answer, setOf("tap")).isEmpty())
    }

    @Test fun aMixedArrayIsNotACall() {
        assertTrue(TextToolCalls.parse("""[{"name": "tap", "arguments": {}}, {"note": "x"}]""", setOf("tap")).isEmpty())
    }

    @Test fun manyCallsInOneArray() {
        val calls = TextToolCalls.parse(
            """[{"name": "tap", "arguments": {"index": 1}}, {"name": "tap", "arguments": {"index": 2}}]""",
            setOf("tap"),
        )
        assertEquals(2, calls.size)
        assertNotNull(calls[1].argumentsJson)
    }
}
