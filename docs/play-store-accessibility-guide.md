# Google Play 접근성 심사 제출 자료 — 데이지 (Daisy, `com.phoneuse.kr`)

이 문서는 이 저장소의 빌드를 Google Play에 올릴 때 그대로 복사해 쓰는 자료입니다.
접근성 서비스(`AccessibilityService`) 정책 심사에서 보는 세 가지 — **앱 안의 명시적 고지(Prominent Disclosure)**, **매니페스트·서비스 선언**, **Play Console 선언서와 시연 영상** — 을 순서대로 채웁니다.

- 앱 이름: 데이지 (Daisy) · 패키지: `com.phoneuse.kr` · 이 문서 기준 버전: 0.0.27
- 접근성 서비스: `com.phoneuse.service.PhoneUseAccessibilityService` (`res/xml/accessibility_config.xml`, `android:isAccessibilityTool="true"`)
- 앱 내 고지 구현: `app/src/main/java/com/phoneuse/ui/accessibility/` (`AccessibilityDisclosure`, `AccessibilityConsent`, `AccessibilityDisclosureDialog`)
- 고지 동의 버전: `AccessibilityDisclosure.VERSION` (현재 1)

---

## 1. 스토어 등록정보 — 앱 설명

### 1.1 짧은 설명 (80자 이내)

**한국어**
```
말로 폰을 쓰는 보조 도구 — 손이 불편해도 앱을 쓸 수 있게 돕습니다
```

**English**
```
An assistive voice tool that works your phone for you, hands-free.
```

### 1.2 전체 설명

**한국어**
```
데이지는 말이나 글로 시킨 일을 폰이 대신 해 주는 음성 보조 도구입니다.
손 쓰기가 어렵거나 터치·입력이 불편한 분, 화면을 오래 보기 어려운 분이
폰을 조금 더 편하게 쓸 수 있도록 만들었습니다.

■ 이런 일을 합니다
· "카카오톡으로 엄마한테 도착했다고 보내줘" — 앱을 열고, 찾고, 입력하는 일을 대신 합니다.
· "이 화면에서 다음 버튼 눌러줘" — 지금 쓰고 있는 앱 그대로 이어서 조작합니다.
· "오늘 일정 알려줘" — 폰 안의 일정·알림·문자를 모아 한 번에 정리해 줍니다.
· 말로 시키기 어려울 때는 측면 버튼을 길게 눌러 입력창을 열 수 있습니다.

■ 접근성 서비스 사용 안내 (중요)
데이지는 Android 접근성 서비스를 사용합니다.
· 목적: 손을 쓰기 어려운 사용자를 위한 음성·핸즈프리 조작 보조 (이 앱의 주된 목적입니다)
· 읽는 정보: 앞에 있는 화면의 글자와 UI 요소, 그 화면이 어느 앱인지,
  화면을 눈으로 봐야 하는 일일 때의 화면 캡처
· 읽는 때: 사용자가 시킨 일을 하는 동안에만
· 보내는 곳: 사용자가 설정에서 고른 AI 모델 제공자에게만. 광고·제3자에게 판매·공유하지 않습니다.
· 하지 않는 일: 통화 녹음, 앱 삭제 방해, 시키지 않은 조작
· 멈추는 방법: 데이지의 [중단] 버튼, 또는 Android 설정 › 접근성 › 데이지 › 사용 안 함
  언제든 끌 수 있고, 끄면 화면을 읽지도 누르지도 못합니다.

접근성 서비스를 켜기 전에 앱 안에서 위 내용을 먼저 보여 드리고 동의를 받습니다.
동의하지 않아도 데이지의 다른 기능은 그대로 쓸 수 있습니다.

■ 안전과 통제
· 결제·송금처럼 되돌리기 어려운 일은 하기 전에 먼저 물어봅니다.
· 비밀번호처럼 민감한 입력은 사용자가 직접 하는 것을 권장합니다.
· 알림 내용은 폰 안에만 두고, 요약을 부탁할 때만 모델에 보냅니다.
· 대화와 기억은 언제든 앱 안에서 지울 수 있습니다.
```

**English**
```
Daisy is an assistive voice tool: say or type a task and your phone does it.
It is built for people who find it hard to use their hands, to touch or type,
or to look at a screen for long — so the phone stays usable.

WHAT IT DOES
· "Text Mom that I arrived" — it opens the app, finds the chat and types it.
· "Tap Next on this screen" — it keeps working in the app you are already in.
· "What is on today" — it gathers your calendar, notifications and messages into one answer.
· When speaking is hard, press and hold the side button to open the input.

ACCESSIBILITY SERVICE — PLEASE READ
Daisy uses Android's accessibility service.
· Purpose: voice and hands-free control for people who have difficulty using their hands.
  This is the app's main purpose.
· What it reads: the text and UI elements of the screen in front, which app the screen
  belongs to, and a screenshot only when a task needs the screen seen.
· When: only while it is doing a task you asked for.
· Where it goes: only to the AI model provider you chose in Settings. Never sold or
  shared with advertisers or other third parties.
· What it never does: record calls, stop you from uninstalling apps, or act without your request.
· How to stop: the Stop button in Daisy, or Settings › Accessibility › Daisy › Use service.
  You can turn it off at any time; with it off Daisy cannot read or tap anything.

Before the app sends you to those settings it shows this notice in the app and asks you to
agree. You can use the rest of Daisy without agreeing.

SAFETY AND CONTROL
· Before anything hard to undo — a payment or a transfer — it asks you first.
· For sensitive input we recommend typing it yourself.
· Notification text stays on the phone and goes to the model only when you ask for a summary.
· Chats and memories can be deleted in the app at any time.
```

> 길이 확인: Play의 전체 설명 한도는 4,000자입니다. 위 두 문안은 그 안에 들어갑니다.

---

## 2. Play Console 선언서 — App content › Accessibility

Play Console의 **App content → Accessibility** 선언서는 접근성 서비스를 쓰는 앱에 대해 (1) 사용 목적, (2) 사용 방식, (3) 읽는 데이터, (4) 접근성 도구 여부와 시연 영상을 묻습니다. 화면에 따라 문구가 조금씩 다르므로, 아래 답을 해당 칸에 맞춰 옮겨 쓰세요.

### 2.1 한국어 답변

**Q. 앱이 접근성 서비스(AccessibilityService API)를 사용하나요?**
```
예. 사용합니다.
```

**Q. 왜 이 권한이 필요한가요? (사용 목적)**
```
데이지는 손 쓰기가 어렵거나 터치·입력이 불편한 사용자, 그리고 말이나 핸즈프리로 폰을 쓰고 싶은 사용자를 위한 음성 보조 도구입니다.
사용자가 말이나 글로 시킨 일(문자 보내기, 일정 확인, 앱 안의 버튼 누르기 등)을 실제로 수행하려면, 화면의 구조를 읽고 터치·입력을 대신하는 접근성 서비스가 필요합니다.
사용자가 직접 폰을 만지지 않고도 같은 일을 할 수 있게 하는 것이 이 권한의 유일한 목적입니다.
```

**Q. 어떻게 사용하나요? (사용 방식)**
```
1) 사용자가 앱에서 일을 시키면, 그 일을 하는 동안에만 앞에 있는 화면의 글자와 UI 요소를 읽습니다.
2) 읽은 화면에서 눌러야 할 요소를 찾아 접근성 서비스의 제스처(터치·스와이프)로 조작하고, 필요한 입력은 사용자가 시킨 내용으로 채웁니다.
3) 화면을 눈으로 봐야 하는 일(이미지·레이아웃 판단)일 때만 화면 캡처를 사용하며, 설정에서 텍스트만 쓰도록 바꿀 수 있습니다.
4) 결제·송금 등 되돌리기 어려운 단계에서는 실행 전에 사용자에게 확인을 받습니다.
5) 사용자가 [중단]을 누르거나 Android 설정에서 서비스를 끄면 즉시 읽기·조작을 멈춥니다.
접근성 서비스를 켜기 전에 앱 안에서 명시적 고지(목적, 읽는 정보, 전송 범위, 안전·통제, 끄는 방법)를 보여 주고, "동의하고 설정으로 이동"을 눌렀을 때만 시스템 설정 화면으로 이동합니다.
```

**Q. 접근성 서비스로 어떤 데이터에 접근하나요?**
```
· 현재 화면의 텍스트와 UI 요소(버튼·입력창 등)의 구조
· 현재 화면이 속한 앱의 패키지 이름
· 화면을 시각적으로 이해해야 하는 작업에서의 화면 캡처(스크린샷)
통화 내용, 연락처 원본, 키 입력(키 필터링)은 접근성 서비스로 수집하지 않습니다.
읽은 화면 내용은 사용자가 설정에서 고른 AI 모델 제공자에게만 전송되며, 광고·제3자에게 판매·공유하지 않습니다.
```

**Q. 앱이 접근성 도구(accessibility tool)인가요?**
```
예. 매니페스트의 접근성 서비스에 android:isAccessibilityTool="true"를 선언했습니다.
앱의 주된 목적은 손을 쓰기 어려운 사용자에게 음성·핸즈프리로 폰을 쓸 수 있게 하는 보조 기능을 제공하는 것입니다.
```

**Q. (영상 요청 시) 핵심 기능을 보여 주는 시연 영상 링크**
```
[YouTube 비공개(unlisted) 링크] — 촬영은 §3 체크리스트를 따릅니다.
영상 설명란에 아래 문구를 함께 넣습니다.
"데이지의 접근성 서비스 사용 시연: 앱 내 고지 확인·동의 → 시스템 접근성 설정에서 서비스 켜기 → 음성/채팅 지시로 다른 앱 조작 → 중단 및 끄기."
```

### 2.2 English answers

**Q. Does your app use the AccessibilityService API?**
```
Yes.
```

**Q. Why does your app need this permission? (purpose)**
```
Daisy is an assistive voice tool for people who have difficulty using their hands, touching or typing, and for users who need voice or hands-free control of their phone.
To actually carry out what the user asks in words or text (sending a message, checking a schedule, tapping a button inside another app), the app must read the structure of the screen and perform the touches and typing for the user. That is the only purpose of this permission: letting a user do the same tasks without physically operating the screen.
```

**Q. How does your app use the API?**
```
1) When the user gives a task, the app reads the text and UI elements of the screen in front, only while it is doing that task.
2) It finds the element to act on and operates it through accessibility gestures (tap, swipe), filling input only with what the user asked to send.
3) A screenshot is used only when a task needs the screen seen (image or layout judgement); Settings can restrict the app to text only.
4) Before a hard-to-undo step — a payment or a transfer — it asks the user to confirm.
5) When the user taps Stop or turns the service off in Android settings, reading and acting stop immediately.
Before sending anyone to those settings the app shows an in-app prominent disclosure (purpose, data read, where it goes, safety and control, how to turn it off) and moves to the system screen only when the user taps "Agree and continue".
```

**Q. What data does your app access through the API?**
```
· Text and UI element structure (buttons, input fields) of the current screen
· The package name of the app the current screen belongs to
· A screenshot of the screen, only for tasks that need the screen understood visually
The service does not collect call audio, raw contacts, or keystrokes (no key filtering).
What it reads is sent only to the AI model provider the user selected in Settings; it is never sold or shared with advertisers or third parties.
```

**Q. Is your app an accessibility tool?**
```
Yes. The accessibility service declares android:isAccessibilityTool="true" in the manifest.
The app's main purpose is to give users who cannot comfortably operate a touchscreen a voice and hands-free way to use their phone.
```

**Q. Demo video link (if requested)**
```
[YouTube unlisted link] — filmed per the checklist in §3.
Video description: "Daisy accessibility service demo: in-app disclosure and consent → enabling the service in Android Settings → operating another app by voice/chat order → stopping the task and turning the service off."
```

---

## 3. 심사 제출용 시연 영상 촬영 체크리스트 (60초 내외)

YouTube **비공개(unlisted)** 로 올리고 링크를 제출합니다. 화면 녹화(Android 기본 화면 녹화) + 마이크로 진행을 설명하면 됩니다. 편집은 잘라내기만 하고 자막을 넣으세요.

| # | 시간 | 화면 | 보여 줄 것 / 말할 것 |
|---|------|------|----------------------|
| 1 | 0–5s | 홈 화면 → 데이지 실행 | "데이지는 손을 쓰기 어려운 사용자를 위한 음성 보조 도구입니다." 앱 이름과 아이콘이 보이게. |
| 2 | 5–12s | 나의 데이지 → '접근성' 행에서 **켜기** | 명시적 고지 다이얼로그가 뜨는 장면. 다섯 항목(목적·읽는 정보·보내는 곳·하는 일/하지 않는 일·끄는 방법)이 한 화면에서 스크롤되는 것을 천천히 보여 줍니다. |
| 3 | 12–18s | 고지 화면 | 버튼 두 개만 있는 것(사전 체크 없음)을 확인: **"동의하고 설정으로 이동"** 과 **"취소"**. "동의는 이 화면에서 직접 눌러야 합니다"라고 설명. |
| 4 | 18–25s | Android 설정 › 접근성 | 고지의 동의 버튼을 눌러 **시스템 설정으로 이동**하는 장면. 목록에서 '데이지'를 켜는 장면. (서비스 설명 문구가 보이면 좋습니다.) |
| 5 | 25–40s | 다른 앱(예: 메시지 앱) | 데이지로 돌아와 "○○에게 도착했다고 문자 보내줘" 같은 지시 → 실제로 앱이 열리고 입력·전송되는 과정. 화면에 데이지의 진행 표시가 보이게. |
| 6 | 40–48s | 진행 중 화면 | **[중단]** 을 눌러 즉시 멈추는 장면. "시키지 않은 일은 하지 않습니다" 설명. |
| 7 | 48–55s | Android 설정 › 접근성 | 데이지를 **사용 안 함**으로 끄고, 앱으로 돌아와 서비스가 꺼졌다는 표시(배너)를 보여 줍니다. |
| 8 | 55–60s | 마무리 | "언제든 설정에서 끌 수 있고, 끄면 화면을 읽지도 누르지도 못합니다. 동의하지 않아도 다른 기능은 쓸 수 있습니다." |

촬영 시 주의:
- 한 화면에 여러 계정·개인정보(실제 문자 내용, 연락처)가 나오지 않게 테스트 계정/더미 연락처를 쓰세요.
- 고지 화면은 **반드시 컷 없이** 보여 주세요(심사에서 가장 먼저 보는 장면입니다).
- 앱을 처음 설치한 상태(동의 기록 없음)에서 찍어야 고지가 뜹니다. 이미 동의했다면 앱 데이터를 지우거나 재설치하세요.
- 영상 설명란에 §2의 마지막 문구와, 앱에서 고지를 다시 찾는 경로(설정 › 폰 권한 › 접근성 사용 고지)를 적어 두세요.

### 심사자가 앱에서 직접 확인하는 경로
1. **나의 데이지(허브)** → 상태 카드의 `접근성` 행 오른쪽 **켜기** → 고지 다이얼로그
2. **설정 › 연결 › 폰 권한** → `접근성 서비스` 행의 **열기** → 고지 다이얼로그
3. **설정 › 폰 권한** 페이지 맨 아래 **접근성 사용 고지** → 고지를 다시 읽기(동의를 누르면 설정으로 이동)
4. **설정 › 폰 조작 › 플로팅 버튼** 을 켜면 나오는 안내 → **접근성 설정 열기** → 고지 다이얼로그
5. **측면 버튼 길게 누르기(보이스 시트)** 하단 배너 `접근성 서비스를 켜주세요` → **설정 열기** → 고지

어느 경로든 **고지 → 동의 → 시스템 설정** 순서를 벗어나지 않습니다. 동의는 `AccessibilityDisclosure.VERSION` 단위로 한 번 기록되고, 고지 문구가 바뀌면 다시 한 번 묻습니다.

---

## 4. 이번 세팅에서 바꾼 것 / 바꾸지 않은 것

바꾼 것
- `ui/accessibility/` 추가: 고지 문안(`AccessibilityDisclosure`), 동의 저장·게이트(`AccessibilityConsent`, `AccessibilityGate`), 다이얼로그·전체 오버레이(`AccessibilityDisclosureDialog`)
- `ui/settings/Permissions.kt`: `open(ACCESSIBILITY)`가 고지 게이트를 먼저 통과하도록 분기. 시스템 화면은 `openSystem()`으로 분리(고지의 동의 버튼만 호출).
- `ui/MainActivity.kt`: 앱 루트에 고지 호스트 1곳(`AccessibilityDisclosureHost()`).
- `ui/settings/SettingsScreen.kt`: 폰 권한 페이지에 **접근성 사용 고지** 다시 보기 행.
- `assist/PhoneUseSession.kt`: 보이스 시트의 배너도 같은 고지를 거치도록 오버레이 추가(세션 자체 창).
- `res/values/strings.xml`, `res/values-ko/strings.xml`: `accessibility_service_description`을 정책 문구(보조 목적·읽는 범위·통화 녹음 없음·언제든 해제)로 교체.
- `res/xml/accessibility_config.xml`, `AndroidManifest.xml`: 주석으로 플래그별 정책 근거 정리(동작 변경 없음).

바꾸지 않은 것
- 접근성 서비스의 동작, 플래그 조합, 패키지명, 서비스 연결(`BIND_ACCESSIBILITY_SERVICE`), `isAccessibilityTool="true"`.
- 그 밖의 권한·기능 흐름.

---

## 5. 제출 전에 함께 정리해야 할 것 (접근성 외 심사 항목)

접근성 심사만 통과해도 아래가 남아 있으면 게시가 막히거나 반려될 수 있습니다. 이번 작업 범위 밖이지만, 같은 릴리스에서 결정해야 하는 항목이라 적어 둡니다.

1. **이 빌드는 원래 "개인용 빌드"로 설계돼 있습니다.** 매니페스트에 `READ_SMS`/`SEND_SMS`/`READ_CALL_LOG`/`WRITE_CALL_LOG`/`MANAGE_EXTERNAL_STORAGE`/`QUERY_ALL_PACKAGES`/`USE_EXACT_ALARM`/`SYSTEM_ALERT_WINDOW` 등이 전부 선언돼 있습니다. Play 배포용 빌드에서는 (a) 실제 기능에 필요한 것만 남기고, (b) SMS·통화기록·전체 파일 접근은 Play의 별도 승인 양식(민감 권한)과 근거 자료가 필요합니다. 승인 없이 그대로 올리면 반려됩니다.
2. **`isAccessibilityTool="true"`는 "주된 목적이 접근성 보조"라는 선언입니다.** 스토어 설명, 시연 영상, 첫 실행 화면이 모두 같은 그림(음성·핸즈프리 보조 도구)이어야 합니다. "폰 자동화/원격 제어"로 읽히는 문구는 빼는 편이 안전합니다.
3. **자동화 범위 문구 주의.** 접근성 서비스로 다른 앱을 조작하는 것 자체는 보조 목적이면 허용되지만, "대신 클릭해 주는 매크로", "자동 응모/자동 구매" 같은 용도로 설명되면 정책 위반으로 판단됩니다.
4. **통화 녹음·광고 SDK 없음**을 유지하세요(현재 코드 기준 없음). 고지 문구와 실제 동작이 어긋나면 그것 자체가 문제가 됩니다.
5. **개인정보 처리방침 URL**이 필요합니다(Play 필수). 고지에 적은 "모델 제공자에게만 전송"이 이 문서와 일치해야 합니다.
6. **데이터 보안(Data safety) 양식**: 접근성으로 읽은 화면 텍스트가 모델 제공자에게 전송되므로 "앱 기능" 목적으로 전송됨을 신고해야 합니다.
