package com.phoneuse.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings the assistant may change itself: what each one takes, and what a model id has to look like. */
class AppSettingTest {
    @Test
    fun `a setting is found however the model spells it`() {
        assertEquals(AppSetting.VOICE_POLISH, AppSetting.of("voice_polish"))
        assertEquals(AppSetting.VOICE_POLISH, AppSetting.of("VOICE-POLISH"))
        assertEquals(AppSetting.VOICE_POLISH, AppSetting.of(" voice polish "))
        assertEquals(AppSetting.REASONING_EFFORT, AppSetting.of("reasoning_effort"))
        assertEquals(AppSetting.SCREENSHOT_MODE, AppSetting.of("Screenshot_Mode"))
    }

    @Test
    fun `an unknown setting is none`() {
        assertNull(AppSetting.of("confirm_send"))
        assertNull(AppSetting.of("model_temperature"))
        assertNull(AppSetting.of(""))
    }

    @Test
    fun `each setting takes only its own words`() {
        assertTrue(AppSetting.REASONING_EFFORT.accepts("xhigh"))
        assertFalse(AppSetting.REASONING_EFFORT.accepts("medium-plus"))
        assertTrue(AppSetting.SCREENSHOT_MODE.accepts("always"))
        assertFalse(AppSetting.SCREENSHOT_MODE.accepts("on"))
        assertTrue(AppSetting.HARNESS.accepts("true"))
        assertFalse(AppSetting.HARNESS.accepts("yes"))
        assertTrue(AppSetting.CONTROL_SPEED.accepts("turbo"))
        assertFalse(AppSetting.CONTROL_SPEED.accepts("fastest"))
        assertTrue(AppSetting.MODEL.accepts("auto"))
        assertTrue(AppSetting.MODEL.accepts("gpt-6.1-terra"))
    }

    @Test
    fun `the value is normalized to the stored spelling`() {
        assertEquals("low", AppSetting.REASONING_EFFORT.normalize(" Low "))
        assertEquals("true", AppSetting.HARNESS.normalize("TRUE"))
        assertEquals("GPT-6.1-Terra", AppSetting.MODEL.normalize(" GPT-6.1-Terra ")) // a model id keeps its spelling
    }

    @Test
    fun `the safety switches are not offered`() {
        // A run that read a screen must not be able to talk its way past its own line.
        assertNull(AppSetting.of("confirm_send"))
        assertNull(AppSetting.of("risk_judge"))
        assertNull(AppSetting.of("vault"))
    }

    @Test
    fun `a model name has to look like a model name`() {
        assertTrue(ModelName.plausible("gpt-6.1-terra"))
        assertTrue(ModelName.plausible("claude-sonnet-4-5"))
        assertTrue(ModelName.plausible("muse-ember-1.1"))
        assertFalse(ModelName.plausible("the newest one"))
        assertFalse(ModelName.plausible("gpt 6.1"))
        assertFalse(ModelName.plausible(""))
        assertFalse(ModelName.plausible("모델"))
        assertFalse(ModelName.plausible("-gpt"))
    }

    @Test
    fun `a known family is accepted before the provider's list arrives`() {
        assertTrue(ModelName.knownFamily("gpt-6.1-sol"))
        assertTrue(ModelName.knownFamily("o3-mini"))
        assertTrue(ModelName.knownFamily("gemini-flash-latest"))
        assertTrue(ModelName.knownFamily("muse-ember-1.1"))
        assertFalse(ModelName.knownFamily("my-own-model"))
    }
}
