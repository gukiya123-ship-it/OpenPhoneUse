package com.phoneuse.agent

import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.UiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProgressTest {
    private val kung = "com.coupang.mobile"

    private fun filled() = RunProgress { pkg -> if (pkg == kung) "쿠팡" else null }.apply {
        step(12)
        action("탭: 검색", kung)
        action("입력: 무선 이어폰", kung)
        action("탭: 최저가순", kung)
        search(listOf("무선 이어폰 추천"))
        search(listOf("갤럭시 버즈 가격"))
        plan(3, 5, "결제")
        remembered("무선 이어폰을 좋아해")
        steering("쿠팡 말고 11번가도 봐")
        screen(LoginWall.Kind.ACCOUNT_CHOOSER)
    }

    @Test fun aRunThatDidNothingHasNothingToReport() {
        val p = RunProgress()
        assertTrue(p.isEmpty)
        assertFalse(p.hasWork)
        p.step(1)
        assertFalse(p.hasWork)
    }

    @Test fun reportOfAStoppedRunSaysHowFarItGotAndWhatToDoNext() {
        val text = filled().report(StopReason.STOPPED_BY_USER)
        assertTrue(text, text.startsWith("**멈췄어요 · 12단계까지 함**"))
        assertTrue(text, text.contains("앱: 쿠팡 3동작"))
        assertTrue(text, text.contains("한 일: 탭: 검색 → 입력: 무선 이어폰 → 탭: 최저가순"))
        assertTrue(text, text.contains("계획: 3/5 완료 · 하던 것: 결제"))
        assertTrue(text, text.contains("웹 검색 2회"))
        assertTrue(text, text.contains("무선 이어폰 추천"))
        assertTrue(text, text.contains("기억 1개 저장"))
        assertTrue(text, text.contains("추가 지시"))
        // The sign-in screen it ended on is the blocker, with the user's next step for it.
        assertTrue(text, text.contains("계정 선택 화면"))
        assertTrue(text, text.contains("\"이어서\""))
    }

    @Test fun aLoginWallIsNamedEvenWhenTheRunWasStoppedByTheUser() {
        // The user's own Stop keeps its own headline, but the wall is still the blocker and the next step.
        val text = filled().report(StopReason.STOPPED_BY_USER)
        assertTrue(text, text.startsWith("**멈췄어요"))
        assertTrue(text, text.contains("계정 선택 화면"))
        assertTrue(text, text.contains("폰에서 계정을 고른 뒤"))
    }

    @Test fun aLoginWallThatEndedTheRunIsTheHeadline() {
        val text = filled().report(StopReason.LOGIN_WALL)
        assertTrue(text, text.startsWith("**로그인 때문에 멈췄어요 · 12단계까지 함**"))
    }

    @Test fun stepLimitAndServiceLossHaveTheirOwnHeadline() {
        val p = RunProgress().apply { step(400); action("스크롤", "com.android.settings") }
        assertTrue(p.report(StopReason.STEP_LIMIT).startsWith("**단계 한도에 닿아 멈췄어요 · 400단계까지 함**"))
        assertTrue(p.report(StopReason.SERVICE_LOST).contains("접근성 서비스가 꺼져서"))
    }

    @Test fun aFailureDetailIsTheBlocker() {
        val p = RunProgress().apply { step(3); action("탭: 로그인", "com.app"); failed("ERROR: 401 unauthorized") }
        val text = p.report(StopReason.MODEL_ERROR, "모델 호출 실패: boom")
        assertTrue(text, text.contains("막힌 데: 모델 호출 실패: boom"))
        assertTrue(text, text.contains("잠시 뒤 다시 시도"))
    }

    @Test fun screenJumpsAreCountedInTheReport() {
        val p = RunProgress().apply { step(9); action("스크롤", "com.app") }
        p.jumped()
        p.jumped()
        assertTrue(p.report(StopReason.STOPPED_BY_USER).contains("화면 점프 2회"))
    }

    @Test fun milestoneIsOneLineOfWhereTheRunIs() {
        val line = filled().milestone()
        assertTrue(line, line.startsWith("12단계"))
        assertTrue(line, line.contains("쿠팡 3동작"))
        assertTrue(line, line.contains("웹 검색 2회"))
        assertTrue(line, line.contains("계획 3/5"))
        assertTrue(line, line.contains("마지막: 탭: 최저가순"))
    }

    @Test fun aFinishedRunWithoutItsOwnSummaryStillSaysSomething() {
        val text = RunProgress().apply { step(4); action("탭: 저장", "com.app") }.summary()
        assertTrue(text, text.startsWith("**끝냈어요"))
        assertTrue(text, text.contains("4단계"))
    }

    @Test fun aPackageWithNoNameIsShownAsItself() {
        val p = RunProgress().apply { step(2); action("탭: 확인", "com.unknown.app") }
        assertTrue(p.report(StopReason.ERROR).contains("com.unknown.app"))
    }

    // --- Login walls: recognised from the screen, never guessed ------------------------------------------------

    private fun screen(text: String, nodes: List<UiNode> = emptyList(), pkg: String = "com.app"): CompressedScreen {
        val elements = nodes.mapIndexed { i, n -> (i + 1) to n }.toMap()
        return CompressedScreen(
            text = "app: $pkg | screen 1080x2400\n$text",
            elements = elements,
            labels = elements.mapValues { (_, n) -> n.text ?: n.contentDescription ?: "" },
            packageName = pkg,
            fullLabels = elements.mapValues { (_, n) -> n.text ?: n.contentDescription ?: "" },
            displayWidth = 1080,
            displayHeight = 2400,
        )
    }

    private fun field(y: Int, text: String = "", password: Boolean = false) = UiNode(
        windowId = 0, path = listOf(y), className = "android.widget.EditText", text = text,
        contentDescription = null, hint = null, viewId = null,
        bounds = Bounds(100, y, 900, y + 120), editable = true, password = password,
    )

    @Test fun aPasswordFieldIsASignInForm() {
        assertEquals(LoginWall.Kind.CREDENTIALS, LoginWall.detect(screen("로그인", listOf(field(600, password = true)))))
    }

    @Test fun theAccountPickerTheOauthPageAndTheBiometricCheckAreRecognised() {
        assertEquals(LoginWall.Kind.ACCOUNT_CHOOSER, LoginWall.detect(screen("계정 선택\n다른 계정 사용")))
        assertEquals(LoginWall.Kind.OAUTH, LoginWall.detect(screen("Continue with Google")))
        assertEquals(LoginWall.Kind.BIOMETRIC, LoginWall.detect(screen("삼성 패스로 확인")))
    }

    @Test fun anOrdinaryScreenIsNoWall() {
        assertNull(LoginWall.detect(screen("검색 결과 12개\n무선 이어폰")))
        assertNull(LoginWall.detect(null))
        // "로그인" in a promo banner without a form is not a wall.
        assertNull(LoginWall.detect(screen("로그인하고 3천원 쿠폰 받기")))
    }

    @Test fun everyWallComesWithANoteForTheModelALineForTheUserAndANextStep() {
        for (kind in LoginWall.Kind.entries) {
            assertTrue(LoginWall.note(kind), LoginWall.note(kind).startsWith("# Sign-in screen"))
            assertTrue(LoginWall.line(kind).isNotBlank())
            assertTrue(LoginWall.blocked(kind).isNotBlank())
            assertTrue(LoginWall.nextStep(kind).contains("이어서"))
        }
    }

    // --- Smooth scrolling: distances, durations, reveal, lane, jumps -------------------------------------------

    private val viewport = Bounds(0, 0, 1080, 2400)

    @Test fun aStepIs50To60PercentOfTheViewport() {
        assertEquals(SmoothScroll.STEP_MIN, SmoothScroll.stepFraction(10, 2400), 0.001f)
        assertEquals(0.64f, SmoothScroll.stepFraction(1320, 2400), 0.001f)
        assertEquals(SmoothScroll.STEP_MAX, SmoothScroll.stepFraction(2000, 2400), 0.001f)
        // v0.1.02: the floor is 64% of the screen and the ceiling 76%, so a long list crosses in one flick.
        assertEquals(0.64f, SmoothScroll.STEP_MIN, 0.001f)
        assertEquals(0.76f, SmoothScroll.STEP_MAX, 0.001f)
    }

    @Test fun aSwipeTakesBetween110And150Ms() {
        assertEquals(85L, SmoothScroll.durationFor(SmoothScroll.STEP_MIN))
        assertEquals(120L, SmoothScroll.durationFor(SmoothScroll.STEP_MAX))
        val mid = SmoothScroll.durationFor(SmoothScroll.STEP)
        assertTrue("$mid", mid in 85L..120L)
    }

    @Test fun aDownSwipeMovesTheFingerUpAndStaysInsideTheBox() {
        val s = SmoothScroll.stroke(viewport, "down")
        assertEquals("down", s.direction)
        assertTrue(s.y2 < s.y1)
        assertEquals(0.63f, s.fraction, 0.001f)
        assertTrue(s.ms in 110L..150L)
        assertTrue(s.y1 < viewport.bottom && s.y2 > viewport.top)
    }

    @Test fun anElementInsideTheSafeMiddleNeedsNoSwipe() {
        assertNull(SmoothScroll.revealStroke(Bounds(100, 1100, 900, 1300), viewport))
    }

    @Test fun anElementBelowTheFoldIsBroughtUpByShortSwipes() {
        val below = Bounds(100, 2200, 900, 2350)
        val first = SmoothScroll.revealStroke(below, viewport)!!
        assertEquals("down", first.direction)
        assertTrue(first.fraction in SmoothScroll.STEP_MIN..SmoothScroll.STEP_MAX)
        val plan = SmoothScroll.planReveal(Bounds(100, 6000, 900, 6200), viewport)
        assertTrue(plan.isNotEmpty())
        assertTrue(plan.size <= SmoothScroll.MAX_REVEAL_SWIPES)
        assertTrue(plan.all { it.fraction in SmoothScroll.STEP_MIN..SmoothScroll.STEP_MAX })
    }

    @Test fun anElementAboveTheFoldComesDown() {
        val above = Bounds(100, -300, 900, -100)
        assertEquals("up", SmoothScroll.revealStroke(above, viewport)!!.direction)
    }

    private fun movedScreen(shift: Int): CompressedScreen {
        val nodes = listOf("검색", "결과 1", "결과 2", "결과 3").mapIndexed { i, label ->
            UiNode(
                windowId = 0, path = listOf(i), className = "android.widget.TextView", text = label,
                contentDescription = null, hint = null, viewId = null,
                bounds = Bounds(0, 400 + i * 300 + shift, 1080, 500 + i * 300 + shift),
            )
        }
        return screen("", nodes)
    }

    @Test fun aScreenThatMovesFarMoreThanAStepIsAJump() {
        assertFalse(SmoothScroll.jumpDetected(movedScreen(0), movedScreen(500)))
        assertTrue(SmoothScroll.jumpDetected(movedScreen(0), movedScreen(1900)))
        assertFalse(SmoothScroll.jumpDetected(movedScreen(0), null))
    }

    @Test fun aSwipeLaneSteersAwayFromTheControlTheUserJustChose() {
        val list = Bounds(0, 300, 1080, 2400)
        val chosen = Bounds(90, 700, 990, 850)
        val lane = SmoothScroll.laneBox(list, chosen)
        // The lane is the clear band below the chosen control, so a swipe never starts on it.
        assertFalse(lane.top < chosen.bottom && chosen.top < lane.bottom)
        assertTrue(lane.bottom - lane.top > (list.bottom - list.top) * SmoothScroll.STEP_MIN)
        // Nothing to avoid: the whole box.
        assertEquals(list, SmoothScroll.laneBox(list, null))
    }

    // --- Gesture chains: the same numbers again ---------------------------------------------------------------

    @Test fun aRecordedChainReplaysWithTheSameDistanceSpeedAndOrder() {
        val chain = GestureChain()
        chain.tap(500, 800)
        chain.scroll(SmoothScroll.Move("down", 0.63f, 280L))
        chain.focus(500, 1500)
        assertEquals(SmoothScroll.Move("down", 0.63f, 280L), chain.lastScroll())
        val strokes = chain.replay(viewport)
        assertEquals(3, strokes.size)
        assertEquals("tap", strokes[0].direction)
        assertEquals(500, strokes[0].x1)
        assertEquals("down", strokes[1].direction)
        assertEquals(0.63f, strokes[1].fraction, 0.001f)
        assertEquals(280L, strokes[1].ms)
        assertEquals("focus", strokes[2].direction)
        assertTrue(chain.note(), chain.note().contains("스크롤 아래 63% · 280ms"))
        assertNotNull(chain.steps())
    }

    @Test fun aChainKeepsOnlyItsLatestGestures() {
        val chain = GestureChain(max = 3)
        repeat(5) { chain.tap(it, it) }
        assertEquals(3, chain.steps().size)
        assertEquals(GestureChain.Step.Tap(4, 4), chain.steps().last())
    }
}
