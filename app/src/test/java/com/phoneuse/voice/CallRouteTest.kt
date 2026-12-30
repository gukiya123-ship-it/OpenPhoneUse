package com.phoneuse.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which sentences a call answers itself and which ones it hands to the agent: anything that opens, sends, searches or
 * reads the phone goes the slow way, because the short path cannot do it at all.
 */
class CallRouteTest {
    @Test fun sharingNeverStartsADetachedTask() {
        assertEquals(CallRoute.Way.TALK, CallRoute.way("지도 열어줘", busy = true, sharing = true))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("지도 열어줘"))
    }

    @Test
    fun `small talk and questions about nothing on the phone go the short way`() {
        assertEquals(CallRoute.Way.TALK, CallRoute.way("오늘 하루 어땠어?"))
        assertEquals(CallRoute.Way.TALK, CallRoute.way("안녕, 나 좀 심심해"))
        assertEquals(CallRoute.Way.TALK, CallRoute.way("지금 몇 시야?"))
        assertEquals(CallRoute.Way.TALK, CallRoute.way("너는 뭐 하는 애야"))
    }

    @Test
    fun `an instruction that touches an app goes to the agent`() {
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("유튜브 좀 열어 줘"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("유튜브좀열어줘"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("카톡으로 엄마한테 보내줘"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("화면 캡처해서 보여줘"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("설정에서 밝기 낮춰"))
    }

    @Test
    fun `facts that are only right if they are read now go to the agent`() {
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("오늘 날씨 어때?"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("내일 미세먼지 괜찮아?"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("내 캘린더 일정 알려줘"))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("삼성전자 주가 얼마야"))
    }

    @Test
    fun `a run in progress always takes the sentence`() {
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("그래서 어땠어", busy = true))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way("응", waitingOnCard = true))
    }

    @Test
    fun `a long sentence is taken as a task`() {
        val long = "아까 말한 그거 있잖아 그거 좀 다시 정리해서 알려주면 좋겠는데 지금은 너무 정신이 없어서 나중에 차분할 때 다시 얘기해줄래 아니면 내일 아침에 시간 될 때 차분하게 하나씩 짚어보면서 같이 이야기해보자"
        assertEquals(CallRoute.Way.AGENT, CallRoute.way(long))
        assertEquals(CallRoute.Way.AGENT, CallRoute.way(""))
    }
}
