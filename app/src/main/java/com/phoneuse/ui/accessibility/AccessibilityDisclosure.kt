package com.phoneuse.ui.accessibility

import com.phoneuse.i18n.tr

/**
 * Google Play's prominent disclosure for the accessibility service, as text the app shows itself.
 *
 * The policy asks an app that sends the user to turn on its accessibility service to say, in the app and before
 * the trip to the settings screen: why it is an assistive tool, what it reads, where that goes, what it will not
 * do, and how to stop it — and to get an explicit answer. Everything here is plain JVM text, so it is unit
 * tested, and both languages sit side by side in [tr] as they do everywhere else in the app.
 */
object AccessibilityDisclosure {
    /**
     * The version of the text the user agreed to. Bump it when what is being agreed to changes — the purpose, the
     * data read, or where it goes. A clearer sentence for the same agreement does not need a second answer.
     */
    const val VERSION = 1

    /** The policy's five points. Every one of them must be on screen before the agree button works. */
    enum class Item { PURPOSE, DATA, SCOPE, CONTROL, STOP }

    data class Section(val item: Item, val title: String, val body: String)

    fun title(): String = tr("Before you turn on accessibility", "접근성 서비스를 켜기 전에")

    fun intro(): String = tr(
        "Daisy uses Android's accessibility service to help you use the phone when touching or reading the screen " +
            "is hard, and to take a task by voice when your hands are busy. Please read what it is for, what it " +
            "reads, and how to stop it. If you agree, we'll take you to the Android settings screen.",
        "데이지는 화면 터치나 읽기가 어려운 상황에서도 폰을 쓸 수 있게 돕고, 두 손이 바쁠 때 말로 일을 맡기기 " +
            "위해 Android 접근성 서비스를 씁니다. 무엇에 쓰고, 무엇을 읽고, 어떻게 멈추는지 먼저 봐 주세요. " +
            "동의하시면 Android 설정 화면으로 이동합니다.",
    )

    fun sections(): List<Section> = listOf(
        Section(
            Item.PURPOSE,
            tr("A hands-free assistive tool for voice use", "화면 터치·읽기가 어려울 때 쓰는 음성 보조 도구"),
            tr(
                "A voice and hands-free assistive tool for people who find it hard to use their hands, whose eyes " +
                    "make touching and reading the screen difficult, or who cannot reach the screen at that moment — " +
                    "driving, cooking, or lying down with the phone out of reach. It does the taps and typing you " +
                    "ask for, so apps can be used without touching the screen. That is this app's main purpose: it " +
                    "is not a remote-control or advertising tool.",
                "손 쓰기가 어려운 분, 눈이 불편해 화면을 읽고 만지기 힘든 분, 그리고 그 순간 화면에 손이 닿지 않는 " +
                    "분(운전 중, 요리 중, 누워서 폰이 손 닿지 않는 곳에 있을 때)을 위한 음성·핸즈프리 보조 도구예요. " +
                    "시키신 일의 터치와 입력을 대신 해서, 화면을 직접 만지지 않고도 앱을 쓸 수 있게 도와요. " +
                    "이것이 이 앱의 주된 목적이고, 원격 제어나 광고를 위한 도구가 아니에요.",
            ),
        ),
        Section(
            Item.DATA,
            tr("What it reads", "읽는 정보"),
            tr(
                "The text and UI elements on the screen in front, which app that screen belongs to, and — only when a " +
                    "task needs the screen seen — a screenshot of it. It reads only while it is doing something you " +
                    "asked for. It does not record calls.",
                "지금 앞에 있는 화면의 글자와 버튼 같은 UI 요소, 그 화면이 어느 앱의 것인지, 그리고 화면을 눈으로 " +
                    "봐야 알 수 있는 일일 때는 화면 캡처(스크린샷)를 읽어요. 읽는 때는 시키신 일을 하는 동안뿐이고, " +
                    "통화 내용을 녹음하지 않아요.",
            ),
        ),
        Section(
            Item.SCOPE,
            tr("Where it is used and where it goes", "쓰는 곳과 보내는 곳"),
            tr(
                "What it reads is used only to do what you asked. It goes only to the AI model provider you picked in " +
                    "Settings, and is never sold or shared with advertisers or other third parties.",
                "읽은 내용은 시키신 일을 하는 데만 써요. 사용자가 설정에서 고른 AI 모델 제공자에게만 보내고, " +
                    "광고나 다른 제3자에게 팔거나 넘기지 않아요.",
            ),
        ),
        Section(
            Item.CONTROL,
            tr("What it does, and what it never does", "하는 일과 하지 않는 일"),
            tr(
                "It does only what you ask. Before anything hard to undo — a payment or a transfer — it asks you first. " +
                    "It never stops you from uninstalling apps, and the Stop button ends a task at once.",
                "시키신 일만 해요. 결제·송금처럼 되돌리기 어려운 일은 하기 전에 먼저 물어봐요. 앱 삭제를 막지 않고, " +
                    "[중단] 버튼을 누르면 하던 일이 바로 멈춰요.",
            ),
        ),
        Section(
            Item.STOP,
            tr("How to stop it, any time", "언제든 멈추는 방법"),
            tr(
                "Turn off Settings › Accessibility › Daisy › Use service and Daisy can no longer read the screen or tap. " +
                    "This notice can be read again in Settings › Phone permissions › About accessibility.",
                "Android 설정 › 접근성 › 데이지 › 사용 안 함을 끄면, 데이지는 화면을 읽지도 누르지도 못해요. " +
                    "말로 시키는 일도, 핸즈프리 조작도 그때 바로 멈춰요. 이 고지는 설정 › 폰 권한 › 접근성 사용 " +
                    "고지에서 다시 볼 수 있어요.",
            ),
        ),
    )

    /** The points the policy requires; [sections] covers them in this order. */
    fun requiredItems(): List<Item> = Item.entries

    /** Required points with no text (a blank body would leave the disclosure incomplete). */
    fun missingItems(): List<Item> {
        val written = sections().filter { it.title.isNotBlank() && it.body.isNotBlank() }.mapTo(HashSet()) { it.item }
        return requiredItems().filterNot { it in written }
    }

    fun isComplete(): Boolean = missingItems().isEmpty()

    fun footer(): String = tr(
        "You can keep using the rest of Daisy without agreeing. Agreeing covers this notice, and the service can be " +
            "turned off in the settings screen at any time.",
        "동의하지 않아도 데이지의 다른 기능은 그대로 쓸 수 있어요. 동의는 이 고지에 대한 것이고, 설정 화면에서 언제든 끌 수 있어요.",
    )

    fun agreeLabel(): String = tr("Agree and continue", "동의하고 설정으로 이동")

    fun cancelLabel(): String = tr("Cancel", "취소")

    fun reviewTitle(): String = tr("About accessibility use", "접근성 사용 고지")
}
