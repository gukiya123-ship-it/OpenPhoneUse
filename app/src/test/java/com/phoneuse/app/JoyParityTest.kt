package com.phoneuse.app

import com.phoneuse.overlay.*
import com.phoneuse.voice.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class JoyParityTest {
    @Test fun mixUsesSelectedModelEvenWithCachedLuna() {
        val mode = AuthMode.COMPATIBLE
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(
            ModelProviders.BASE_URL to TerraSeed.MIX,
            ModelProviders.autoLightPref(mode) to "gpt-6-luna",
        )
        assertEquals("gpt-6.1-terra", ModelProviders.defaultModel(prefs, mode))
        assertNull(ModelProviders.lightModel(prefs, mode))
        prefs[ModelProviders.modelPref(mode)] = "gpt-6.2-sol"
        assertEquals("gpt-6.2-sol", ModelProviders.chosenModel(prefs, mode))
        assertNull(ModelProviders.lightModel(prefs, mode))

        prefs[ModelProviders.BASE_URL] = CompatibleEndpoints.APIMASTER_BASE_URL
        prefs.remove(ModelProviders.autoLightPref(mode))
        assertEquals("gpt-6-luna", ModelProviders.lightModel(prefs, mode))
    }

    @Test fun openCheapUsesTheServersOwnBareTerraModel() {
        val url = "https://api.opencheap.si/v1/"
        assertTrue(CompatibleEndpoints.PRESETS.any { it.name == "OpenCheap" && it.baseUrl == url })
        assertTrue(CompatibleEndpoints.isOpenCheap(url.dropLast(1)))
        assertFalse(CompatibleEndpoints.isOpenCheap("https://api.opencheap.si.example/v1/"))
        // v0.1.01: the server lists bare ids (`gpt-6.1-terra`), and its verified picks come first.
        assertEquals(CompatibleEndpoints.OPENCHEAP_MODELS, CompatibleEndpoints.modelPresets(url))
        assertEquals("gpt-6.1-terra", CompatibleEndpoints.OPENCHEAP_MODELS.first())
        val prefs = androidx.datastore.preferences.core.mutablePreferencesOf(ModelProviders.BASE_URL to url)
        assertEquals("gpt-6.1-terra", ModelProviders.defaultModel(prefs, AuthMode.COMPATIBLE))
    }

    @Test fun openCheapFollowsMixAndMasterInThePersonalBuildOrder() {
        fun plan(master: String, mix: String, openCheap: String = "o", stored: String = "u") =
            TerraSeed.plan(false, AuthMode.COMPATIBLE, CompatibleEndpoints.UNOROUTER_BASE_URL,
                stored, "u", master, mix, openCheap)
        // v0.1.01 personal build order: OpenCheap first, then KuaiAPI Mix, then APIMaster.
        assertEquals(CompatibleEndpoints.OPENCHEAP_BASE_URL, plan("a", "m")!!.base)
        assertEquals(TerraSeed.MIX, plan("a", "m", "")!!.base)
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, plan("a", "", "")!!.base)
        val fallback = plan("", "", "o")!!
        assertEquals("https://api.opencheap.si/v1/", fallback.base)
        assertEquals("gpt-6.1-terra", fallback.model)
        assertEquals(ReasoningEffort.HIGH, fallback.effort)
        assertNull(plan("", "", "o", "custom"))
        assertNull(plan("", "", "o", ""))
        assertNull(plan("", "", ""))
    }

    @Test fun onlyStableNavigationPrepares() {
        val partial = PartialCommand()
        for (word in listOf("삭제", "결제", "확인", "설정 열어줘 그리고 결제")) {
            repeat(2) { assertFalse(partial.offer(word)) }
        }
        assertFalse(partial.offer("스크롤"))
        assertTrue(partial.offer("스크롤"))
        assertFalse(partial.offer("스크롤"))
    }
    @Test fun idlePhase() {
        val idle = CursorIdle()
        assertEquals(0f, idle.angle(0), 0f)
        assertEquals(-3.5f, idle.angle(1200), .0001f)
        assertEquals(3.5f, idle.angle(3600), .0001f)
        // During the initial smoothstep ramp the peak delta is .009663 at 340ms.
        assertEquals(-1.660049f, idle.angle(340), .00001f)
        for (n in 4801L..9600L) {
            assertTrue(abs(idle.angle(n)) < 4)
            assertTrue(abs(idle.angle(n) - idle.angle(n-1)) < .007f)
        }
        idle.move(1200, 100)
        idle.move(1300, 190)
        assertEquals(0f, idle.angle(1729), 0f)
        idle.reset()
        assertEquals(-3.5f, idle.angle(1200), .0001f)
    }

    @Test fun captionGeometry() {
        val m = CaptionMetrics(1f,17f,22)
        assertEquals(listOf(12,6,7),listOf(m.side,m.top,m.bottom))
        assertEquals(18f,m.radius(1,36),0f)
        assertEquals(24f,m.radius(3,90),0f)
    }

    @Test fun expiry() {
        val ink = InkMarks<Int>()
        val a = Box(0,0,5,5)
        ink.addCaption(1,a,0)
        ink.addCaption(2,Box(5,0,10,5),100)
        assertEquals(2600L,ink.nextExpiry())
        ink.prune(2599)
        assertEquals(2,ink.marks.size)
        ink.prune(2600)
        assertEquals(2,ink.marks.single().value)
        ink.addCaption(3,Box(4,0,9,5),2700)
        assertEquals(3,ink.marks.single().value)
        assertNull(ink.nextExpiry())
        repeat(70) { ink.addStroke(it) }
        assertEquals(64,ink.marks.size)
        ink.clear()
        assertTrue(ink.marks.isEmpty())
    }

    @Test fun spring() {
        val bars = VoiceBars()
        assertFalse(bars.level(FloatArray(5),0))
        assertTrue(bars.level(FloatArray(5){1f},1000))
        bars.advance(1016)
        assertTrue(bars.heights[0] in .01f.. .2f)
        bars.level(FloatArray(5),1040)
        val release = bars.heights[0]
        bars.advance(1056)
        assertTrue(bars.heights[0] > release)
        assertFalse(bars.advance(1400))
    }

    @Test fun cadence() {
        fun sample(step: Long): Float {
            val bars = VoiceBars()
            bars.level(FloatArray(5){1f},0)
            for (t in step..192L step step) bars.advance(t)
            return bars.heights[0]
        }
        assertEquals(sample(16),sample(8),.0001f)
        assertEquals(sample(16),sample(32),.0001f)
    }

    @Test fun spectrum() {
        val s = VoiceSpectrum(16000)
        assertNull(s.feed(ByteArray(640),640))
        assertTrue(s.feed(ByteArray(640),640)!!.all { it == 0f })
        val pcm = java.nio.ByteBuffer.allocate(1280).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(640) { pcm.putShort((1200*sin(2*PI*1000*it/16000)).toInt().toShort()) }
        val bands = s.feed(pcm.array(),1280)!!
        assertEquals(5,bands.size)
        assertTrue(bands[2] > .8f && bands[0] < .1f)
    }

    @Test fun terraPresets() {
        assertEquals(listOf("gpt-6.1-terra","gpt-6.2-sol","gpt-6-luna"),CompatibleEndpoints.modelPresets(TerraSeed.MIX))
        assertFalse(CompatibleEndpoints.modelPresets(CompatibleEndpoints.UNOROUTER_BASE_URL).contains("gpt-6.1-terra"))
        assertEquals("gpt-6.1-terra",CompatibleEndpoints.modelPresets(CompatibleEndpoints.APIMASTER_BASE_URL).first())
    }

    @Test fun terraMigration() {
        fun plan(master: String = "a", mix: String = "m", openCheap: String = "", stored: String = "u", seeded: Boolean = false,
                 base: String = CompatibleEndpoints.UNOROUTER_BASE_URL, mode: AuthMode = AuthMode.COMPATIBLE) =
            TerraSeed.plan(seeded,mode,base,stored,"u",master,mix,openCheap)
        // v0.1.01 personal build order: OpenCheap first, then KuaiAPI Mix, then APIMaster.
        assertEquals("o", plan(openCheap = "o")!!.key)
        assertEquals(CompatibleEndpoints.OPENCHEAP_BASE_URL, plan(openCheap = "o")!!.base)
        assertEquals("m", plan()!!.key)
        assertEquals(TerraSeed.MIX, plan("")!!.base)
        assertEquals("a", plan(mix = "")!!.key)
        assertEquals(CompatibleEndpoints.APIMASTER_BASE_URL, plan(mix = "")!!.base)
        assertEquals(ReasoningEffort.HIGH, plan("")!!.effort)
        assertNull(plan("",""))
        assertNull(plan("","",""))
        assertNull(plan(stored=""))
        assertNull(plan(stored="custom"))
        assertNull(plan(seeded=true))
        assertNull(plan(base="https://example.org/v1"))
        assertNull(plan(mode=AuthMode.GEMINI))
    }
}
