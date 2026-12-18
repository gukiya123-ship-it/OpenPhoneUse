package com.phoneuse.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.0.78: the owner typed 카카오방문택배신청 and the model answered with text alone — "지금 이 환경에서는 폰을 직접 조작해
 * 방문택배를 대신 접수할 수 없어(외부 브리지 도구 실행 불가; … Gemini Apps Activity가 꺼져 있어 …) 직접 신청하려면 아래
 * 경로로 …" — although every phone tool was in its list. The guard's text analysis and the correction it sends back.
 */
class PhoneTaskGuardTest {
    private val hallucinated = "지금 이 환경에서는 주인님 폰의 카카오톡·카카오페이 화면을 직접 조작해 방문택배를 대신 접수할 수 없어" +
        "(외부 브리지 도구 실행 불가; 구글 드라이브·시트·워크스페이스 연동 역시 Google 계정에서 Gemini Apps Activity가 꺼져 있어 사용할 수 없음). " +
        "직접 신청하려면 아래 경로로 진행하면 돼."

    @Test fun theOwnersReportIsARefusalAndAPhoneTask() {
        assertTrue(PhoneTaskGuard.isRefusal(hallucinated))
        assertTrue(PhoneTaskGuard.isHandback(hallucinated))
        assertTrue(PhoneTaskGuard.asksPhoneTask("카카오방문택배신청"))
        assertTrue(PhoneTaskGuard.needsToolNudge("카카오방문택배신청", hallucinated))
    }

    @Test fun terseAndEnglishAppRequestsCount() {
        for (m in listOf(
            "카카오방문택배신청", "쿠팡 열어줘", "배민에서 치킨 주문해줘", "카톡으로 엄마한테 보내줘",
            "토스에서 5만원 송금해줘", "와이파이 꺼줘", "스크린샷 찍어줘", "쿠팡",
            "Open Coupang and order shampoo", "네이버 검색해줘", "eClass에서 과제 제출해줘",
        )) assertTrue(m, PhoneTaskGuard.asksPhoneTask(m))
    }

    @Test fun questionsAboutThePhoneAreNotTasks() {
        for (m in listOf(
            "카카오톡이 뭐야?", "쿠팡 주문은 어떻게 해?", "토스 송금 수수료 얼마야", "와이파이가 왜 안 돼?",
            "오늘 날씨 어때?", "이 문장 영어로 번역해줘", "그거 요약해줘", "응 고마워",
        )) assertFalse(m, PhoneTaskGuard.asksPhoneTask(m))
    }

    @Test fun anOrdinaryAnswerIsNotARefusal() {
        for (r in listOf(
            "방문택배는 카카오페이 앱에서 신청할 수 있어요. kb손해보험 택배로 접수됩니다.",
            "네, 알겠습니다.", "날씨는 맑고 12도야.",
        )) assertFalse(r, PhoneTaskGuard.isRefusal(r))
        assertFalse(PhoneTaskGuard.needsToolNudge("오늘 날씨 알려줘", "날씨는 맑고 12도야."))
    }

    @Test fun theNudgeNamesTheRealCauseOnlyWhenTheServiceIsOff() {
        val ok = PhoneTaskGuard.nudge(deviceReady = true)
        assertTrue("all phone tools are named", "open_app" in ok && "get_screen" in ok && "tap" in ok)
        assertTrue("an invented limitation is refused", "external bridge" in ok && "Gemini Apps Activity" in ok)
        assertTrue("the model is sent to the tools", "call open_app or get_screen now" in ok)

        val off = PhoneTaskGuard.nudge(deviceReady = false)
        assertTrue(off, "accessibility service" in off && "Settings › 접근성" in off)
        assertFalse(off, "external bridge" in off && "you have full access" in off)
        assertTrue(PhoneTaskGuard.accessibilityOff().contains("접근성"))
    }
}
