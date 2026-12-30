package com.phoneuse.agent

import com.phoneuse.model.InputItem
import com.phoneuse.screen.Bounds
import com.phoneuse.screen.CompressedScreen
import com.phoneuse.screen.ScreenSnapshot
import com.phoneuse.screen.TreeCompressor
import com.phoneuse.screen.UiNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.02 brain: the consent sheet (필수 vs 선택, disabled button), the auth prompt (biometric / passcode keypad /
 * pattern / secure keyboard), the installer gate, the loop / oscillation / loading / scroll-end advisor and the
 * plan + confirmed-figure ledger.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class V102BrainTest {

    // ---- screen builders --------------------------------------------------------------------

    private fun node(
        text: String? = null,
        y: Int = 100,
        clickable: Boolean = false,
        checkable: Boolean = false,
        checked: Boolean = false,
        enabled: Boolean = true,
        editable: Boolean = false,
        password: Boolean = false,
        cls: String = "android.widget.Button",
        desc: String? = null,
    ) = UiNode(
        windowId = 0, path = listOf(y), className = cls, text = text, contentDescription = desc,
        hint = null, viewId = null, bounds = Bounds(80, y, 1000, y + 80),
        clickable = clickable, checkable = checkable, checked = checked, enabled = enabled,
        editable = editable, password = password,
    )

    private fun snap(pkg: String, vararg nodes: UiNode) = ScreenSnapshot(pkg, 1080, 2400, nodes.toList())

    private fun screen(pkg: String, vararg nodes: UiNode): CompressedScreen =
        TreeCompressor.compress(snap(pkg, *nodes))

    private fun call(name: String, args: String) = InputItem.FunctionCall("c1", name, args)

    // ---- consent sheet ----------------------------------------------------------------------

    private fun checkbox(label: String, y: Int, checked: Boolean = false) =
        node(text = label, y = y, clickable = true, checkable = true, checked = checked, cls = "android.widget.CheckBox")

    private fun consentSnap(
        pkg: String = "com.example.app",
        mandatoryChecked: Boolean = false,
        optionalChecked: Boolean = false,
        proceedEnabled: Boolean = true,
        proceedLabel: String = "동의하고 계속",
        extra: List<UiNode> = emptyList(),
    ) = snap(
        pkg,
        checkbox("[필수] 이용약관 동의", 300, mandatoryChecked),
        checkbox("[선택] 마케팅 정보 수신 동의", 400, optionalChecked),
        node(proceedLabel, y = 2200, clickable = true, enabled = proceedEnabled),
        *extra.toTypedArray(),
    )

    @Test fun aConsentSheetIsReadWithMandatoryOptionalAndProceed() {
        val s = TreeCompressor.compress(consentSnap())
        assertTrue(ConsentSheet.detect(s))
        val a = ConsentSheet.analyze(s)
        assertEquals(1, a.mandatory.size)
        assertEquals(1, a.optional.size)
        assertFalse(a.ready)
        assertEquals("동의하고 계속", a.proceed?.label)
        assertTrue(a.proceedEnabled)
        // The first click ticks only the unchecked mandatory box.
        val hit = ConsentSheet.nextTap(s)!!
        assertEquals(ConsentSheet.Kind.MANDATORY, hit.kind)
        assertTrue(hit.label.contains("필수"))
    }

    @Test
    fun kindOfSeparatesAllAgreeOptionalAndRequired() {
        assertEquals(ConsentSheet.Kind.ALL, ConsentSheet.kindOf("전체 동의"))
        assertEquals(ConsentSheet.Kind.OPTIONAL, ConsentSheet.kindOf("[선택] 마케팅 정보 수신 동의"))
        assertEquals(ConsentSheet.Kind.OPTIONAL, ConsentSheet.kindOf("이벤트·혜택 알림 받기"))
        assertEquals(ConsentSheet.Kind.MANDATORY, ConsentSheet.kindOf("[필수] 개인정보 수집 및 이용 동의"))
        assertEquals(ConsentSheet.Kind.MANDATORY, ConsentSheet.kindOf("만 14세 이상입니다"))
        // A bare agree checkbox is required; an unreadable one is not ticked.
        assertEquals(ConsentSheet.Kind.MANDATORY, ConsentSheet.kindOf("위 내용에 동의합니다"))
        assertEquals(ConsentSheet.Kind.OPTIONAL, ConsentSheet.kindOf("알림 받기"))
    }

    @Test
    fun aTickedOptionalBoxIsUntickedAndTheEnabledProceedTappedOnlyWhenReady() {
        val optionalTicked = TreeCompressor.compress(consentSnap(mandatoryChecked = true, optionalChecked = true))
        val uncheck = ConsentSheet.nextTap(optionalTicked)!!
        assertEquals(ConsentSheet.Kind.OPTIONAL, uncheck.kind)
        assertTrue(uncheck.label.contains("선택"))

        val ready = TreeCompressor.compress(consentSnap(mandatoryChecked = true, optionalChecked = false))
        val proceed = ConsentSheet.nextTap(ready)!!
        assertEquals(ConsentSheet.Kind.PROCEED, proceed.kind)
        assertEquals("동의하고 계속", proceed.label)
    }

    @Test
    fun aDisabledProceedButtonIsNeverClickedAndTheNoteSaysWhy() {
        val s = TreeCompressor.compress(consentSnap(mandatoryChecked = true, proceedEnabled = false))
        assertNull(ConsentSheet.nextTap(s))
        val note = ConsentSheet.note(s)!!
        assertTrue(note, note.contains("disabled"))
        assertTrue(note, note.contains("[선택]"))
        // The ticked mandatory box is not ticked again.
        val fresh = TreeCompressor.compress(consentSnap())
        assertTrue(ConsentSheet.note(fresh)!!.contains("tick the unchecked [필수]"))
    }

    @Test
    fun aSheetWithOnlyTheAllAgreeBoxTicksItThenProceeds() {
        val allOnly = snap(
            "com.example.app",
            checkbox("약관 전체 동의 (필수)", 300),
            node("동의하고 시작", y = 2200, clickable = true),
        )
        val s = TreeCompressor.compress(allOnly)
        val hit = ConsentSheet.nextTap(s)!!
        assertEquals(ConsentSheet.Kind.ALL, hit.kind)
        // Ticked: the proceed button runs only because its label itself is a consent button.
        val ticked = TreeCompressor.compress(
            snap("com.example.app", checkbox("약관 전체 동의 (필수)", 300, checked = true), node("동의하고 시작", y = 2200, clickable = true)),
        )
        assertEquals(ConsentSheet.Kind.PROCEED, ConsentSheet.nextTap(ticked)?.kind)
    }

    @Test
    fun aCheckoutOrDangerScreenIsNeverTouched() {
        val checkout = TreeCompressor.compress(
            snap(
                "com.example.app",
                checkbox("[필수] 이용약관 동의", 300),
                node("결제 금액 12,000원", y = 500),
                node("결제하기", y = 2200, clickable = true),
            ),
        )
        assertTrue(ConsentSheet.dangerous(checkout))
        assertNull(ConsentSheet.nextTap(checkout))

        val delete = TreeCompressor.compress(
            snap("com.example.app", checkbox("[필수] 이용약관 동의", 300), node("삭제하기", y = 2200, clickable = true)),
        )
        assertNull(ConsentSheet.nextTap(delete))
    }

    @Test
    fun aNoticeDialogWithOnlyAPlainNextButtonIsLeftToTheModel() {
        // No checkbox and only a plain "확인": this is an update notice, not a consent button.
        val notice = TreeCompressor.compress(
            snap("com.example.app", node("이용약관 개정 안내", y = 300), node("확인", y = 2200, clickable = true)),
        )
        assertTrue(ConsentSheet.detect(notice))
        assertNull(ConsentSheet.nextTap(notice))
        assertNotNull(ConsentSheet.note(notice))
    }

    @Test
    fun anOrdinaryScreenIsNotAConsentSheet() {
        val s = screen("com.example.app", node("홈", y = 100), node("다음", y = 2200, clickable = true))
        assertFalse(ConsentSheet.detect(s))
        assertNull(ConsentSheet.nextTap(s))
        assertNull(ConsentSheet.note(s))
    }

    // ---- ToolExecutor: consent fast path + disabled tap ----------------------------------

    @Test
    fun theExecutorTicksTheMandatoryBoxAndPressesProceedWithoutAModelCall() = runTest {
        val s1 = consentSnap(mandatoryChecked = false, proceedEnabled = false)
        val s2 = consentSnap(mandatoryChecked = true, proceedEnabled = true)
        val s3 = snap(
            "com.example.app",
            node("가입 완료", y = 300),
            node("홈으로", y = 2200, clickable = true),
            node("내 정보", y = 2300, clickable = true),
        )
        val dev = FakeDeviceController(listOf(s1, s2, s3)).apply { clickResult = true }
        val ex = ToolExecutor(dev, FakeUserGate())
        val r = ex.observe()
        val clicks = dev.calls.filter { it.startsWith("click(") }
        assertEquals(clicks.toString(), 2, clicks.size)
        assertTrue(clicks[0], clicks[0].contains("[필수] 이용약관 동의"))
        assertTrue(clicks[1], clicks[1].contains("동의하고 계속"))
        // None of the optional box was clicked.
        assertTrue(clicks.none { it.contains("마케팅") })
        assertTrue(r.output.contains("가입 완료"))
        assertNotNull(r.screen)
    }

    @Test
    fun aDisabledButtonTapIsRefusedWithoutTouchingThePhone() = runTest {
        val s = snap(
            "com.example.app",
            node("동의하고 계속", y = 2200, clickable = true, enabled = false),
            node("홈", y = 100, clickable = true),
        )
        val dev = FakeDeviceController(listOf(s)).apply { clickResult = true }
        val ex = ToolExecutor(dev, FakeUserGate())
        val r = ex.execute(call("tap", """{"index":1}"""), TreeCompressor.compress(s))
        assertTrue(r.output, r.output.startsWith("STOPPED:"))
        assertTrue(r.output, r.output.contains("disabled"))
        assertTrue(dev.calls.toString(), dev.calls.none { it.startsWith("tap(") || it.startsWith("click(") })
    }

    // ---- auth gate --------------------------------------------------------------------------

    @Test
    fun aFingerprintOrFacePromptIsAnAuthPause() {
        val fp = screen("com.android.systemui", node("지문 인식", y = 500), node("확인", y = 800, clickable = true))
        assertEquals(AuthGate.Kind.BIOMETRIC, AuthGate.detect(fp))
        val note = AuthGate.note(AuthGate.Kind.BIOMETRIC)
        assertTrue(note, note.contains("hand_to_user"))

        val face = screen("com.example.bank", node("얼굴 인식으로 인증", y = 500), node("확인", y = 800, clickable = true))
        assertEquals(AuthGate.Kind.BIOMETRIC, AuthGate.detect(face))
    }

    @Test
    fun aSamsungPassAutofillChipIsNotABiometricPrompt() {
        val suggestion = screen(
            "com.example.bank",
            node("삼성 패스로 로그인", y = 500, clickable = true),
            node("아이디", y = 700, editable = true),
            node("비밀번호", y = 800, editable = true, password = true),
        )
        assertNull(AuthGate.detect(suggestion))
    }

    @Test
    fun anOrdinaryLoginFormIsTypedNotPaused() {
        val login = screen(
            "com.example.bank",
            node("아이디", y = 700, editable = true),
            node("비밀번호", y = 800, editable = true, password = true),
            node("로그인", y = 900, clickable = true),
        )
        assertNull(AuthGate.detect(login))
        assertNull(AuthGate.alternative(login))
    }

    @Test
    fun anAppPasscodeKeypadIsDetected() {
        val keys = (1..9).map { i -> node("$i", y = 800 + i * 100, clickable = true) } +
            node("0", y = 1800, clickable = true) + node("지우기", y = 1900, clickable = true)
        val pad = screen("com.toss", node("간편비밀번호를 입력해 주세요", y = 300), *keys.toTypedArray())
        assertEquals(AuthGate.Kind.PASSCODE, AuthGate.detect(pad))
        assertTrue(AuthGate.digitKeys(pad) >= 6)
        assertTrue(AuthGate.line(AuthGate.Kind.PASSCODE).contains("간편비밀번호"))
    }

    @Test
    fun aPatternLockAndASecureKeyboardAreDetected() {
        val pattern = screen("com.android.systemui", node("패턴을 그려주세요", y = 300), node("취소", y = 2200, clickable = true))
        assertEquals(AuthGate.Kind.PATTERN, AuthGate.detect(pattern))
        val secure = screen("com.example.bank", node("보안 키보드로 입력하세요", y = 400), node("확인", y = 2200, clickable = true))
        assertEquals(AuthGate.Kind.SECURE_KEYBOARD, AuthGate.detect(secure))
    }

    @Test
    fun anotherWayPastTheAuthSheetIsNamedWhenOffered() {
        val sheet = screen(
            "com.android.systemui",
            node("지문 인식", y = 500),
            node("다른 방법", y = 900, clickable = true),
        )
        val alt = AuthGate.alternative(sheet)
        assertNotNull(alt)
        assertEquals("다른 방법", alt!!.label)
        assertTrue(AuthGate.note(AuthGate.Kind.BIOMETRIC, alt).contains("other way"))
        assertTrue(AuthGate.resumeNote().contains("Continue"))
    }

    // ---- installer gate ---------------------------------------------------------------------

    @Test
    fun aPlayProtectBlockNamesInstallWithOptions() {
        val blocked = screen(
            "com.android.packageinstaller",
            node("이 앱을 설치할 수 없습니다", y = 500),
            node("무시하고 설치", y = 800, clickable = true),
            node("확인", y = 900, clickable = true),
        )
        assertEquals(InstallerGate.Kind.BLOCKED, InstallerGate.detect(blocked))
        val note = InstallerGate.note(InstallerGate.Kind.BLOCKED)
        assertTrue(note, note.contains("Install with Options"))

        val play = screen("com.android.vending", node("Play 프로텍트", y = 300), node("이 앱을 설치할 수 없습니다", y = 500))
        assertEquals(InstallerGate.Kind.BLOCKED, InstallerGate.detect(play))
    }

    @Test
    fun anOrdinaryInstallerConfirmAndAnAppScreenAreToldApart() {
        val confirm = screen("com.android.packageinstaller", node("설치", y = 800, clickable = true), node("취소", y = 900, clickable = true))
        assertEquals(InstallerGate.Kind.INSTALLER, InstallerGate.detect(confirm))
        val app = screen("com.kakao.talk", node("설치", y = 800, clickable = true))
        assertNull(InstallerGate.detect(app))
    }

    // ---- brain advisor ----------------------------------------------------------------------

    private val a = screen("com.app", node("A 화면", y = 100), node("다음", y = 2200, clickable = true))
    private val b = screen("com.app", node("B 화면", y = 100), node("뒤로", y = 2200, clickable = true))
    private val c = screen("com.app", node("C 화면", y = 100), node("저장", y = 2200, clickable = true))

    @Test
    fun theThirdVisitToTheSameScreenIsCalledALoop() {
        val brain = BrainAdvisor()
        brain.screenSeen(0, a)
        // A visit is counted when the run arrives at a different screen; rereading the same screen is not a loop.
        val same = brain.onStep(1, "screenshot", "OK", a, a)
        assertTrue(same.toString(), same.none { it.contains("LOOP CHECK") })
        // a → b → a: 2nd arrival at a, no note yet (b's first arrival).
        assertTrue(brain.onStep(2, "tap", "OK", a, b).none { it.contains("LOOP CHECK") })
        val n1 = brain.onStep(3, "tap", "OK", b, a)
        assertTrue(n1.toString(), n1.none { it.contains("LOOP CHECK") })
        // a → b → a again: 3rd arrival at a → the loop note is sent.
        assertTrue(brain.onStep(4, "tap", "OK", a, b).none { it.contains("LOOP CHECK") })
        val n2 = brain.onStep(5, "tap", "OK", b, a)
        assertTrue(n2.toString(), n2.any { it.contains("LOOP CHECK") })
        // The same pattern is not sent again on the fourth visit.
        assertTrue(brain.onStep(6, "tap", "OK", a, c).none { it.contains("LOOP CHECK") })
        val n3 = brain.onStep(7, "tap", "OK", c, a)
        assertTrue(n3.toString(), n3.none { it.contains("LOOP CHECK") })
    }

    @Test
    fun bouncingBetweenTwoScreensIsCalledOut() {
        val brain = BrainAdvisor()
        brain.screenSeen(0, a)
        assertTrue(brain.onStep(1, "tap", "OK", a, b).none { it.contains("OSCILLATING") })
        assertTrue(brain.onStep(2, "tap", "OK", b, a).none { it.contains("OSCILLATING") })
        val notes = brain.onStep(3, "tap", "OK", a, b)
        assertTrue(notes.toString(), notes.any { it.contains("OSCILLATING") })
    }

    @Test
    fun aSpinnerIsCalledOutOnceAndAScrollThatDidNotMoveIsNamed() {
        val busy = TreeCompressor.compress(
            snap("com.app", node("메뉴", y = 300), node(text = null, y = 600, cls = "android.widget.ProgressBar")),
        )
        assertTrue("busy screen", busy.busy)
        val brain = BrainAdvisor()
        val first = brain.onStep(1, "tap", "OK", null, busy)
        assertTrue(first.toString(), first.any { it.contains("LOADING") })
        val again = brain.onStep(2, "tap", "OK", busy, busy)
        assertTrue(again.toString(), again.none { it.contains("LOADING") })

        val scrollMiss = brain.onStep(3, "scroll", "OK", a, a)
        assertTrue(scrollMiss.toString(), scrollMiss.any { it.contains("SCROLL DID NOT MOVE") })
        // A scroll that moved the list clears the streak.
        val moved = brain.onStep(4, "scroll", "OK", a, b)
        assertTrue(moved.toString(), moved.none { it.contains("SCROLL") })
    }

    @Test
    fun confirmedFiguresAreKeptInTheLedgerWithoutSecrets() {
        val brain = BrainAdvisor()
        val out = "# Screen\n" +
            "[3] TextView \"예수금 1,234,567원\"\n" +
            "[4] TextView \"주문가능 금액 987,000원\"\n" +
            "[5] TextView \"비밀번호 1234\"\n" +
            "[6] TextView \"오늘 날씨 3도\"\n"
        brain.onStep(1, "get_screen", out, null, c)
        val facts = brain.confirmed()
        assertTrue(facts.toString(), facts.any { it.contains("예수금 1,234,567원") })
        assertTrue(facts.toString(), facts.any { it.contains("주문가능 금액 987,000원") })
        assertTrue(facts.toString(), facts.none { it.contains("비밀번호") })
        assertTrue(facts.toString(), facts.none { it.contains("날씨") })

        val state = brain.stateNote(1)!!
        assertTrue(state, state.contains("CONFIRMED:") && state.contains("예수금 1,234,567원"))
        // Throttled: the same ledger is not sent again on the next step, nor when nothing changed.
        assertNull(brain.stateNote(2))
        assertNull(brain.stateNote(6))
        // A forced read still returns it.
        assertNotNull(brain.stateNote(6, force = true))
    }

    @Test
    fun theLatestPlanIsKeptInTheStateNote() {
        val brain = BrainAdvisor()
        brain.onPlan(
            """{"steps":[{"text":"토스 계좌 확인","status":"in_progress"},{"text":"잔액 읽기","status":"pending"},{"text":"보고","status":"done"}]}""",
        )
        val state = brain.stateNote(3)!!
        assertTrue(state, state.contains("PLAN:"))
        assertTrue(state, state.contains("[>] 토스 계좌 확인"))
        assertTrue(state, state.contains("[ ] 잔액 읽기"))
        assertTrue(state, state.contains("[x] 보고"))
    }
}
