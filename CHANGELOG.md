# Changelog

All notable changes to OpenPhoneUse are listed here, newest first. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The Android package id is `com.phoneuse`.

## [Unreleased]

## [0.1.02] - 2026-12-30

**데이지 두뇌 v0.1.02 — 자체 판단·실행 루프를 업그레이드했어요: 약관 동의 시트(필수만 체크), 지문·간편비밀번호·패턴·보안키보드 인증 화면 일시정지, 설치기/Play Protect 차단 안내, 비활성 버튼 연타 차단, 루프·왕복 스크롤·로딩 감지, 확인한 숫자·계획 원장, 그리고 광고 닫기·스크롤·화면 전환 고속화.**

- **약관/동의 시트 자동 처리 (`ConsentSheet`).** `[필수]`는 체크, `[선택]`·마케팅은 체크하지 않고(전체 동의로 선택까지 켜졌으면 해제), 하단 `동의하고 계속` 버튼은 필수만 모두 체크돼 활성일 때 한 번만 누릅니다. 비활성 버튼은 누르지 않고 왜 안 되는지 안내하며, 결제·주문·송금·삭제·해지 화면은 절대 건드리지 않습니다. 모델 호출 전에 `ToolExecutor`가 직접 처리하고, 모델에게는 체크박스별 상태 노트를 줍니다.
- **인증 화면 감지 (`AuthGate`).** 지문·얼굴·간편비밀번호 키패드·패턴·보안 키보드는 사용자 몫으로 즉시 인식해 헛클릭 없이 `hand_to_user`로 멈추고, 인증이 끝나면 같은 단계부터 이어갑니다. 삼성 패스 자동완성 칩은 생체인증으로 오인하지 않습니다.
- **설치기 차단 안내 (`InstallerGate`).** Play Protect·패키지 설치기가 앱 설치를 막으면 `무시하고 설치`를 반복하지 않고 `Install with Options`(Shizuku) 안내로 멈춥니다.
- **두 번째 두뇌 (`BrainAdvisor`).** 같은 화면 3회 이상(LOOP CHECK), 두 화면 왕복(OSCILLATING), 안 움직이는 스크롤(SCROLL DID NOT MOVE), 로딩 중 화면(LOADING)을 감지해 한 번씩 조언하고, `update_plan` 체크리스트와 화면에서 확인한 숫자(잔액·예수금·주문가능 금액 등)를 `TASK STATE` 원장으로 4스텝마다 보여 줍니다.
- **비활성 버튼 탭 거부 (`ToolExecutor`).** `enabled=false`인 버튼은 누르지 않고 무엇을 먼저 채워야 하는지 알려 줍니다.
- **고속 패스.** 광고·팝업·동의·로컬 스텝 클릭 뒤에는 전체 settle 대신 quick settle로 화면 변화를 바로 읽습니다(`MAX_CLEARS` 8). 스크롤 스와이프 85~120 ms(64~76%), 스캔 80~110 ms, 스크롤 settle 42/28 ms·360/190 ms 캡, 탭 settle 240/90/760 ms, 앱/링크 전환 settle 720/1500 ms·첫 샘플 620 ms, 창 대기 상한 1000 ms·14 ms 폴링. 스크롤 중 정지 판정은 한 번 더 확인한 뒤 내립니다.
- **프롬프트 (`AgentPrompt.BRAIN_RULES`).** 위 런타임 노트(약관·인증·설치기·비활성·루프·원장)를 따르는 고정 규칙 블록을 추가했습니다(프롬프트 캐시 유지).
- **어디서든 추론 선택 (`ModelProviders.effortCap`·`ChatCompletionsClient`·`MainActivity`).** 모든 공급자·모델(OpenAI ChatGPT/API 키, Claude, Grok, Gemini, 호환 서버, OpenCheap 753개 포함)에서 여섯 단계(끄기·낮음·보통·높음·매우 높음·최대)를 고를 수 있게 했습니다 — 공급자별 상한(`high`)과 서버별 화이트리스트 매핑(`max→xhigh`, `light→low`)을 없앴고, 채팅 상단 알약·Settings 모델 선택·마이 탭 모델 카드 어느 경로로 모델 시트를 열어도 맨 위에 추론 강도 줄이 나옵니다. 서버가 해당 단계를 400으로 거절하면 `max→xhigh→high→medium→low`로 조용히 한 단계씩 내려 재시도하고, 끝내 거절하면 그 모델에서 추론 파라미터만 뺍니다.
- **모델 성능 최대 뽑기 (`ChatCompletionsClient`·`ClaudeClient`·`AccessibilityDeviceController`).** OpenAI 호환 요청에 추론 강도에 따라 8k~32k 출력 토큰 한도(`max_tokens`)와 `parallel_tool_calls: true`를 보내고, 400이 나면 `max_completion_tokens`로 필드 교체 → 한도 절반 하향 → 필드 제외 순으로 자동 재시도합니다. Claude는 `output_config.effort` 단계 하향과 `max_tokens` 64k(거절 시 절반 하향)로 늘렸습니다. 단계별 화면 캡처는 1440 px · 품질 76(기존 1280 · 70)으로 한국어 라벨 판독을 높였고, 모델 클라이언트에는 강제 `temperature`가 없습니다(유지).
- 단위 테스트: `V102EffortTest`, `V102EffortUiTest` 추가.

## [0.1.01] - 2026-12-30

**오픈칩(OpenCheap)에서 연결가능한 모델을 다 연결했어요 — `/v1/models`가 알려주는 753개 모델이 전부 목록·검색·선택되고, 실측 통과 모델 9개가 모델 선택 화면 맨 위 추천으로 서요. 설정에서 API 프리셋을 바꾸면 그 서버의 키가 자동으로 따라 바뀝니다.**

- **OpenCheap 전체 모델 (`CompatibleEndpoints`·`ModelProviders`·`ModelSheet`).** `https://api.opencheap.si/v1/models`가 2026-12-30 기준 **753개** 모델을 돌려주고, `gpt-6.1-terra` 같은 맨 id로 `POST /v1/chat/completions`가 바로 응답합니다(HTTP 200 "OK", `$0.14/$0.70` per 1M, 툴콜·비전 통과). OpenCheap 서버는 채팅 모델 필터를 거치지 않고 서버가 주는 753개를 전부 보여 주며, 모델 선택 화면은 실측 통과 추천 9개(`gpt-6.1-terra`, `gpt-6.3-astra`, `gpt-6.2-sol`, `claude-sonnet-5.6`, `claude-opus-5.6`, `claude-haiku-5.5`, `gemini-3.8-flash`, `gemini-4-argon`, `deepseek-v4.1-flash`)를 맨 위에 고정하고 나머지는 검색으로 닿아요. 기본 모델은 `opencheap/gpt-6.1-terra`에서 서버가 실제로 내주는 맨 id `gpt-6.1-terra`로 옮겼고, 저장된 옛 id는 1회 이전(`model_v101`)해요.
- **프리셋을 바꾸면 키도 자동으로 (`SettingsStore`·`SettingsScreen`).** OpenAI 호환 API 프리셋(`OpenCheap`, `KuaiAPI Mix`, `APIMaster`, `UnoRouter`, `OpenLux`, `Venice` …)을 바꾸면 그 서버에 맞는 키가 입력칸과 저장값에 함께 바뀌어요. 서버별 키 슬롯(`compat_slot_<host>`)이 쓰던 키를 기억하고, personal 빌드의 `opencheap.apiKey`·`kuaimix.apiKey`·`apimaster.apiKey`·`unorouter.apiKey`·`openlux.apiKey`·`venice.apiKey`를 먼저 채워요. 주소만 바꿨을 때 예전 서버의 키가 새 서버로 나가지 않아요.
- **personal 빌드 1순위 OpenCheap (`TerraSeed`).** 개인 빌드의 키 이전 순서를 `OpenCheap → KuaiAPI Mix → APIMaster`로 정리했어요(v0.1.00 개인 빌드 패치를 코드에 반영).
- 단위 테스트: `V101OpenCheapTest` 추가, `JoyParityTest`·버전 핀(`V086`~`V097`, `ShizukuShellTest`) 갱신.

## [0.1.00]

- 라이브 커서, 탭 링, 작업 캡션, 확인 배너, 마이크 5밴드 표시와 종료 알약을 추가했습니다.
- OpenAI Realtime과 Gemini Live는 텍스트 출력만 요청합니다. 음성 재생, 자동 인사, 통화 중 Gemini TTS·Supertonic·시스템 TTS 대답을 비활성화했습니다. 수동 읽어주기는 유지합니다.
- 화면 미러의 JPEG 캐시와 중복 전송 방지를 적용했습니다. 최종 발화 전에는 명령을 실행하지 않습니다.
- 기본 연결은 APIMaster gpt-6.1-terra (Chat Completions)입니다. 개인 빌드는 APIMaster → KuaiAPI Mix → OpenCheap 순서로 빌드 소유 키만 이전합니다. OpenCheap은 `opencheap/gpt-6.1-terra`만 제공합니다. UnoRouter에서는 Terra를 제외했습니다.

## [0.0.99]

- 빠른 설정 타일, 원탭 위젯, 채팅 홈에서 데이지 라이브를 시작하고 종료할 수 있습니다. OpenAI Realtime 또는 Gemini Live 연결이 필요합니다.
- 설정 › 폰 조작에서 10분, 30분, 60분(기본)을 선택합니다. 드래그 가능한 HUD에서 남은 시간 확인, 음소거, 말 끊기, 종료가 가능합니다.
- 라이브 통화에 한해 화면 직접 조작과 터치 강조를 지원합니다. 일반 작업의 백그라운드 정책은 유지됩니다.

- **백그라운드 음성 명령 (0.0.98)** 호출어와 함께 말하거나 호출 후 7초 안에 명령을 말하세요. 설정에서 바로 실행을 끄면 기존 플로팅 입력창을 사용합니다. 호출어 알림에서 끄기를 누르면 듣기가 중지됩니다.
- **Venice 프리셋 추가 (`CompatibleEndpoints`·`ModelProviders`).** 설정 › OpenAI 호환 API의 서버 프리셋에 `Venice`(`https://api.venice.ai/api/v1/`)를 넣었어요. 기본 모델(1순위)은 `deepseek-v4-1-flash-1214-unrestricted`(비전·툴콜 지원), 상위 추천(2순위)은 `obliteratus-kimi-k3-1-pro`이고, 그 아래 모델 칩은 `glm-5-3-flash-uncensored`, `abliteration-abliterated-model-large-v2`예요. API 키는 사용자가 설정에서 직접 넣으며(추후 개인 빌드 `venice.apiKey` 주입 가능), 기본 서버·모델(`UnoRouter` · `gpt-6.2-sol` · 추론 `high`)과 기존 설치의 설정은 그대로예요. Venice는 전사 모델이 없어 음성 인식은 폰 자체 인식기를 써요. Venice로 요청할 때는 `venice_parameters.include_venice_system_prompt: false`(매 요청 약 1,500토큰 기본 시스템 프롬프트 끄기)와 `max_tokens: 16384`(추론 토큰 포함)를 함께 보내고, 다른 서버에는 붙이지 않아요. 단위 테스트: `VenicePresetTest`.

## [0.0.97] - 2026-12-27

**데이지가 시키면 군소리 없이 끝까지 해요 — 합법적인 작업은 과잉 거절·확인창 없이 바로 실행하게 프롬프트와 게이트를 전면 정비하고, 로그인 화면은 저장된 삼성 패스·자동완성·금고로 되묻지 않고 바로 로그인해요. 기본 모델은 `gpt-6.2-sol` · 추론 `high`, 시주쿠/가상화면이 끊기면 자동 복구 후 안 되면 메인 화면으로 넘어가고, 인증번호(OTP)는 알림에서 읽어 입력칸에 바로 넣어요(숫자는 대화에 남기지 않음).**

- **과잉 거절·확인 게이트 제거 (`AgentPrompt`·`CallBrain`·`LoginWall`·`OwnerProfile`·`SettingsStore`).** 모든 모드(채팅·폰 조작·가상화면·음성 통화)의 프롬프트 맨 앞에 `The rule above the rest (v0.0.97)` 규칙을 넣었어요 — 사용자의 합법적인 요청은 "그건 못 해요·위험할 수 있어요·확인할게요" 없이 즉시 끝까지 하고, 명백히 불법이거나 남을 해치는 요청만 한 줄로 거절하고 합법 대안을 제시하며, 정말 막힌 단계는 이유 한 줄 + 지금 되는 대체 경로로 잇습니다. 실제 화면·도구 결과 없이 완료라고 하지 않는 규칙은 그대로. `OwnerProfile`의 "덮어쓰기 전에 확인"·"금액 바뀌면 확인할 때까지 멈춤"·"영구 삭제 금지"·"모르는 apk는 무조건 hand_to_user" 같은 과잉 조심 문구도 합법 요청은 바로 진행하도록 다듬었어요. 앱 내부 확인·AI 검사 게이트(`confirm_send`·`risk_judge`·`jev_assist`·`plan_paused_until`)는 기본 OFF를 유지하고, v0.0.77 마이그레이션을 이미 지난 기기에도 한 번 더 OFF로 맞추는 1회 마이그레이션(`gates_open_v97`)을 추가했어요.
- **로그인은 저장된 것으로 바로 (`AgentPrompt`·`LoginWall.note/stuckNote`·`VaultModule`).** 로그인 화면에서 "로그인해 주세요"로 멈추거나 "로그인할까요?"라고 묻지 않고, ① 아이디/이메일 칸을 먼저 눌러 삼성 패스(삼성 패스로 로그인) · 저장된 자동완성 제안이 뜨면 되묻지 않고 그 항목을 눌러 아이디·비밀번호를 채우고 로그인, ② 제안이 없으면 `vault_list` → `vault_fill`, ③ 이미 로그인된 세션은 그대로 이어서 사용, ④ OS가 직접 띄우는 삼성 패스 지문/얼굴/PIN 확인창만 사용자에게 한 줄로 부탁하고 인증 후 계속, ⑤ 정말 아무것도 없을 때만 `vault_ask`/한 번의 짧은 질문 — 순서를 모든 프롬프트와 로그인 안내에 명시했어요. `LoginWall`의 생체인증 감지는 "삼성 패스로 로그인/자동완성" 제안을 생체인증으로 오인하지 않도록 고쳤고, `vault_list`/`vault_ask` 설명도 저장된 로그인으로 바로 진행하도록 다듬었어요.
- **기본 API를 UnoRouter로 전환 (`CompatibleEndpoints`·`UnoRouterSeed`·`ModelProviders`·`SettingsStore`·`AppGraph`).** 2026-12-27 사용자 지시(“UnoRouter 결제·실측 검증 통과 → 데이지 기본 API도 UnoRouter로 전환해 줘”)로 기본 서버를 `https://api.unorouter.com/v1` · `gpt-6.2-sol`/`gpt-6-luna` · 추론 `high`로 바꿨어요. 개인 빌드의 키는 `assets/personal.properties`의 `unorouter.apiKey`로만 들어가고(공개 빌드·레포에는 키 없음), 기존 APIMaster·OpenLux·CheaperInference 설치도 1회 마이그레이션(`unorouter_seeded_v97`)으로 UnoRouter로 옮겨요(그 뒤 사용자가 고른 서버·모델·키는 유지). `APIMaster`·`KuaiAPI`는 설정에서 다시 고를 수 있는 프리셋으로 남겼고, APIMaster 전용 헤더는 쓰지 않아요(호스트별 조건 없이 나가는 헤더 없음).
- **기본 모델 `gpt-6.2-sol` · 추론 `high` (`CompatibleEndpoints`·`SettingsStore`).** UnoRouter의 기본 추론 단계를 `high`로 정하고 새 설치도 HIGH로 시작해요. 기존 설치도 1회 마이그레이션(`model_v97`)으로 `gpt-6.2-sol` · `high`로 전환되고, 그 뒤 사용자가 직접 바꾼 모델·추론은 유지해요.
- **시주쿠·가상화면 자동 복구 (`BackgroundDisplay.autoRecover`·`BackgroundRecovery`·`AgentRunner`·`ToolExecutor`).** 작업 시작 전과 `background_*` 도구 실패 시 시주쿠 캐시를 비우고 다시 확인해 user service를 재바인딩하고 VirtualDisplay를 한 번 다시 만든 뒤, 같은 단계를 한 번 재시도해요. 그래도 안 되면 토스트·도구 결과로 이유 한 줄 + 조치(시주쿠 실행·무선 디버깅 연결)를 바로 보여주고 평소 화면 도구로 같은 작업을 이어가도록 자동 폴백해요.
- **인증번호(OTP) 자동 읽기·입력 (`OtpModule.fill_otp`·`TreeCompressor`).** 로그인·결제·본인인증 화면에서 인증번호 입력칸을 찾아 알림에서 읽은 최신 4~8자리 코드를 `fill_otp`가 바로 입력해요(문자 도착 대기 `wait_seconds` 최대 45초). 숫자는 도구 결과·대화·앱 팁에 남기지 않고, 채워진 인증번호 칸은 화면 목록에서 `••••••`로 가려요. 알림 접근 권한이 없으면 우회하지 않고 설정 경로를 한 줄로 안내해요.
- 단위 테스트: `V097IntegrityTest`(프롬프트 규칙·로그인 흐름·게이트 재마이그레이션·모델/추론 마이그레이션·`BackgroundRecovery`·`fill_otp`·비밀번호 마스킹·버전 핀 97), `BackgroundRecoveryTest` 추가, `V086`~`V096`·`ShizukuShellTest`·`GatesV77Test`·`ApiMasterSeedTest`·`ReasoningEffortTest`·`JevSettingsTest` 버전·기본값 갱신.

## [0.0.96] - 2026-12-26

**데이지가 그림을 그리고 영상도 만들어 달라고 받을 수 있어요 — 채팅에서 "고양이 그려줘"라고 하면 `create_image`가 그림을 만들어 말풍선 안에 그림 카드로 보여 주고, 탭하면 크게 보기 + `갤러리 저장` / `공유`가 돼요. 지금 폰의 키로 무료로 동작하는 건 Pollinations Sana(키 없음 · 45초에 1장 · 최대 768px)뿐이고, 영상은 무료 경로가 없어서 그 이유를 앱이 정직하게 알려 줘요. 설정 › 그림·영상 만들기에서 모델을 고르고 실측 상태를 볼 수 있어요.**

- **그림·영상 도구 (`agent/MediaGenModule.kt` · `media/MediaGen.kt` · `media/MediaGenerator.kt`).** `create_image`(prompt, aspect_ratio)와 `create_video`(prompt, seconds, aspect_ratio)가 설정에서 고른 생성 모델을 호출해요. 기본 **이미지 모델은 무료 `pollinations-sana`** (키 없음, 네트워크당 45초에 1장, 768px 박스 안, 작은 pollinations.ai 워터마크, 실측 4.1초에 768×432 JPEG). 45초 한도에 걸리면(HTTP 402 FREE_LIMIT) 몇 초 뒤에 다시 말하라고 정확히 안내해요.
- **Gemini 이미지 모델 · APIMaster 경로도 구조적으로 연결.** Gemini 이미지 모델(Nano Banana 2 / 2 Lite / Pro / 3 · `gemini-3.1-flash-image`, `gemini-3.1-flash-lite-image`, `gemini-3-pro-image`, `gemini-nano-banana-3`)은 앱에 저장된 Gemini Live API 키를 회전하며 `:generateContent`(x-goog-api-key 헤더, responseModalities TEXT+IMAGE, imageConfig.aspectRatio)로 부르고, 실측대로 무료 등급 한도 0(HTTP 429 Free Tier limit 0)이면 그 사실을 그대로 알려 줘요. APIMaster는 `/v1/images/generations`·`/v1/videos/generations`(폴링·내려받기 포함)를 지원하고, 현재 토큰은 모든 이미지·영상 모델에 권한이 없어(HTTP 403 This token has no access) 그 이유를 반환해요. 비용이 드는 모델은 설정에서 사용자가 고를 때만 쓰고 스스로 결제하지 않아요.
- **영상은 무료 경로 없음을 정직하게.** 실측: Gemini 모델 목록에 Veo 없음(HTTP 404), `gemini-omni` 영상은 무료 등급 한도 0(HTTP 429), APIMaster 토큰은 Seedance·Veo 모두 403. `create_video`의 기본값 `auto`는 이 이유를 한두 문장으로 알려 주고, 유료 모델(Seedance 2.0 Mini $0.0378/초~, Veo 3.1 등)을 설정에서 고르면 실제로 호출해요.
- **채팅 말풍선의 그림 카드 (`cards/MediaCard` · `ui/cards/MediaCardView.kt` · `files/GeneratedMedia.kt`).** 생성물은 `files/generated`에 저장되고(FileProvider `<패키지>.attachments`에 `generated/` 경로 추가) 답장의 카드로 그림이 그대로 그려져요. 그림을 탭하면 전체 화면으로 크게 보고, 카드와 큰 화면 모두에 **`갤러리 저장`**(MediaStore `Pictures/Daisy`·`Movies/Daisy`, 권한 불필요)과 **`공유`**(FileProvider content URI) 버튼이 있어요. 카드 아래 줄에 모델·해상도·걸린 시간이 표시돼요.
- **설정 › 그림·영상 만들기 (`SettingsScreen`·`SettingsStore`).** `이미지 생성 모델`·`영상 생성 모델` 선택 다이얼로그(무료 Pollinations Sana / Gemini 유료 키 필요 / APIMaster 장당·초당 가격)와 `생성 상태` 실측 안내(무료 그림 사용 가능 · 이미지 Gemini 429 한도 0 · 영상 Veo 404/Omni 429/APIMaster 403)를 넣었어요. 설정은 `gen_image_model`·`gen_video_model`에 저장되고 기본값은 `pollinations-sana`·`auto`예요. 채팅 모델 목록(`ModelProviders`)의 비채팅 모델 필터는 그대로예요.
- 단위 테스트: `MediaGenTest`(URL·요청 본문·응답 파싱·오류 문장·MockWebServer로 키 회전·45초 한도·403 안내), `V096IntegrityTest`(도구·카드·설정·버전 핀 96) 추가, `V086`~`V095`·`ShizukuShellTest` 버전 핀 96으로 갱신.

## [0.0.95] - 2026-12-26

**답 읽기와 통화 목소리를 자연스러운 Gemini 뉴럴 음성으로 바꾸고, 목소리를 귀로 고를 수 있게 했어요 — 설정 › 화면과 음성에 `데이지 목소리`(Gemini 3.8 Flash TTS 12개 목소리 + `기기 기본 음성`)와 `목소리 미리 듣기`를 넣었어요. 고르면 한 문장을 바로 들려주고, 앱이 가진 Gemini 키가 없거나 한도가 차면 Supertonic 3 → 폰 TTS(엔진에서 가장 좋은 한국어 음성)로 이어서 말해요.**

- **자연 음성: Gemini 3.8 Flash TTS (`voice/GeminiTts.kt`).** 앱이 이미 가진 Gemini Live API 키(최대 3개 회전)로 `gemini-3.8-flash-tts`의 `:streamGenerateContent` SSE를 호출해 24 kHz·16비트·모노 PCM을 받아, 첫 조각이 오는 대로(약 0.7초) 하나의 `AudioTrack`에 흘려 넣어 말해요. 한국어는 모델이 알아서 읽고, 30개 목소리 중 12개(여성 Kore·Aoede·Zephyr·Leda·Sulafat·Vindemiatrix, 남성 Puck·Charon·Orus·Fenrir·Iapetus·Achird)를 고를 수 있어요. 한 키가 429/403으로 거절하면 다음 키로 넘어가고, 다 실패하면 그 문장은 다음 음성으로 읽어요(무음 없음). APIMaster는 이 키로 TTS 모델 권한이 없어(403) 쓰지 않았어요.
- **설정 › 화면과 음성 › `데이지 목소리`·`목소리 미리 듣기` (`SettingsScreen`·`DaisyVoicePlan`).** 목록에서 목소리를 고르면 그 자리에서 미리 듣기 한 문장을 읽고, 결과 줄(`Gemini · Kore · 4.1초 재생` / `Gemini 실패(HTTP 429) → 기기 음성으로 대신 재생 (ko-kr-x-kob-network)`)을 보여줘요. 기본값은 Kore(자연 음성)이고, `기기 기본 음성 · 오프라인`을 고르면 Gemini를 건너뛰고 폰 TTS로만 말해요.
- **답 읽기·하이브리드 통화 모두 자연 음성 (`ReadAloud`·`CallVoice`·`CallSession`).** `답 소리 내어 읽기`와 메시지 `소리 내어 읽기`가 Gemini 음성으로 읽고, APIMaster 하이브리드 통화도 문장마다 Gemini 음성으로 말해요(통화 화면에 `Gemini 자연 음성 · Kore` 표시). Gemini 키가 없거나 실패하면 Supertonic 3 → 폰 TTS 순서로 그대로 이어져요.
- **폰 TTS 대체 음성도 최선으로 (`AndroidVoices`).** 엔진이 가진 한국어 음성 중 품질(quality)·네트워크/뉴럴 음성(Google `ko-kr-x-…-network`)·낮은 지연 순으로 최고를 골라 `setVoice`로 적용하고, 언어를 바꿀 때마다 다시 적용해요(기본 합성 음성으로 되돌아가지 않게). 말하기 속도·음높이는 자연스러운 중립값(1.0/1.0).
- 단위 테스트: `GeminiTtsTest`(요청 본문·실제 모양의 SSE 프레임 디코딩·목소리 강제·재시도 판정), `AndroidVoicesTest`(한국어만·미설치 제외·네트워크/품질 순), `V095IntegrityTest`(배선·기본값·버전 핀 95) 추가, `V086`~`V094`·`ShizukuShellTest` 버전 핀 95로 갱신.

## [0.0.94] - 2026-12-26

**PIP `[직접 조작]`이 가상화면에 정말 닿게 고치고, 주입이 실패하면 카드 위에 바로 보이게 했어요 — v0.0.90에서 "단순화"해 옮겼던 터치 파이프라인을 Mika의 검증된 포커스-안전 방식(빠른 탭은 포커스가 가라앉은 뒤 DOWN → 45ms 누름 → UP, 95ms 누르고 있으면 그때 DOWN, 슬롭 전엔 손가락을 흔들지 않음)으로 되돌리고, 셸 서비스가 거부 이유를 돌려주고, 거부되면 탭·스와이프로 대체 주입해요. 그리고 gpt-6-luna(빠른 화면조작 추천 모델)의 추천 추론 강도를 `낮음`으로 올렸어요.**

- **`[직접 조작]` 포커스-안전 터치 파이프라인 (`virtual/PipTouch.kt`·`overlay/PipCard.kt`).** v0.0.90의 `PipTouchTracker`는 손가락이 닿는 즉시 `ACTION_DOWN`, 떼는 즉시 `ACTION_UP`을 보내는 단순화된 버전이었어요 — v0.0.93 실기기 검증에서 카드 안 계산기 키 탭·스와이프가 모두 화면에 닿지 않았어요. 이제 Mika `VirtualScreenTouch`/`StreamTouchTracker`를 그대로 옮겨 ① 빠른 탭은 DOWN을 잠시 보류(포커스 전환 안정화 65~110ms 대기)했다가 깨끗한 DOWN → 45ms → UP으로 보내고, ② 95ms 동안 누르고 있으면 그때 DOWN(길게 누르기), ③ 터치 슬롭을 넘기 전에는 MOVE를 보내지 않고, ④ 손가락이 여러 개면 POINTER_DOWN/UP 인덱스를 그대로 전달하고, ⑤ 패킷은 채널 하나로 차례로 소비하며 MOVE는 합치고(가장 최신 위치만), ⑥ 제스처가 중단되면 가상화면에 CANCEL을 보내 눌린 상태를 풀어요. 카드가 있는 창의 포커스 변화도 추적해(WindowFocusChange) 보류한 탭이 포커스가 가라앉은 다음에 들어가게 했어요.
- **실패는 더 이상 삼키지 않아요 (`PipTouch`·`BackgroundDisplay`·`ShizukuLink`·`ShizukuShellService`).** 주입 결과를 `TouchOutcome(ok, detail)`/`TouchReply(ok, reason)`으로 받아 셸 서비스(`sendTouchEvent` → `injectError`)가 거부 이유(디스플레이 없음·포인터 인자 오류·`injectInputEvent`가 false·예외…)를 문자열로 돌려줘요. `PipTouch.stats`가 시도/성공/실패 횟수, 좌표를 환산한 화면 크기, 마지막 결과를 세고, `[직접 조작]`이 켜져 있는 동안 카드 아래 작은 줄로 바로 보여요(`터치 3회 OK · 720×1600 · UP 359,799 OK` / 실패면 빨간 글씨로 이유). 실패는 logcat(`PhoneUse`)에도 남겨요. 스트리밍 주입이 거부되면 그 탭/스와이프는 `BackgroundDisplay.tap`/`swipe`(셸 `input -d` 폴백 포함)로 대체 주입해요.
- **gpt-6-luna 추천 추론 강도 `낮음` (`ModelSheet`·`MainActivity`·`StepEffort`).** v0.0.93 실기기에서 `gpt-6-luna`를 추론 끄기로 쓸 때 계산기 키를 잘못 누르는 일이 잦았어요. 모델 목록에 `빠른 화면조작 추천 · 낮음 추천`으로 표시하고, `gpt-6-luna`를 고를 때 추론 강도가 아직 `끄기`면 `낮음`으로 올려요(사용자가 고른 다른 단계는 그대로). 그리고 추론 강도를 `낮음`으로 고른 경우엔 '간단한 단계'에서도 `none`으로 덮지 않고 `low`를 그대로 보내요(끄기·보통 이상은 예전과 같아요 — v0.0.78의 빠른 길은 유지).
- 단위 테스트: `V094IntegrityTest`(지연 DOWN·빠른 탭·슬롭 데드존·멀티터치·cancel·실패 사유 전달·대체 주입·gpt-6-luna 추천 강도·낮음 유지, 버전 핀 94) 추가, `V090` 직접 조작 기대값을 새 파이프라인에 맞게 갱신, `V086`~`V093`·`ShizukuShellTest` 핀 94, `StepEffortTest`의 `낮음` 간단 단계 기대값 갱신.

## [0.0.93] - 2026-12-26

**v0.0.91 시작 크래시의 진범을 잡았어요 — `[화면]` 미리보기(시스템 오버레이 PIP)를 켜 둔 채로 데이지를 벗어나거나 다시 열면, 창의 루트 뷰(`PipTouchRoot`)에서 `ViewTreeLifecycleOwner`를 찾지 못해 `IllegalStateException`으로 죽었어요. v0.0.92의 `CrashGuard`가 실기기에서 기록한 스택으로 바로 확인했고, 루트 뷰에 라이프사이클 오너를 세우도록 고쳤어요.**

- **진범: `SystemPip.showWindowNow`의 오버레이 루트 뷰 (`PipTouchRoot`).** v0.0.89에서 터치 raw 좌표를 기록하려고 `ComposeView`를 `PipTouchRoot`(FrameLayout)로 한 겹 쌈으면서, `ViewTreeLifecycleOwner/ViewModelStoreOwner/SavedStateRegistryOwner`는 안쪽 `ComposeView`에만 달았어요. 시스템 오버레이 창의 루트 뷰는 `PipTouchRoot`라서 Compose의 `WindowRecomposer`가 루트에서 오너를 찾지 못하고 던졌어요 — `IllegalStateException: ViewTreeLifecycleOwner not found from com.phoneuse.overlay.PipTouchRoot{...}`. 이제 `PipTouchRoot` 루트 뷰에 오너를 먼저 세우고 `ComposeView`를 붙여요(안쪽에도 그대로 유지). `[화면]` 미리보기가 켜져 있을 때 앱이 뒤로 가는 순간(홈·전환·시스템 다이얼로그)과 그 상태로 다시 켜질 때마다 반복되던 시작 크래시가 사라집니다.
- **v0.0.92의 복구 장치는 그대로.** `CrashGuard`(실기기에서 실제로 스택을 기록하고 안전 모드로 자동 복구·알림으로 스택 노출), 시작 훅 격리, NaN·비정상 크기 가드, 오버레이 실패 격리는 모든 기능이 유지돼요.
- 단위 테스트: `V093IntegrityTest`(`PipTouchRoot` 루트 뷰에 `setViewTreeLifecycleOwner/SavedStateRegistryOwner/ViewModelStoreOwner`를 세우는지·`ComposeView`를 그 안에 부는지·버전 핀 93) 추가, `V086`~`V092`·`ShizukuShellTest` 버전 핀 93으로 갱신.

## [0.0.92] - 2026-12-26

**v0.0.91 실기기에서 `[화면]` 미리보기를 켠 뒤 채팅을 보내자 데이지가 시작할 때마다 꺼지던 문제를 고치고, 앞으로는 같은 일이 생겨도 원인 스택을 앱 안에 남기고 안전 모드로 다시 열려요. 앱 데이터 초기화 없이 키·대화·기억은 그대로예요.**

- **크래시 기록 + 안전 모드 복구 (`CrashGuard`).** 앱이 열리는 첫 줄(`PhoneUseApp.onCreate`)에서 `Thread.setDefaultUncaughtExceptionHandler`를 앞에 세워, 처리되지 않은 예외가 나면 스택 전체(시간·스레드·cause 포함)를 `filesDir/crash/last_crash.txt`와 SharedPreferences(`daisy_crash_guard`)에 **동기로** 적어 둔 뒤 원래의 시스템 핸들러에 넘겨요(시스템 크래시 다이얼로그는 그대로). 다음 시작 때 기록이 남아 있으면 **안전 모드**로 켜요 — `[화면]` 미리보기 토글 `wanted=false`, 백그라운드 화면은 시작 시 자동 복구하지 않음(`on=false`, 작업에서 쓰겠다는 선호는 유지)으로 두고, 기록된 스택은 조용한 최소 우선순위 알림(`시작 오류 기록`)으로 띄워 디버거 없이도 폰에서 바로 볼 수 있어요. 키·대화·기억·설정은 건드리지 않아요.
- **시작 훅 하나하나 격리 (`PhoneUseApp`).** `AppGraph.init`·`SystemPip.init/start`·`PillHud.init`·`OverlayInk.init`·`BackgroundDisplay.initState`·`BackgroundFrameFeed.init`·`ShellAccess.init`·`TaskScreenStream.init`·`MacroStore.install`·`HttpPrewarm.warm`·`UnderstandScheduler.ensureSweep`을 각각 `runCatching`으로 감싸 미리보기 쪽 하나가 실패해도 앱이 열리지 못하는 일을 막았어요.
- **NaN·비정상 크기 가드 (`SystemPip`·`PipCard`·`WorkViewer`·`WorkspacePrefs`·`BackgroundDisplay`).** `Float.coerceIn`은 NaN을 NaN 그대로 돌려주는데, 그 값이 카드 위치 `roundToInt()`에서 `IllegalArgumentException: Cannot round NaN value`로 터지거나 `WindowManager.LayoutParams`·`ImageReader`로 들어갈 수 있었어요. ① 저장된 미니 카드 위치·폭, 드래그 이동량(`PipDragAccumulator`), 핀치 배율, 프레임 비율이 NaN·무한대면 기본값으로 떨어져요. ② `SystemPipPolicy.windowSize`는 폭·비율을 유한값 1~4096 px로 제한하고, `SystemPip`·`PhoneMiniViewer`의 카드 x·y는 유한할 때만 `roundToInt`를 통과해요. ③ `BackgroundDisplayPolicy.viewportFor`는 입력을 1~4096으로 자른 뒤 2048 px·dpi 72~1000 안에서 계산하고, `scheduleResize`/`resize`는 잘못된 크기를 거르고 리사이즈 스레드의 예외를 전부 잡아요. ④ `PipFullCard`의 리사이즈 이동량이 비유한값이면 무시해요.
- **오버레이·미리보기 실패 격리 (`SystemPip`·`OverlayLifecycleOwner`·`WorkViewer`).** `SystemPip.update`·`recompute`·`showWindow`·`applySize`·`persistPosition`과 `OverlayLifecycleOwner.resume/pause/destroy`를 `runCatching`으로 감싸, 시스템 오버레이 PIP 생성·합성·라이프사이클에서 난 오류가 앱 프로세스를 죽이지 않고 창 상태만 정리돼요.
- 단위 테스트: `V092IntegrityTest`(크래시 기록 문구·알림 요약·안전 모드 판정·가드 설치 순서·시작 훅 격리, NaN 창 크기·카드 폭·위치·이동량·뷰포트 한계, 소스 가드, 버전 핀 92) 추가, `V086`~`V091`·`ShizukuShellTest` 버전 핀 92로 갱신.

## [0.0.91] - 2026-12-25

**`SkyLive`의 실시간 양방향 음성 엔진을 `데이지`에 통합했어요 — 이제 `데이지` 하나에서 미카급 가상화면 조작과 `SkyLive`급 실시간 음성 티키타카를 같이 써요. 통화 엔진 3단(APIMaster 초고속 하이브리드 · OpenAI Realtime · Gemini Live), 끼어들기, 핸즈프리 음성 승인("응/진행해" · "취소/멈춰"), 진행 상황 브리핑, 마이크 음소거까지.**

- **3단 실시간 통화 엔진 (`LiveBackend`·`CallEngines`·`CallSession`).** v0.0.80부터 있던 OpenAI Realtime·Gemini Live에 **`APIMaster 초고속 하이브리드`**를 세 번째 엔진으로 더하고, `SkyLive`와 같은 순서로 골라요 — ① 하이브리드(추가 키 없음, 기본) ② OpenAI Realtime ③ Gemini Live. 설정 › 실시간 통화 엔진에서 직접 고르거나 `자동`으로 두면 키가 있는 첫 엔진으로 이어서 통화하고, 고른 엔진이 실패하면 다음 엔진, 다 안 되면 기존 앱 자체 음성으로 넘어가요(이유는 통화 화면에 표시).
- **APIMaster 초고속 하이브리드 (기본 엔진).** 폰(또는 설정한 서버)의 연속 음성 인식(`VoiceRecognizer`)이 듣고 → 문장이 끝나면 데이지의 에이전트 루프(`AppGraph.runner`)가 처리하고 → 답이 쓰이는 대로 **문장 단위 즉시 TTS**(`CallVoice` — Supertonic 3, 없으면 폰 기본 음성)로 말해요. 말이 끝나기 전에 끼어들면 그 순간 소리를 멈추고 새 문장을 다음 차례로 들어요(에코로 되돌아온 자기 목소리는 `HybridVoice.looksLikeEcho`로 걸러요). 마이크 음소거하면 귀를 닫고, 풀면 같은 언어로 다시 열어요.
- **OpenAI Realtime 모델 선택 (`gpt-realtime-2.1-mini` / `gpt-realtime-2.1`).** `SkyLive`와 같이 기본은 `gpt-realtime-2.1-mini`(오디오 $10/$20 · 이미지 $0.80 /1M, 끼어들기 0.3초대), 고성능 `gpt-realtime-2.1`(오디오 $32/$64 · 이미지 $5)은 설정 › OpenAI 리얼타임 모델에서 골라요. Gemini Live는 `gemini-4-live` 유지. 키는 지금처럼 Keystore에만 있고 APK·Git에는 절대 넣지 않으며 키 입력칸은 마스킹돼요.
- **통화 화면 엔진 칩 + 글로 지시하기 (`CallScreen`·`CallSession.switchEngine`·`sendText`).** 통화 화면 머리말에 지금 엔진(`APIMaster 하이브리드` / `OpenAI Realtime · gpt-realtime-2.1-mini` / `Gemini Live · gemini-4-live`)이 뜨고, 그 아래 3개 칩을 탭하면 **통화를 끊지 않고** 그 엔진으로 갈아타요(선택은 저장돼 다음 통화도 그 엔진). 하단 입력칸에 문장을 치면 말한 것과 똑같이 처리돼요(승인 답·지시·질문). 상단 📞 버튼은 `데이지와 음성 통화 (실시간)`으로 바로 실시간 통화를 열어요.
- **핸즈프리 음성 승인 (`VoiceApproval`·`VoiceConfirm`).** `SkyLive`의 승인 단어를 그대로 옮겼어요 — 확인 카드가 뜨면 통화가 질문을 읽고, 말로 `응 / 해줘 / 진행해 / 승인 / 오케이`는 승인, `아니 / 취소 / 안 돼`는 거부, `멈춰 / 그만 / 중지`는 거부하고 작업도 멈춰요. 하이브리드는 통화 루프에서, OpenAI Realtime·Gemini Live는 인식된 말(`onLiveHeard`)과 턴 라우터(`route`)에서 같은 관문(`VoiceConfirm`)을 거쳐요.
- **진행 상황 실시간 음성 브리핑 (`CallProgress`).** 백그라운드 작업의 단계 줄(`liveSteps`, `background_*` 도구도 사람이 읽는 이름으로 — `background_open_app` = `앱 열기`)을 7초에 한 번, 작업당 8번까지 짧은 문장으로 읽어요("지금 카카오톡 여는 중이야"). **입력칸에 친 글자(비밀번호·카드번호·메시지)는 절대 읽지 않고** "지금 글자 입력하는 중이야"만 말해요. 하이브리드는 답변 문장과 같은 말하기 큐로, 실시간 WebSocket 엔진은 `liveCall.tell("[진행 상황] …")`로 모델이 자기 목소리로 말해요.
- **실시간 음성 명령은 가상화면(VirtualDisplay 전용) 에이전트 루프가 처리 (`CallBrain.SPEECH_BACKGROUND`·`LiveDirect`·`CallSession.backgroundFirstNow`).** 백그라운드 화면이 켜져 있으면(선호 + 시주쿠 준비) 실시간 모델은 폰 작업을 전부 `run_phone_task`로 넘겨요 — 데이지의 VirtualDisplay 전용 `BACKGROUND-ONLY` 루프가 백그라운드에서 처리하고 **사용자 화면은 건드리지 않아요**. 모델이 직접 쓰던 화면 도구(`tap_screen`·`swipe_screen`·`type_text`·`open_app` 등)는 그 상태에서 `LiveDirect`가 거절해요(화면에 표시하는 `point_screen`·`draw_screen`·`clear_screen`과 `steer_task`·`stop_task`는 유지). 백그라운드 화면이 꺼져 있으면 예전처럼 통화 세션 안에서 한 단계씩 직접 조작해요.
- 단위 테스트: `V091IntegrityTest`(3엔진 순서·Realtime 모델 2종·음성 승인 단어·진행 브리핑/시간 간격·에코 판별·하이브리드/스위치/전송·백그라운드 가상화면 강제·통화 화면 칩/입력칸·설정·버전 핀 91) 추가, `OpenAiRealtimeTest`·`V085`~`V090`·`ShizukuShellTest`의 구현·버전 핀 91로 갱신.


## [0.0.90] - 2026-12-25

**GitHub `Mika`(0.1.73)에서 아직 안 옮긴 마지막 4가지를 데이지에 그대로 이식 — PIP 카드 안 `[직접 조작]`으로 가상화면을 바로 누르고, 가로 앱이면 가상화면이 스스로 돌고, 작업이 끝나면 배경 앱은 최근 앱 뒤로 안전하게 정돈되고, PIP 크기를 바꾸면 가상화면 해상도도 따라 바뀌어요.**

- **PIP 직접 조작 (`PipInput` — `PipCard`·`SystemPip`·`WorkViewer`·`PipTouch`·`ShizukuShellService`).** 오버레이 PIP와 인앱 미니 카드 공용 `PipFullCard`의 상시 코너 칩 줄에 **`[직접 조작]`** 칩을 넣었어요(가상화면 라이브 화면일 때만). 한 번 누르면 카드 안의 한 손가락 탭·스크롤·스와이프·두 손가락 핀치가 `PipTouchTracker`에서 Android MotionEvent(DOWN/POINTER_DOWN/MOVE/POINTER_UP/UP/CANCEL, 슬롯 0~4, 같은 downTime)로 바뀌고, 새 셸 트랜잭션 `INPUT_TOUCH`(Mika `ShellInputOps.sendTouchEvent`)가 가상화면 `displayId`로 `InputManager.injectInputEvent` 주입해요 — 캡차·비밀번호·로그인을 PIP 안에서 바로 누를 수 있어요. 조작 중에는 드래그·핀치 이동/크기와 떠 있는 조작 버튼·리사이즈 핸들을 숨겨 화면을 가리지 않고, 코너 칩은 쓰지 않아요(칩의 탭은 `isConsumed`로 걸러 가상화면에 전달하지 않아요). 칩을 다시 누르거나 카드가 사라지면 눌린 손가락을 `ACTION_CANCEL`로 풀어요. 좌표는 `PipTouchPolicy`(Mika `TouchScale`)로 카드 비율 → 가상화면 논리 픽셀(회전 시 바뀌는 크기)로 환산해요. 패킷은 단일 소비 큐로 순서대로 보내요.
- **가상화면 방향 감시 + 회전 고정 (`DisplayOrientationWatch`·`DisplayOrientation`·`freezeDisplayRotation`).** `STEAL_TOP_FOCUS_DISABLED`로 메인 화면 포커스를 지키면 일부 빌드에서 백그라운드 액티비티의 가로 회전 요청을 시스템이 무시해요. 이제 셸 서비스가 SDK 34+에서 `DisplayOrientationWatch`(숨은 `ITaskStackListener` 반사 등록 + 못 하면 가상화면이 떠 있는 동안만 500ms 폴링, 50ms 병합 스캔)를 돌려요. `syncDisplayOrientations`가 가상화면 맨 위 태스크의 앱 창(letterbox) 비율/요청 방향으로 `DisplayOrientation.rotation`을 계산해 `WindowManagerService.freezeDisplayRotation(displayId, rotation, "daisy")`(실패 시 `wm user-rotation -d <id> lock <n>`)로 **우리 가상화면만** 돌려요. 회전이 바뀌면 프레임이 가로로 올라오고 `SystemPip`이 창 비율(`lastFrameAspect`) 변화를 감지해 창 크기를 다시 맞춰요(화면 밖으로 나가지 않게 클램프). 마지막 가상화면이 해제되면 감시도 닫혀요.
- **작업 후 앱 정리 + 정착 대기 (`AppsAfterTask`·`SettleBehind`·`finishDisplay`·`kept`/`resumeKept`).** 작업이 끝나면(`AgentRunner.endRun` → `BackgroundDisplay.settleAfterTask`) 셸 서비스가 새 트랜잭션 `TRANSACTION_SETTLE_AFTER_TASK`로 가상화면에 남은 태스크마다 `AppsAfterTask.decide`로 처리해요 — 기본은 **유지**: `WindowContainerTransaction.setHidden` → `moveRootTaskToDisplay`(메인 화면) → `reorder`(맨 뒤) + `setHidden(false)`로 사용자 화면에 보이지 않게 최근 앱 뒤로 옮겨 작업이 마친 페이지 그대로 남겨 두고, 지금 소리 내는 앱(`AudioManager.ActivePlaybackConfigurations`/`dumpsys audio`의 started)·자체 페이지·비앱 페이지는 닫아요. 이동 중 보이던 태스크는 `SettleBehind`(100ms 간격, 750ms마다 다시 맨 뒤로, 2초 타임아웃)로 실제로 시야에서 사라질 때까지 기다리고, 타임아웃에도 보이면 가상화면으로 되돌려 닫아요. 남긴 태스크는 `kept`에 기억해 두었다가 다음 작업이 같은 앱을 `background_open_app`으로 열 때 `resumeKept`로 가상화면에 그대로 되살려요(사용자가 직접 최근 앱에서 꺼내 쓴 건 건드리지 않아요). `force-stop`은 쓰지 않아요. 미리보기는 작업이 끝나면 '백그라운드 화면 대기 중'으로 돌아가요.
- **PIP 크기 변경 → 실제 VirtualDisplay 리사이즈 (`resizeDisplay`·`viewportFor`·`AgentDisplay.resize`).** PIP 핸들·핀치로 크기를 바꾸면(또는 가로 전환으로 창 비율이 바뀌면) 350ms 디바운스 뒤 `BackgroundDisplay.scheduleResize`가 `BackgroundDisplayPolicy.viewportFor`(Mika `PhoneViewport`를 가로에도 맞게 확장 — 짧은 변이 320dp 이상이 되는 dpi, 긴 변 최대 2048px)로 새 ImageReader를 만들고 셸 트랜잭션 `TRANSACTION_RESIZE_DISPLAY`(`vd.resize(w,h,dpi)` + `vd.surface` 교체, 실패 시 원래 크기·surface로 롤백)로 **가상화면 자체를 리사이즈**해요. 셸이 거부하거나 오버레이 디스플레이 경로면 새 리더를 닫고 기존 화면을 그대로 두어(안전 폴백) 비트맵 확대/축소로만 동작해요.
- **작업 중 가상화면 앱 소리 자동 음소거 (`AppMuter`·`AudioMuteLedger`·`TRANSACTION_AUDIO`).** Mika의 `AppMuter`·`AudioMuteLedger`·`ShellAudioOps`를 이식했어요. `background_open_app`이 가상화면에서 앱을 띄우기 직전에 셸 서비스가 그 앱의 `appops PLAY_AUDIO` 원래 모드를 `AudioMuteLedger`(메모리 + `/data/local/tmp/daisy_audio_mute` 파일)에 적어 두고 `deny`로 음소거해요(`ignore`는 앱이 계속 재생 중으로 남아 오디오 포커스를 뺤기 때문에 `deny`). 앱이 안 열렸으면(메인 화면에서 사용 중·미설치·연결 끊김) 미리 걸어 둔 음소거를 바로 되돌려요. **작업이 끝나거나(성공·실패·중단 모두 — `AgentRunner.endRun → BackgroundDisplay.settleAfterTask`), 백그라운드 모드를 끄거나, 셸 서비스가 종료될 때 `restoreAllAudio`로 음소거 전 모드(미설정이면 `allow`)를 되돌려요.** 음소거 중에 앱이 죽어도 다음 셸 서비스 시작 시 `recoverMuted`가 파일의 기록으로 먼저 원복해요.
- **메인 화면이 꺼져도 가상화면 작업이 계속 (`ScreenOffFocus` + `wakeUpWithDisplayId` + Partial WakeLock).** Android 16+(실기기 SM-S947N은 Android 17·SDK 37)에서 메인 화면이 꺼지면 포커스 창이 없어져 접근성 컨트롤러가 모든 화면의 창 갱신을 건너뛰어요. 이제 셸 서비스가 v0.0.88의 가상화면 전용 깨우기(`wakeUpWithDisplayId` + 4초 `userActivity`, 주입·앱 실행 전 500ms 정착 대기)에 더해, 메인 화면이 꺼져 있는 동안만 120×160 임시 가상화면에 빈 포커스 전용 창(`ScreenOffFocusActivity`, 터치 불가·시큐어·최근 앱 제외, 셸만 실행 가능)을 띄워 그 포커스 창을 제공해요(메인 화면이 켜지거나 마지막 작업 화면이 해제되면 바로 닫아요). 임시 디스플레이 플래그에만 `STEAL_TOP_FOCUS_DISABLED`를 빼고, 작업 화면은 기존 그대로 포커스 격리를 유지해요. CPU는 `KeepAliveService`의 `PARTIAL_WAKE_LOCK`(작업 시작과 백그라운드 화면이 켜져 있는 동안 항상 유지·10분마다 갹신)으로 재우지 않아요.
- **웹뷰·contenteditable 직접 입력 (`MikaInputMethod`·`TextInput`·`ClipboardInput`)은 v0.0.92로 분리.** Mika의 `MikaInputMethod`는 접근성 서비스가 `android.accessibilityservice.InputMethod`(API 33+)를 상속해야 하는 구조이고 697줄 `TextInput`·412줄 `A11yInputMethodState`·`ClipboardInput`과 한 몫이에요. 데이지 `PhoneUseAccessibilityService`는 입력 메서드 서브클래스가 없는 구조라, 이번 버전은 v0.0.89의 셸 사용자 클립보드+붙여넣기 경로를 유지했고(v0.0.89 붙여넣기는 150ms 동안만 클립보드를 바꿔치우고 원래 클립보드를 150ms 뒤 복구하며, 실패 시에만 앱 직접 클립보드 폴백) 데이지 경로의 `ACTION_SET_TEXT`와 비교해 접근성 서비스 개편이 필요한 부분은 v0.0.92로 분리했어요.
- (참고) Mika 1:1 전수 대조표는 `work/daisy-v090/MIKA-DAISY-1TO1.md` — 이번 4개+추가분 외 남은 미이식은 `MainScreenWatch`, `FrameMath`/`ChangeWait`, `PipPhysics`, `startView/startShare` 계열, `sendCtrlKey`, `AudiblePlayback`(음소거 확인용) 등이에요.
- 단위 테스트: `V090IntegrityTest`(직접 조작 토글·좌표 변환·터치 스트림, 방향 감시·회전 계산, AppsAfterTask/SettleBehind, viewportFor/resizeDisplay, AppMuter/AudioMuteLedger, ScreenOffFocus·화면 꺼짐 유지·버전 핀) 추가, `V086`~`V089` 버전 핀 90으로 갱신.

## [0.0.89] - 2026-12-25

**백그라운드 화면 PIP를 미카처럼 화면 가득 채우고, 화면 어디서든 부드럽게 끌어 옮길 수 있게 고쳤어요 — 닫기는 '최소화'라서 눌러도 작업은 계속 돌아요. 설정의 "최신 버전이에요 (v0.0.84)" 표시도 고쳤어요.**

- **꽉 찬 풀화면 PIP (`SystemPip`·`WorkViewer`).** v0.0.88 PIP는 바깥 검은 여백 8dp + 상단 헤더 + `작게/보통/크게` 줄이 카드 높이의 1/3을 차지하고 `ContentScale.Fit`이라 좌우에 검은 레터박스가 남았어요. 이제 ① 바깥 여백·헤더 줄·크기 프리셋 줄을 모두 없애고 **창 비율 = 가상화면 원본 비율**(`windowSize`, 세로 720×1600 기준)에 **`ContentScale.Crop` + `fillMaxSize()`**로 모서리 둥글림(`CORNER_DP = 16dp`) 안쪽을 **앱 화면 100% 엣지-투-엣지**로 채워요. ② 상태 점·앱 이름·일시정지/중단은 화면 위에 뜨는 **반투명 작은 유리알 칩**으로만 얹고, 화면을 한 번 탭하면 보이고 3.5초 뒤 스스로 사라져요. 우상단 `⌄`(조작 버튼 보기/숨기기)·`×`(최소화) 칩은 항상 최소 크기로만 남아요. ③ 인앱 미니 카드(`PhoneMiniViewer`)의 펼친 상태도 같은 규칙(헤더·프리셋 줄 제거, 꽉 찬 화면, 떠 있는 칩)으로 정리했어요.
- **화면 어디서든 raw 좌표 드래그 (`SystemPip`).** 드래그가 상단 작은 헤더에만 붙어 있어서 본체를 끌면 아무 반응이 없었고, `dx.toInt()`로 소수점을 버려 느린 드래그가 씹혔어요. 이제 ① 본체 어디든 **한 손가락 드래그로 이동**해요 — 창이 손가락을 따라 움직이면 Compose의 로컬 좌표는 제자리라서, `PipComposeView.dispatchTouchEvent`에서 `MotionEvent.getRawX/getRawY`(화면 기준 좌표)를 먼저 적어 두고(`observeTouch`·`rawXOf`·`rawYOf`) 그 이동량을 그대로 따라가요. ② 1px 미만의 나머지는 `PipDragAccumulator`가 다음 이벤트로 이월해 느린 드래그도 1px씩 부드럽게 움직이고, 위치는 화면 밖으로 나가지 않게 `clampWindow`로 막아요. ③ 두 손가락 핀치(`calculateZoom`)·우하단 핸들 대각선 리사이즈(비율 유지)를 같은 제스처 루프에서 처리하고, 한 번 탭하면 조작 칩을 토글해요. 드래그·핀치가 끝나면 위치·크기를 저장해요.
- **×·`[화면]` 끄기는 최소화 — 작업은 그대로 (`SystemPip`·`WorkViewer`).** PIP의 `×`, 인앱 미니 카드의 `×`, 상단 `[화면]` 끄기·플로팅 버튼 `[화면]` 행은 모두 같은 `SystemPip.setWanted(false)`만 불러요. 이 스위치는 미리보기 창(과 인앱 카드)만 숨기고 **진행 중인 작업(`AppGraph.runner`)이나 백그라운드 가상화면(`BackgroundDisplay`)을 중단·해제하지 않아요** — 숨는 동안에도 프레임은 저부하 대기 품질(360px·10fps)로 계속 받아 두고, `[화면]`을 다시 켜거나 알림/플로팅 `[화면]`을 누르면 진행 중인 그 화면이 그대로 다시 떠요. 닫기 버튼 안내도 `최소화 (작업은 계속 실행돼요)`로 바꿨어요.
- **업데이트 카드 "최신 버전이에요 (v0.0.84)" 수정 (`UpdateCard`·`PersonalUpdates`).** v0.0.88 실기기에서 설정 › 정보가 `v0.0.88` 빌드인데도 "최신 버전이에요 (v0.0.84)"라고 떴어요 — 원인은 카드가 GitHub의 최신 릴리스(v0.0.84)만 보고 '최신' 문구에 **그 릴리스 버전**을 찍었기 때문이에요(자동 업데이트는 개인 빌드의 `latest.json`을 먼저 보는데 카드는 GitHub만 봤어요). 이제 ① 개인 빌드는 카드도 자동 업데이트와 같은 `personal.updateUrl`의 `latest.json`을 먼저 보고(`PersonalUpdates.outcome` — 새 버전이면 설치 안내, 같거나 낮으면 최신), 읽지 못하면 기존처럼 GitHub으로 넘어가요. ② '최신' 문구에는 상대의 버전이 아니라 **앱 자신의 현재 버전**(`v${current}`)을 찍어요.
- **보낸 뒤 입력창 글자가 되살아나던 문제 (`ChatScreen`·`FieldSend`).** 실기기 제보: "아직도 데이지 보내고 입력창 글자 안사라져". 전송 직후의 `onValueChange`로 삼성 키보드가 조합 중이던 단어를 새 입력창에 한 번 더 밀어 넣는 경우가 남아 있었어요. 이제 ① 새 필드에 포커스가 잡힌 **뒤** 60ms 뒤에 `restartInput`을 한 번 더 불러 새 연결에서 조합 상태를 끊고, ② 글자를 보낸 직후 600ms 동안은 **방금 보낸 그 글자와 똑같은 `onValueChange`가 돌아오면 버리고**(`FieldEchoGuard`), 다른 글자가 오면 바로 받아요. `key(fieldEpoch)` 필드 재생성도 그대로 유지해요.
- **엄격한 가상화면 전용 모드 — `BACKGROUND-ONLY` (`BackgroundOnly`·`ToolExecutor`·`AgentPrompt`·`AgentRunner`).** "데이지에 치는 모든 입력은 다 가상화면 작동에만 쓰이게 할거야": 가상화면이 떠 있는 작업에서는 모델이 사용자 화면(디스플레이 0) 도구(`open_app`·`tap`·`swipe`·`long_press`·`type_text`·`press_key`·`get_screen`·`screenshot`·`scroll`·`batch`·`batch_actions`·`open_uri`·`drag`·`pinch`…·`background_mode(on=false)`)를 부르면 **실행기(`ToolExecutor.execute`)가 실행 전에 거절**하고 "BACKGROUND-ONLY — `background_*` 도구만 사용해" 오류를 돌려보내요. v0.0.88 1차 시도처럼 13단계부터 사용자 화면 도구로 빠지는 이탈을 코드로 막아요. 시주쿠가 끊기거나 가상화면이 사라진 예외 상황에서도 메인 화면을 몰래 건드리지 않고 "시주쿠를 확인해 달라"고 사용자에게 말하도록 안내해요. 프롬프트(`BACKGROUND_ONLY_RULES`)도 함께 고정 문구로 넣어요.
- **닫아도 새 작업에는 다시 뜨는 PIP 정리 (`SystemPip`).** `×`·`[화면]` 끄기(최소화)는 다음 새 작업이 시작되면 `dismissed`를 풀어 자동으로 다시 뜨고, 작업 중에 닫아도 가상화면과 런은 그대로 계속 돌며 `[화면]`·플로팅 `[화면]`으로 언제든 같은 라이브 화면을 다시 열어요.
- **앱 안팎 PIP를 같은 카드 하나로 통일 (`PipCard.kt` — `PipFullCard`).** 데이지 안(인앱 미니 카드)과 홈·다른 앱 위(시스템 오버레이 PIP)가 서로 다른 레이아웃으로 그려져 앱을 오갈 때 모양이 바뀌었어요("데이지에서 보는 조작 화면이랑 홈에서 보는 화면이랑 다른데?"). 이제 둘 다 같은 `PipFullCard`를 써요 — 같은 16dp 둥근 카드·꽉 찬 `ContentScale.Crop` 화면·같은 반투명 유리알 컨트롤(탭으로 보이고 3.5초 뒤 자동 숨김)·같은 상시 코너 칩(⌄/×)·같은 우하단 대각선 리사이즈 핸들·같은 크기/비율. 오버레이의 `⌄`는 조작 버튼 토글, 인앱의 `⌄`는 작은 카드로 접기이고, 인앱의 펼친 카드는 핀치·드래그·탭을 같은 손님으로 처리해요.
- **한글 등 비-ASCII 백그라운드 입력 — 클립보드 붙여넣기 (`ShizukuShellService`·`BackgroundDisplay`).** 카톡 검색창에 이름을 넣지 못하던 "백그라운드 입력 오류": v0.0.88의 직접 주입(`KeyCharacterMap`)도 `input -d … text` 폴백도 **ASCII만** 칠 수 있어 한글이 그대로 버려졌어요. 이제 `background_text`에 비-ASCII(한글·이모지·기호)가 들어오면 ① 셸 사용자(uid 2000)가 `IClipboard`로 글자를 클립보드에 올리고(이전 클립보드 텍스트는 기억해 두었다가 150ms 뒤 복원), ② 가상화면의 포커스된 입력칸으로 **`KEYCODE_PASTE`(279)** 키를 주입해요(직접 주입 실패 시 `input -d <id> keyevent 279`, 그 다음 `keycombination 113 50` Ctrl+V 폴백). 셸 서비스 경로가 안 되면 앱이 직접 클립보드에 올리고 같은 키를 보내는 2차 경로가 있어요.
- 단위 테스트: `V089IntegrityTest`(풀화면 PIP·공용 `PipFullCard`·raw 좌표 드래그/누적기/클램프·닫기=최소화·인앱 미니 카드·업데이트 카드·BACKGROUND-ONLY·입력창 에코 가드·한글 클립보드 붙여넣기·버전 핀) 추가, `V085`·`V086`·`V087`·`V088`·`ShizukuShellTest`의 구현·버전 핀 89로 갱신.

## [0.0.88] - 2026-12-25

**GitHub `Mika`의 백그라운드 작동 구조를 다시 뜯어와 데이지 `v0.0.84` 백그라운드 화면에 이식 — 입력은 디스플레이로 직접 주입, 프레임은 밀리지 않고 예약 처리, 메인 화면이 꺼져 있으면 가상화면만 깨워 입력, 작업 시작과 동시에 백그라운드 화면이 먼저 준비. `gpt-6-luna`(#275)는 화면 비전·툴콜 실측 PASS로 빠른 화면조작 추천 모델이 됐어요.**

- **입력 직접 주입 (Mika `ShellInputOps` 이식 — `ShizukuShellService`·`ShizukuLink`·`BackgroundDisplay`).** 지금까지는 `background_tap`·`background_swipe`·`background_text`·`background_key`마다 `input -d <id> …` 프로세스를 새로 띄워 한 번에 0.5~1초가 걸렸어요. 이제 셸 서비스의 새 트랜잭션(`TRANSACTION_INPUT`)이 `MotionEvent`/`KeyEvent`에 `setDisplayId`로 가상화면 번호를 박고 `InputManager.injectInputEvent`로 곧바로 주입해요 — 탭은 DOWN/UP(비동기), 스와이프는 ~16ms 간격의 MOVE 점으로 실제 손가락처럼(최대 10초), 키는 입력 포커스를 따라가므로 가상화면 맨 위 작업의 uid로 **타깃 주입**(`injectInputEvent(event, mode, targetUid)`)을 먼저 시도하고 안 되면 비타깃 주입, ASCII 텍스트는 `KeyCharacterMap.VIRTUAL_KEYBOARD` 이벤트로 입력해요(한글 등 키맵이 못 만드는 글자는 예전 `input -d text`로 폴백). 주입이 안 되면 기존 `input -d` 명령이 그대로 폴백이에요.
- **프레임 엔진 (Mika `AgentDisplay` 이식 — `BackgroundDisplay`).** ① 간격(100ms) 안에 들어온 새 프레임을 그냥 버리던 v0.0.84~87의 `pumpVirtual`을 Mika 방식으로 바꿔, 새 프레임이 오면 `postDelayed`로 **나중에 최신 프레임을 다시 집어 처리**해요 — 움직임이 멈춘 마지막 화면이 누락되지 않아요. ② 행 패딩이 있는 `stride` 폭의 **전체 프레임 비트맵 하나를 재사용**하고(`copyStridedFrame`), 회전·축소를 한 번의 `Canvas` 그리기로 처리해(`renderUpright`) 매 프레임 전체 비트맵 2장을 새로 만들지 않아요. ③ 미리보기는 **짧은 변 기준** 360px(대기)·720px(뷰어가 보는 중), 주기는 100ms(≤10fps)·33ms(~30fps)로 뷰어가 뜨면 곧바로 그 크기로 다시 그려 올려요(`setViewerVisible` — 시스템 오버레이 PIP, 인앱 미니 카드, 태블릿 분할 뷰어가 각각 알려 줌). 정지 화면에서 PIP를 열어도 선명한 프레임이 바로 나와요.
- **메인 화면이 꺼져 있을 때 가상화면만 깨우기 (Mika `DisplayAwake`·`DisplayWake` 이식).** 가상화면이 자기 디스플레이 그룹을 가지면(신뢰 플래그 `OWN_DISPLAY_GROUP`) 메인 화면이 꺼질 때 시스템이 그 그룹도 재워 입력이 버려져요. 이제 4초마다 메인 화면(0번 디스플레이)의 `Display.state`를 직접 보고, 꺼져 있으면 `IPowerManager.wakeUpWithDisplayId`로 **우리 가상화면 그룹만** 깨운 뒤 500ms(실기기 300~450ms) 기다렸다가 입력·앱 실행을 해요. 메인 화면은 꺼진 채로 둬요.
- **작업 시작 시 백그라운드 화면이 먼저 준비 (`AgentRunner`·`BackgroundDisplay.ensureForTask`·`AgentPrompt`).** v0.0.87은 모델이 첫 단계로 `background_mode(on=true)`를 불러야 했고(그 전에 표시가 없거나 설정 스위치가 꺼져 있으면 일반 `open_app` 경로를 탔음), 이제 백그라운드 화면 선호 + Shizuku 준비 상태면 런이 시작되기 전에 `ensureForTask`가 가상화면을 직접 띄워요. 프롬프트(`BACKGROUND_HINT_FIRST`)는 "화면은 이미 준비돼 있으니 곧바로 `background_open_app`부터, `background_mode(on=true)` 단계는 필요 없다, 세 폴백 경우가 아니면 사용자 화면 도구를 먼저 쓰지 마라"로 바뀌었고, `INSTRUCTIONS`의 `open_app`·직접 경로 안내도 백그라운드 화면일 때 `background_open_app`이라고 맞췄어요.
- **`gpt-6-luna`(#275) 화면 비전 실측 PASS → 모델 목록 맨 위 '빠른 화면조작 추천'.** APIMaster #275 채널에서 계산기 스크린샷(720×1600 `image_url`) + `tap` 툴콜을 실호출: 화면 글자 `15 × 12 = 180` 정확히 읽음, `tap` 좌표 `(110,752)`·`(111,751)`(정답 `(110,752)`)로 **픽셀 단위 정확**, 비스트림 3.4~4.4초·스트림 TTFT 2.97초, 한 단계 `$0.00005` 수준(입력 `$0.028/M`·출력 `$0.141/M`). 지금까지 모델 목록은 최신 세대만 보여 주는 필터(`ModelCatalog.latest`)에 `gpt-6-luna`가 같은 `gpt` 패밀리의 구버전으로 걸려 **보이지 않았는데**, 이제 목록 맨 위에 `빠른 화면조작 추천` 배지로 남아 바로 고를 수 있어요(`FAST_SCREEN_MODELS`).
- 단위 테스트: `V088IntegrityTest`(입력 주입·폴백, 프레임 예약/재사용/대화형 갱신, 메인 화면 꺼짐 깨우기, 작업 시작 자동 준비·프롬프트, gpt-6-luna 추천·버전 핀) 추가, `V087IntegrityTest`·`V086IntegrityTest`·`ShizukuShellTest` 버전 핀 88로 갱신.

## [0.0.87] - 2026-12-25

**백그라운드 화면을 1순위 기본으로 · 폰 조작 작업은 전부 백그라운드 화면에서 실시간으로 · 호출어 알림 문구 실시간 갱신.**

- **백그라운드 가상화면을 1순위 기본 경로로 (`AgentPrompt`·`AgentRunner`).** 설정에서 백그라운드 화면이 켜져 있고(`BackgroundDisplay.preferBackground(context)`) Shizuku가 준비돼 있으면(`ShizukuLink.isReady()`), 시스템 프롬프트가 일반 앱 작업의 첫 경로로 `background_mode(on=true)` → `background_open_app`·`background_tap`·`background_long_press`·`background_swipe`·`background_text`·`background_key`·`background_screenshot` (끝나면 `finish(stay_in_app=true)`)을 지시해요(`BACKGROUND_HINT_FIRST`). "백그라운드"라고 말하지 않아도 일반 앱 작업이 백그라운드 가상화면에서 먼저 돌아요. 폴백은 세 경우뿐이에요 — ① 사용자가 "내 화면에서 / 현재 화면에서 / 직접 열어"라고 명시, ② 지금 보고 있는 화면 자체가 대상("지금 화면 봐줘"), ③ 가상화면이 실패하거나 그 앱이 VirtualDisplay에서 안 뜰 때. 백그라운드 화면이 꺼져 있거나 Shizuku가 준비되지 않았으면 기존처럼 일반 화면 도구를 써요.
- **폰 조작 작업은 전부 작업 화면 PIP/뷰어에 자동으로 (`SystemPip`·`WorkViewer`·`AgentRunner`).** 데이지가 폰 조작 툴(`background_*`뿐 아니라 `tap`·`swipe`·`type`·`open_app`·`get_screen`·`screenshot` 등)을 처음 호출하는 순간(`AgentRunner.deviceActive`)부터, 사용자가 수동으로 닫지(`userDismissed`) 않았으면 시스템 오버레이 미니 PIP·인앱 미니 카드·태블릿 작업 화면 뷰어가 **저절로** 떠요. 프레임은 백그라운드 가상화면을 쓰는 작업이면 기존처럼 `WorkFrameStore.background`(VirtualDisplay 실시간 프레임), 일반 접근성 화면 조작으로 폴백한 작업이면 `TaskScreenStream`이 찍어 `WorkFrameStore.main`에 올리는 실시간 화면 프레임을 그려서, 사용자가 보는 화면에서 데이지가 무엇을 누르고 있는지 PIP로 바로 보여요. 새 작업이 시작되면 수동 닫힘은 기존처럼 풀려요.
- **호출어 `"데이지야"` 상시 알림 문구 고착 수정 (`HotwordService`·`Notifier`).** v0.0.86 실측에서 이 갤럭시(Android 17 / OneUI)는 포그라운드 서비스 알림의 글자 갱신을 받지 않아 알림이 첫 게시 문구(`켜는 중…`)에 멈췄고, 호출어 채널은 `IMPORTANCE_MIN`이라 앱 알림 설정에 카테고리도 안 보였어요. 이제 ① 포그라운드 알림은 고정 문구(`호출어 "데이지야" 대기`·`호출어 서비스가 켜져 있어요`)로 한 번만 게시하고 ② 실시간 상태 문구(`앱 화면을 보는 동안은 쉬어요` ↔ `"데이지야"를 듣고 있어요` 등)는 새 채널 `호출어 상태`(`phoneuse_listening_status`, `IMPORTANCE_LOW`·무음·무진동)의 별도 일반 알림으로 `cancel` 후 `notify` 게시해 실제로 갱신돼요. 상태 카드를 스와이프로 지워도 다음 상태 확인에서 다시 떠요.
- 단위 테스트: `V087IntegrityTest`(프롬프트 분기·백그라운드 1순위 전달·작업 화면 자동 표시·프레임 소스·호출어 상태 알림 채널/별도 ID·버전 핀), `SystemPipPolicyTest`(작업 화면 자동 표시·수동 닫힘), 버전 핀 87로 갱신.

## [0.0.86] - 2026-12-25

**v0.0.85 실기기 검증에서 잡힌 버그 2개 수정 — 상단 `[화면]` 토글 OFF·아이콘 전환, 호출어 알림 `"켜는 중…"` 고착.**

- **상단 `[화면]`·`[음성호출]` 토글이 첫 화면 상태에 붙잡히던 버그 (`MainActivity`).** 채팅 화면은 접기·펼치기 레이아웃 사이에서 살아남도록 `remember { movableContentOf { … } }`인데, 그 안에서 `pipVisible`·`hotwordOn`·`togglePip`·`model`·`memoryIds`·`callActive` 등을 바깥 컴포지션에서 바로 읽어 **프로세스 첫 컴포지션 값에 고정**돼 있었어요. 그래서 `[화면]`을 누르면 매번 "켜기" 분기만 타서 **ON만 되고 OFF가 안 되고**, 아이콘·접근성 라벨도 바뀌지 않았어요. 이제 이 값들은 매 컴포지션마다 새로 만들어지는 `ChatPaneChrome`(`ChatPaneCall.chrome`) 파라미터로 넘어가고, `[화면]` 토글은 탭하는 순간의 `SystemPip.isVisibleNow()`로 판단해요(탭 1회 ON → 탭 2회 OFF, 라벨 `화면 미리보기` ↔ `화면 미리보기 끄기` 실시간 전환). 같은 이유로 모델 칩·통화 버튼·기억 표시도 최신 값으로 갱신돼요. `RESULT_PANE`(펼친 화면 카드) 레이아웃에도 `PhoneMiniViewer` 인앱 카드를 넣었어요.
- **호출어 `"데이지야"` 알림이 `"켜는 중…"`에서 멈추던 버그 (`HotwordService`).** 상태가 바뀔 때 `NotificationManager.notify()`만으로는 포그라운드 서비스 알림이 갱신되지 않아 알림 본문과 시각이 17:25에 멈춰 있었어요. 이제 `report()`가 **같은 id로 `startForeground()`를 다시 호출**해 알림을 즉시 바꿔요(`notify()`는 폴백). 서비스가 만들어지면 저장된 스위치를 곧바로 한 번 읽어 `sync()`하고 `startingGuard`(1.5초)가 `"켜는 중…"`에 머물지 않게 다시 확인해요. 듣기 세션을 시작하면 즉시 `"데이지야"를 듣고 있어요`로 바뀌고, 5초 안에 `onReadyForSpeech`(마이크 열림 확인)가 없으면 `음성 인식기 오류: no response`를 표시하고 엔진을 다시 만들어 재시도해요(온디바이스 → 설치된 인식기로 자동 전환). 마이크가 막혀 있으면 그 이유(`앱 화면을 보는 동안은 쉬어요`·`다른 앱이 마이크를 쓰고 있어요`·`마이크 권한이 필요해요`·`한국어로 들을 인식기가 없어요`)를 그대로 보여 줘요.
- 단위 테스트: `HotwordStatusRuleTest`(상태 줄 매핑·`"켜는 중…"`↔`"듣고 있어요"`·ready 타임아웃), `V086IntegrityTest`(movableContentOf 캡처 회귀·RESULT_PANE 미니뷰어·알림 재게시·버전 핀) 추가, `ShizukuShellTest` 버전 핀 86으로 갱신.

## [0.0.85] - 2026-12-25

**"api 마스터로 싹다 바꿔놔" · "백그라운드 화면인데 왜 데이지 앱에서만 보여?" · "화면 / 음성호출 버튼 추가" · "호출어 기본 ON, 빅스비 대신 데이지" · "병렬 웹 작업" · Joyride식 보강.**

- **기본 API를 APIMaster로 전면 전환 (`ApiMasterSeed`).** OpenLux 잔액이 `-$0.01`로 바닥나 v0.0.84 검증에서 모델 호출이 실패하던 것을 계기로, 기본 프로바이더를 **APIMaster**(`https://apimaster.ai/v1/`)로 옮겼어요. 기본 모델 `gpt-6.2-sol`, 보조/단순 호출 모델 `gpt-6-luna`, 추론 단계 `none`. 개인 빌드는 `personal.properties`의 `apimaster.apiKey`(금고 `APIMASTER_API_KEY`)를 첫 실행에 한 번만 기록하고, OpenLux·옛 CheaperInference 기본 위에 있던 폰도 한 번 옮겨요(사용자가 직접 고른 서버·키는 건드리지 않음). `openlux`/`cheaperinference`는 기본값에서 빠지고 수동 프리셋으로만 남아요. APIMaster는 음성 전사 모델이 없어 STT는 휴대폰 자체 인식기를 쓰도록 `hasNoTranscription`으로 판별해요.
- **미니 PIP를 시스템 오버레이로 승격 (`SystemPip`).** 배경 화면의 작은 화면을 `WindowManager` + `TYPE_APPLICATION_OVERLAY` 창으로 띄워 카톡·유튜브·홈 화면 등 **어느 앱 위에서도** 계속 보이고, 그 창에서 그대로 끌기·크기 조절(핸들·작게/보통/크게)·접기·닫기·일시정지/중단이 돼요. **크기는 이제 자유롭게** 조절해요 — 우하단 핸들을 가로·세로 대각선으로 끌거나 두 손가락 핀치로 소형(최소 96dp)부터 화면 폭-8dp까지 늘리고 줄이고, 마지막 크기는 영구 저장되어 다음에 열 때 그대로 복원돼요. **데이지 플로팅 버튼 메뉴에 `[화면]` 행**을 추가해 어느 앱에서든 버튼 탭 → `화면` 1탭으로 오버레이 PIP를 열고(`화면 끄기`) 다시 닫을 수 있어요. 데이지 앱 안에서는 v0.0.84의 인앱 미니 카드(폰)와 오른쪽 2분할 패널(태블릿 ≥840dp)이 같은 그림을 그려요(중복 방지). 다른 앱이 앞에 있으면 자동으로 오버레이로 넘어가요. **끄기 수정 ("데이지 앱에서는 백그라운드 화면 못끄는데?")**: 수동으로 닫으면(`SystemPip.dismissed`) 백그라운드 화면·PC 프레임이 남아 있어도 앱 안·밖 어디서든 즉시 꺼지고, 상단 `[화면]`·플로팅 `[화면]`·미니 카드 `✕`·오버레이 `✕`가 모두 같은 상태(wanted/dismissed)를 쓰는 하나의 토글이에요. `[화면]`을 다시 켜거나 새 작업이 시작되면 다시 나타나요.
- **채팅 상단 바 원탭 `[화면]` 토글.** `데이지와 통화` / `+` 옆에 모니터 아이콘 토글을 추가했어요. 누르면 배경 화면 미리보기가 바로 열리고(폰: 시스템 오버레이 PIP + 인앱 미니 카드, 태블릿: 오른쪽 패널) 다시 누르면 닫혀요. 배경 화면에 앱이 아직 없으면 `백그라운드 화면 대기 중`을 보여 줘요. '다른 앱 위에 표시' 권한이 없으면 한 번에 안내해요.
- **채팅 상단 바 원탭 `[음성호출]` 토글 + 호출어 기본 ON.** `"데이지야"` 호출어(`HotwordService`)가 이제 **기본 켜짐**이에요(사용자가 직접 끈 값은 유지). 상단 마이크 토글의 아쿠아 링·점으로 ON/OFF가 보이고, 누르면 마이크 권한 → 호출어 시작, 다시 누르면 종료. '다른 앱 위에 표시'가 없으면 알려요.
- **빅스비 대신 데이지 기본 디지털 어시스턴트.** 설정 › 폰 조작에 **`기본 디지털 어시스턴트 (빅스비 대신)`** 행을 추가해 한 번 누르면 시스템 역할 설정(`RoleManager.ROLE_ASSISTANT`)이나 음성 입력 설정이 열려요. `ACTION_ASSIST`로 불려오면 기존 `AssistLaunchActivity`가 곧바로 음성 시트(`AssistVoiceActivity`)를 열어 음성/명령 입력으로 시작해요.
- **병렬 웹 작업 (`parallel/ParallelSessionManager`·`ParallelWeb`).** mini-aside의 `SessionManager` 구조를 데이지 웹 에이전트에 그대로 옮겼어요 — **동시 실행 기본 5 · 최대 8**, 열린 세션 최대 **12**, `onTrimMemory` OOM 가드(`TRIM_LOW` 1개·`TRIM_CRITICAL` 전부, 완료된 배경 세션만), 백그라운드 완료 시 Attention 배너. 각 세션은 자기 대화에서 `web_search`/`web_read`만으로 웹 조사를 하고, 끝나면 그 대화에 답변을 저장해요. 화면을 조작하지 않아 폰 작업·통화와 동시에 돌 수 있어요. 채팅에서 작업 중 입력창의 **`병렬 웹`** 칩으로 시작하고, 진행 중인 세션은 배너에서 제목·단계·중지를 볼 수 있어요.
- **Joyride 참고 보강.** ① **빠른 설정 타일 `SessionTileService`** 한 번으로 데이지 음성 세션 시작/중지 + 설정의 `빠른 설정에 추가` 버튼(`requestAddTileService`). ② **홈 화면 한 번 부르기 위젯 `OneTapWidget`**(탭하면 음성 세션 시작, 세션 중이면 중지) + `홈 화면에 위젯 추가` 버튼(`requestPinAppWidget`). ③ 통화 중 **마이크 음소거/해제**는 화면 공유·작업을 유지한 채 마이크만 꺼요(기존 `CallSession.toggleMute` + HUD·통화 알약). ④ Android 14+ 화면 공유 동의를 **`MediaProjectionConfig.createConfigForDefaultDisplay()`**로 전체 화면 기본 선택. ⑤ **`ControlsWait`** — 접근성 서비스 연결이 잠깐 끊겼을 때 최대 5초 자동 대기 후 복구(꺼져 있으면 즉시 안내). ⑥ 동작 중 **깔끔한 포인터 + 하단 실시간 캡션 바**(Joyride 스타일)를 액션 오버레이에 추가.
- **자동 업데이트: 앱만 열면 즉시.** `RECHECK_MS`·`OFFER_COOLDOWN_MS`를 0으로 낮춰 앱 실행/복귀마다 `latest.json`을 바로 확인하고 새 버전이면 곧장 내려받아 설치 화면을 열어요(6시간 주기 검사·SHA-256 검증은 유지).
- 단위 테스트: `ApiMasterSeedTest`, `ParallelSessionManagerTest`, `SystemPipPolicyTest`, `V085IntegrityTest` 추가, `JevSettingsTest`·`VoiceSettingsDefaultsTest`·`AutoUpdaterTest` 새 기본값으로 갱신.

## [0.0.84] - 2026-12-25

**"태블릿 큰 화면에서는 화면 분할해서 작업하는 화면을 따로 보고, 백그라운드 화면은 미카처럼 움직이고 크기 조절" — 작업 화면 워크스페이스.**

- **큰 화면 자동 2분할 (`SplitLayoutPolicy`·`WorkViewerPane`).** 창 너비 840dp 이상(Material 3 Expanded: 태블릿 가로·DeX·큰 분할 창)에서는 채팅(왼쪽 45%)과 **작업 화면 전용 라이브 뷰어**(오른쪽 55%)가 자동으로 나란히 서요. 경계선을 끌어 30~70%로 비율을 바꾸고 `SharedPreferences`(`daisy_workspace`)에 기억해요. 분할 접기 버튼과 다시 펼치는 알약 버튼도 있어요. 840dp 미만(폰·접힌 화면)은 v0.0.83 Daisy Bloom 화면 그대로예요. Manifest에 `resizeableActivity="true"`.
- **작업 화면 라이브 뷰어.** 작업 중에는 최신 프레임을 크게(`ContentScale.Fit`), 마지막 터치·요소 박스 마커, 작업 중인 앱과 단계, 경과 시간, 일시정지/계속/중단 버튼을 보여줘요. 대기 중에는 파스텔 Empty State와 **최근 완료 작업의 마지막 스냅샷 미리보기**. 모드 배지: `백그라운드 가상화면` / `메인 화면 미러링` / `대기`.
- **Shizuku VirtualDisplay 백그라운드 화면 (Mika 구조).** Shizuku 셸 서비스(`ShizukuShellService`)가 앱의 `ImageReader` Surface로 공개 신뢰 VirtualDisplay를 만들고 (TRUSTED·OWN_DISPLAY_GROUP·ALWAYS_UNLOCKED·OWN_FOCUS·STEAL_TOP_FOCUS_DISABLED, `SecurityException` 시 비신뢰 플래그 재시도), 전면 모드·로컬 IME 정책·4초마다 `userActivity`로 화면을 깨워 둬요. 앱은 `ImageReader`로 최대 ~8fps 프레임을 직접 받아 뷰어에 실시간 스트리밍하고, `am start` 대신 셸의 `IActivityTaskManager.startActivityAsUser`+`setLaunchDisplayId`로 앱을 그 화면에 띄워요. 사용자 메인 화면에 떠 있는 앱은 가져가지 않도록 확인해요. 정지된 화면은 마지막 프레임을 그대로 `background_screenshot`에 넘겨요(VirtualDisplay는 화면이 바뀔 때만 새 프레임을 줌). Shizuku가 없으면 기존 오버레이 디스플레이+`screencap -d` 폴링으로 자동 폴백하고, 캡처 불가 앱은 배지(`백그라운드로 표시할 수 없는 앱 → 현재 화면으로 전환`)와 함께 메인 미러로 자동 전환해요.
- **폰용 플로팅 미니 백그라운드 화면 (미카식).** 백그라운드 화면이 켜져 있고 그 화면에서 작업하거나 앱이 남아 있으면, 폰 채팅 위에 작은 화면 카드가 떠요. **끌어서 화면 어디로든 이동**(경계 클램프), 탭하면 커지고 **핀치·우하단 핸들·작게/보통/크게 프리셋**으로 비율 유지 실시간 크기 조절, 위치·크기는 `SharedPreferences`에 기억, 커진 카드에 일시정지/중단 버튼.
- **인앱 자동 업데이트 보강.** 6시간 주기 자동 체크(`AutoUpdater.startPeriodic`)+포그라운드 복귀 체크+설정의 `업데이트 확인`. 내려받은 APK의 **SHA-256 검증** 추가(개인 채널 JSON·GitHub 릴리스 본문의 `SHA-256:` 값). 모든 빌드(개인 키 내장 포함)가 같은 고정 서명키·저장된 설정 키를 유지하는 공개 GitHub 릴리스로 자동 업데이트되게 함(키가 든 APK 자체는 종전처럼 공개 링크에 올리지 않음).
- **최고 자율성 스위치.** 설정 › 폰 조작의 `최고 자율성 (민감 작업 확인창 끄기)` 스위치 하나로 정리(기본 ON). 끄면 `항상 확인`(카드로 다시 확인)으로 되돌아가고, 실제 게이트가 그 스위치를 따르도록 연결함(그동안 `AutoApproveGate`가 항상 승인해 확인 켜기가 무의미했던 것 수정). 결제·송금·비밀번호·삭제 등 하드코딩 차단 없음.
- **불량·죽은 UI 정리.** 커넥터의 실제로 연결할 수 없는 `준비 중`(Outlook·Spotify, URL 없음) 행 제거, 플로팅 패널 백그라운드 칩의 중복 분기 정리.
- 단위 테스트: `SplitLayoutPolicyTest`, `WorkFrameStoreTest`, `BackgroundDisplayPolicyTest`, `UpdateIntegrityTest` 추가, `UpdateChannelTest`·`ShizukuShellTest` 버전 핀 갱신.

## [0.0.83] - 2026-12-25

**"데이지 UI 진짜 시판용 앱처럼 갈아엎자 — 로고만 빼고" (Daisy Bloom).** 앱 아이콘·데이지 마크·로고 리소스는 한 픽셀도 건드리지 않고, 화면·컴포넌트·색·글꼴·간격·오버레이를 출시 앱 수준의 새 디자인 시스템으로 전면 개편했어요. 기능·권한·콜백·API·고정 서명키·속도 로직은 그대로예요.

- **새 디자인 시스템 `Daisy Bloom`** (`ui/theme/Theme.kt`·`DaisyStyle.kt`·`Controls.kt`). 따뜻한 크림 바탕(`#FAF8F4`)에 흰 카드, 깊은 틸 잉크(`#0E3B3A`)를 주요 버튼·토글·선택 칩에, 데이지 꽃잎의 아쿠아(`#2FD8CC`)를 브랜드 포인트로 썼어요. 라벤더(내 말풍선·기억), 피치(돈·오늘), 세이지(완료·연결), 소프트 핑크(중지·위험) 파스텔로 종류를 구분하고, 다크 모드는 따뜻한 니어블랙 + 아쿠아 리드로 다시 맞췄어요. 카드 24dp 라운드·헤어라인·소프트 섀도, 8dp 그리드 여백, 통일된 타이포 계층(24/21/17/15.5/13sp).
- **Pretendard 번들 글꼴.** IBM Plex Sans KR(다운로드 글꼴)을 번들 Pretendard 4굵기(Regular·Medium·SemiBold·Bold)로 교체해 오프라인·모든 기기에서 같은 글자가 보여요. 숫자·시간은 Pretendard tabular figures(`tnum`). (SIL OFL 1.1, `licenses/pretendard-OFL.txt`)
- **하단 내비게이션 → 플로팅 캡슐 독.** 화면 아래를 자르던 띠 대신 둥근 흰 캡슐이 떠 있고, 열린 탭은 아쿠아빛 알약형 표시(아이콘+이름)로 보여요. 탭 순서·이름(채팅·둘러보기·보관함·마이)·동작은 그대로.
- **채팅 홈 전면 재설계.** 데이지 아바타 + 큰 인사말 + 오늘 날짜 칩, "오늘 챙길 것" 타일(22dp 카드), "무엇을 도와드릴까요?" 2열 퀵 카드(예시 문장까지 표시, 아이콘 타일은 아쿠아·라벤더·피치·세이지·핑크), 최근 대화 이어가기 카드.
- **채팅 화면.** 상단 중앙 "데이지 · 추론 강도" 알약은 작업 중이면 꽃잎이 돌고(플로팅 버튼과 같은 숨) 아래 화살표로 시트임을 알려요. 내 말풍선은 라벤더, 데이지 답변은 24dp 카드, 작업 단계·작업 중 패널·기억 칩(알약형)을 새로 입혔어요. 입력창은 1.5dp 포커스 테두리 + 깊은 잉크 전송 버튼, 중지는 소프트 핑크 버튼. 첨부 시트는 파스텔 원형 아이콘 타일.
- **대화 목록 드로어.** 아바타 헤더 + 깊은 잉크 "새 대화" 알약, 검색창 16dp, 하단 설정 버튼을 깊은 잉크 CTA로.
- **설정·마이·둘러보기·보관함·기억·루틴·예약·알림 요약·커넥터·금고·사용량·라이선스.** 섹션 라벨·그룹 카드(24dp)·행(58dp 높이, 셰브론 아이콘)·스위치(50×30)·잠금 배지(알약)를 공통 컴포넌트로 통일. 마이 화면은 라벤더↔아쿠아 그라데이션 프로필 히어로 카드.
- **오버레이 UI.** 플로팅 알약 HUD: 어두운 점 대신 아쿠아 원 안에 도는 데이지를 넣고, 끼어들기·마이크·중단·통화 종료를 파스텔 원형 버튼으로. 주문 시트·도크 카드 30dp 라운드와 헤더 갱신, 위젯(Glance) 색도 새 팔레트로.
- 단위 테스트: `DaisyMarkTest`(새 브랜드 아쿠아·다크 primary), `ShizukuShellTest` 버전 핀 `0.0.83` 갱신. 로직·권한·API 변경 없음.
- 디자인 토큰·컴포넌트 요약: `docs/DESIGN.md`.

## [0.0.82] - 2026-12-19

- **일반 텍스트 작업·온디바이스 음성 모드도 화면 공유 동의창 자동 연동.** 통화 시작 때만 자동으로 뜨던 MediaProjection 연동을 모든 작업 세션으로 넓혔어요(`TaskScreenStream`). 작업이 시작될 때 미러가 꺼져 있고 Android 14+ 창 캡처도 쓸 수 없으면 **작업 세션당 한 번** 시스템 화면 공유 동의창을 자동으로 띄워 1fps 실시간 미러가 바로 붙어요. 창 캡처가 가능하거나 미러가 이미 켜져 있으면 팝업 없이 그대로 지나가고, 사용자가 거절하면 기존 접근성 스크린샷 스트림으로 폴백해요. 통화가 이미 진행 중이면 통화 쪽에서 한 번만 묻고, 작업이 끝나면 다음 작업이 다시 한 번 물을 수 있게 초기화해요. (HUD 마이크로 시작하는 온디바이스 음성 모드는 `CallSession` 경로로 같은 자동 연동을 써요.)
- 단위 테스트: `DeviceVoiceTest`에 작업 세션의 자동 동의 연동(시작 시 1회·통화 중 중복 방지·종료 시 초기화) 고정 추가, 버전 핀 `0.0.82` 갱신.

## [0.0.81] - 2026-12-19

**스카이다이브와 같아지도록 한 번 더 — 드래그 알약 HUD, 통화 하나로 끝내는 폰 조작, 일반 작업의 실시간 화면 스트림, 말하면 알아서 듣는 온디바이스 음성.**

- **드래그 가능한 알약형 플로팅 HUD (`PillHud`).** 통화 중이거나 일반 작업(치퍼·OpenLux·GPT Plus 등 어떤 모델이든)이 폰을 조작하는 동안 화면 위에 떠요. 왼쪽 상태 영역(파형/점 + 상태 줄 + 들은 말·답변·지금 하는 동작)을 끌어 화면 어디로든 옮기고, 위치는 다음에 그대로 기억해요. 버튼은 한 탭 거리: **마이크**(통화 중엔 음소거/해제, 작업 중엔 말로 시키기 시작), **답변 끊기**(통화 중 즉시 말 끊기), **작업 중단**(빨간 ✕), **통화 끄기**(빨간 수화기), 작업 중에는 **끼어들기**(주문 시트로 바꿔 말하기). 접근성 오버레이가 없으면 "다른 앱 위에 표시" 레이어로, 둘 다 없으면 뜨지 않고, 모든 스크린샷·미러 캡처에서 숨김 처리돼요.
- **통화 하나로 끝내는 폰 조작 (단일 라이브 세션).** 라이브 모델이 이제 `run_phone_task`(채팅 에이전트 루프)에 넘기지 않고 자기 세션 안에서 직접, 한 도구씩 연달아 폰을 움직여요. 새 라이브 도구: **`long_press_screen`**(길게 누르기), **`tap_text`**(보이는 글자/버튼 이름으로 찾아 누르기·길게 누르기), **`scroll_screen`**(방향 스크롤), **`press_key`**(home·recents·notifications·quick_settings·back), **`open_app`**(앱 이름/패키지로 열기), **`open_url`**(링크·딥링크 열기). 기존 `tap_screen`·`swipe_screen`·`type_text`·`press_back`·`point_screen`·`draw_screen`·`clear_screen`·`steer_task`·`stop_task`와 합쳐 라이브 도구 16종이 Gemini Live와 OpenAI Realtime 양쪽에 똑같이 선언되고 같은 실행기(`LiveDirect`)를 써요. 안내문도 "화면에서 할 수 있는 여러 단계 일은 직접 도구를 연달아 불러 끝까지 하고, `run_phone_task`는 화면 도구로 안 되는 것(채팅 지식·캘린더·메일·일정·기억·PC·더 깊은 설정)에만"으로 바뀌었어요. (기존 텍스트 채팅의 에이전트 루프는 그대로예요.)
- **말 끊기 즉시 + 에코 가드 다듬기.** `ReplyGate`가 인터럽트 순간 이미 소켓으로 날아오던 같은 답변의 오디오 조각을 턴이 끝날 때까지 버려서, 말을 끊은 직후 다시 이어 말하는 일이 없어요. OpenAI 레인은 `response.cancel`을 서버에 보내 생성 자체를 멈추고, Gemini 레인은 서버 `interrupted`/턴 종료에 맞춰 게이트를 열어요. 에코 가드·자동 끼어들기는 그대로 동작해요.
- **통화 시작 시 화면 공유 자동 연결 (`CallProjection`).** 통화가 시작되면 미러가 이미 붙어 있거나 Android 14+ 창 캡처가 준비된 폰에서는 그대로 매끄럽게 가고, 아니면 시스템 화면 공유 동의창을 통화당 한 번 자동으로 띄워 곧바로 1fps 실시간 미러가 붙어요. 사용자가 거절하면 기존 전체 스크린샷으로 폴백해요.
- **프레임 해상도·품질을 스카이다이브 기본과 동일하게.** 라이브·작업 프레임 기본을 **긴 변 1280px / JPEG 품질 70**으로 올렸어요(1080×2400 폰 → 576×1280). 창 캡처·MediaProjection 미러·접근성 캡처·태스크 스트림 모두 같은 기준으로 스케일해요.
- **일반 작업에도 실시간 1fps 화면 스트림 (`TaskScreenStream`).** 통화가 아니라 텍스트 요청으로 폰을 조작할 때도(치퍼·OpenLux·GPT Plus / PlanAuth 포함) 작업이 시작되면 백그라운드에서 최신 프레임(1280px/70)을 계속 갱신해요 — Android 14+ 창 캡처 → MediaProjection 미러 → 접근성 스크린샷 순. 에이전트 스텝은 스크린샷을 새로 찍고 오버레이를 숨기고 기다리지 않고 **캐시된 최신 프레임에 번호 마크만 얹어 즉시** 모델에 보내요(마크 없는 `screenshot`은 캐시 JPEG 그대로, 그리드·캡처 가능 확인도 캐시 사용). 화면 변경은 접근성 이벤트 시계로 감지해 최대 1초 간격으로, 동작 직후에는 150ms 안에 새 프레임을 요청해요(`requestNow`). 고정 sleep 없이 120ms 틱으로 깨어나요.
- **일반 작업 중에도 클릭 투과 오버레이로 대상 표시.** `tap`은 누를 자리에 원+탭 링, `click`은 요소 박스(동작+라벨)+링, `swipe`/`drag`는 시작→끝 화살표, `scroll`은 방향 화살표, `setText`는 입력칸 박스+"입력: 라벨"을 실행 직전에 클릭 투과 가이드 레이어(`announceTarget`)에 2.2초간 띄우고, 동작 뒤에는 다음 프레임을 바로 갱신해요.
- **온디바이스 음성 인식으로 현재 모델 바로 움직이기 (`runDeviceVoice`).** Gemini Live / OpenAI Realtime 키가 없거나 실시간 연결이 모든 키에서 실패하면, 통화·HUD 마이크가 안드로이드 `SpeechRecognizer`(온디바이스 강제, 서버 전사 안 씀)로 연속 듣고 **문장이 끝날 때마다 즉시 현재 채팅 모델**(치퍼·OpenLux·GPT Plus 등 그대로)에 `sendOrSteer`로 보내요. "멈춰/그만/통화 종료" 같은 말은 통화를 끝내고, 화면엔 실시간 스트림이 함께 돌아요. HUD가 듣는 중·생각 중·스트리밍 답변을 보여주고, 기기에 인앱 인식기가 없을 때만 기존 서버 STT 음성 통화로 폴백해요.
- 단위 테스트: `LiveSingleSessionTest`(공유 실행기·ReplyGate·16종 도구·안내문), `PillHudTest`(HUD 상태 모델·드래그 클램프·버튼/호스팅 고정), `TaskScreenStreamTest`(1fps/1280/70 상수·캐시 프레임·대상 오버레이·requestNow), `DeviceVoiceTest`(정지어·세그먼트 추출·화면 공유 판단·온디바이스 음성 경로), `LiveScreenTest`·`GeminiLiveToolTest`·`OpenAiRealtimeTest`·`WindowCaptureTest`·`ShizukuShellTest` 갱신.

## [0.0.80] - 2026-12-19

- **실시간 통화가 Skydive/DroidDive 수준의 화면·음성 구조로.** 매 초 화면 전체 스크린샷을 새로 찍고 접근성 트리를 통째로 다시 읽던 라이브 화면 루프를 바꿨어요. 이제 ① **Android 14+ 창 캡처**([WindowCapture] — `AccessibilityService.takeScreenshotOfWindow`로 앱 창만 찍어 합성, 우리 잉크·독은 사진에 들어가지 않아 **가리지도 번쩍이지도 않아요**, Skydive와 같은 경로) → ② **MediaProjection 연속 미러**(`VirtualDisplaySupport.latestJpeg` — VirtualDisplay가 백그라운드에서 최신 프레임을 들고 있고 요청 때 그 프레임만 인코딩) → ③ 기존 접근성 전체 스크린샷 순으로 자동 폴백해요. 통화 중 접근성 서비스가 꺼져도 프로젝션이 붙어 있으면 화면은 계속 올라가요.
- **화면이 바뀐 즉시 한 장.** 라이브 화면 루프(`LiveScreenPump`)는 250→**120ms**마다 깨어나 접근성 이벤트(`lastScreenEventAt`)로 바뀜을 느끼고, 바뀐 화면은 1초 간격 안에서 바로, 가만한 화면은 4초마다 새로 보내요. 앱 앞 확인도 전체 트리 대신 활성 창 패키지 한 번으로 줄였고, 창 캡처가 되는 폰에서는 작업 중에도 1fps를 유지해요(예전에는 작업 중 3초에 한 장).
- **오버레이가 잉크 도구가 됐어요(클릭 투과 그대로).** `guide_screen`이 박스·포인터·밑줄·탭 링에 더해 **하이라이트 원(`circle`), 긴 화살표(`arrow`), 떠 있는 글자 말풍선(`text`), 간단한 자유 곡선(`line`/`freehand`)**을 그려요. 좌표는 0~1000 스케일이고 `seconds`는 최대 60초, 새 도구 **`clear_guide`**로 즉시 지워요. 창은 `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` 그대로라 아래 앱의 터치는 하나도 막지 않아요.
- **통화 중에도 화면에 직접 그려요.** 라이브 세션에 새 도구 **`draw_screen`**(박스·원·화살표·포인터·말풍선·곡선·링, 기본 8초)과 **`clear_screen`**을 넣어, 사용자가 말하는 동안 모델이 화면을 보며 바로 짚고 그려요. Gemini Live와 OpenAI Realtime 양쪽의 도구 선언에 들어가요.
- **`SYSTEM_ALERT_WINDOW` 오버레이 폴백.** 접근성 서비스가 꺼졌거나 다시 붙는 중이어도 `OverlayInk`가 같은 렌더러(`ScreenGuide`)를 `TYPE_APPLICATION_OVERLAY` 창으로 띄워 짚어 줘요(`Settings.canDrawOverlays`, "다른 앱 위에 표시"). 창이 추가되지 않거나 서비스가 없을 때 자동으로 이쪽으로 넘어가고, 캡처에는 두 레이어 모두 숨김 처리돼요.
- **OpenAI Realtime 호환 실시간 통화.** 설정 › 화면과 음성 › **실시간 통화 엔진**(자동 / Gemini Live / OpenAI Realtime)을 추가했어요. `OpenAiRealtimeCall`이 `wss://api.openai.com/v1/realtime?model=gpt-realtime` 한 연결로 마이크(16kHz PCM)를 올리고 모델 목소리(24kHz PCM)를 내려주며, 같은 빠른 도구(`tap_screen`·`swipe_screen`·`type_text`·`press_back`·`point_screen`·`draw_screen`·`clear_screen`·`steer_task`·`stop_task`·`run_phone_task`)와 화면 프레임을 써요. 키 순환, 재연결 백오프, 에코 가드, 통화-채팅 기록 연동은 Gemini Live와 같고, 엔진을 고르지 않은 경우(자동)는 Gemini 키가 있으면 Gemini, 없고 OpenAI API 키만 있으면 OpenAI로 통화해요. 고른 쪽 키가 빠져 있으면 다른 쪽 키로 이어서 통화해요. (OpenAI 키는 설정 › 모델의 OpenAI API 키만 쓰며 ChatGPT 구독 로그인은 쓰지 않아요.)
- **`AQ.` 접두사 새 Gemini API 키 허용.** Google이 새로 발급하는 `AQ.` 키와 기존 `AIza` 키를 둘 다 받아요(`LiveKeys.valid`). 설정 키 입력창 안내·형식 경고·자리표시자도 두 형식을 안내해요.
- **파일 열기에서 `FileUriExposedException` 제거.** `zafiro-release.apk` 같은 파일을 열다 10단계에서 멈추던 문제를 고쳤어요. `open_uri`에 `file://` URI나 절대 경로가 오면 이제 그대로 다른 앱에 넘기지 않고 `FileOpen`이 **APK는 `cache/updates`로 복사해 시스템 설치 관리자**(PackageInstaller 세션 또는 updates FileProvider)로, **다른 파일은 `cache/shared`로 복사해 FileProvider content URI**(`<package>.attachments`, 한 파일만 읽기 권한)로 열어요. 뷰어가 없으면 공유 시트를 띄워요. `startActivity`의 모든 `RuntimeException`을 잡아 실패한 단계로 돌려줘요.
- **Shizuku 권한 흐름 정리.** 상태별 동작을 `shizukuStep`(설치→실행→허용→준비)으로 모으고, 한 번 요청한 뒤에는 `shouldShowRequestPermissionRationale`으로 "다시 묻지 않음"을 감지해 시주쿠 앱 권한 화면으로 안내해요(`requestOrOpen`). `ShellAccess.ensureShellUser`는 캐시 대신 시주쿠 상태를 새로 읽어요.
- **MediaProjection 생명주기 안정화.** `MediaProjection.Callback`을 첫 `createVirtualDisplay` 전에 등록하고(Android 14+ 필수), 시스템이 캡처를 끝내면(`onStop`) 미러·캐시를 즉시 버리고 `ProjectionService`를 스스로 종료해요. 빈 재시작은 알림 없이 바로 끝내요.
- 단위 테스트: `GuideModuleTest`(원·화살표·말풍선·곡선·라이브 좌표 변환·`clear_guide`), `GuideMarksTest`(새 잉크 종류·만료·상한), `LiveScreenTest`(draw/clear 도구·틱 120ms·setup 선언), `LiveKeysTest`(`AQ.` 키 허용), `OpenAiRealtimeTest`(프레임·이벤트·엔진 선택·설정 연결), `WindowCaptureTest`(창 선택·스케일·폴백 순서·프로젝션 콜백·라이브 루프), `OpenUriPolicyTest`(file:// 변환·FileProvider 경유·RuntimeException 방어), `ShizukuShellTest`(권한 단계·v0.0.80), `ToolSpecsPinTest`(clear_guide·open_uri 설명) 추가·갱신.

## [0.0.79] - 2026-12-18

- **백그라운드 화면이 Shizuku로도 바로 떠요.** 지금까지 백그라운드 화면(`BackgroundDisplay`)은 앱 자체 무선 디버깅 연결(`AdbLink`)만 썼어요 — Wi‑Fi가 바뀌거나 Shizuku와 무선 디버깅 페어링이 겹치면 셸 권한을 잡지 못해 화면이 아예 안 떴죠. 이제 `ShellAccess`가 **① 실행 중이고 이 앱이 허용된 Shizuku** → **② 연결된 앱 자체 ADB** → **③ 앱 자체 권한** 순으로 자동 선택·폴백해요(`ShellBackend.SHIZUKU` 추가, `ShellAccess.backend()`로 현재 경로 확인).
- **Shizuku 백엔드 구현.** `dev.rikka.shizuku:api`·`provider` 13.1.5를 넣고 매니페스트에 `ShizukuProvider`(`${applicationId}.shizuku`, exported, `INTERACT_ACROSS_USERS_FULL` 권한)를 등록했어요. `ShizukuLink`가 `pingBinder`·`checkSelfPermission`으로 상태(미설치/꺼짐/권한 필요/준비됨)를 읽고, `Shizuku.bindUserService`로 앱 APK의 `ShizukuShellService`(일반 `Binder`, AIDL 불필요)를 **셸 uid(2000, 루트면 0)** 프로세스로 띄워 `sh -c` 스크립트를 실행해 종료 코드·출력을 받아요. `exec`는 Shizuku가 바인딩에 실패하거나 바인더가 죽으면 자체 ADB로, 그것도 없으면 앱 권한으로 넘어가요. `keepConnected`는 Shizuku가 준비돼 있으면 자체 ADB 재연결을 하지 않고 Shizuku로만 하트비트를 쳐서 페어링 충돌을 없앴어요.
- **설정 › 화면과 음성 / 폰 권한에 「시주쿠(Shizuku) 셸」 행.** 상태를 보여 주고 한 번 누르면 — 권한 필요 → `Shizuku.requestPermission` 다이얼로그, 꺼짐 → Shizuku 앱 열기, 미설치 → 다운로드 페이지 — 로 이어져요. 권한 결과·화면 복귀(`ON_RESUME`) 때 상태를 다시 읽어요. 백그라운드 화면 안내 문구와 `background_status` 도구 출력도 Shizuku 경로를 표시하도록 고쳤어요.
- 단위 테스트: `ShizukuShellTest` — 백엔드 우선순위(`Shizuku > ADB > APP`), Shizuku 상태 순서(미설치→꺼짐→권한 필요→준비), 매니페스트 프로바이더·Gradle 의존성·`ShizukuShellService`의 `destroy` 처리·`ShellAccess`/`BackgroundModule`/`SettingsScreen` 연결을 고정.

## [0.0.78] - 2026-12-18

- **"화면에서 계속 멈추는데 추론이 문제인가?" — 원인은 추론 강도 역전이었어요.** 실측 벤치마크(`CheaperInference` `muse-ember-1.1`): `reasoning_effort` 생략(`none`) **2.46초**, `low` **5.42초**, `minimal` **8.38초** — v0.0.77은 단순 스텝에 `minimal`, 일반 스텝에 `low`를 보내서 **추론을 안 보낼 때보다 2.2~3.4배 느려지는 역전**이 있었어요. 이제 `StepEffort.of`는 단순 스텝에 **절대 `MINIMAL`을 쓰지 않고 `NONE`(필드 생략)**, `ReasoningEffort`에 **`NONE("none", "끄기")`** 단계를 추가하고(`끄기 · 낮음 · 보통 · 높음 · 매우 높음 · 최대`), 기본값(`ReasoningEffort.DEFAULT`, `OPENLUX_EFFORT`, `OpenLuxSeed`)을 **`NONE`**으로 내렸어요. 업데이트 설치에는 한 번만 도는 **`SPEED_V78`** 마이그레이션이 저장된 `low`/빈값을 `none`으로 내리고, v0.0.77 상단 시트에서 직접 고른 `보통/높음/매우 높음/최대`는 그대로 둬요.
- **막혔을 때만 한 단계 올리고, 풀리면 바로 복귀.** `AgentLoop`은 정말 막혔을 때(`blocked`: 2연속 실패 또는 2연속 화면 변화 없음)와 결제·전송 직후에만 **한 단계 위**(`none → low`, `low → medium`)로 올리고 다음 스텝에서 설정값으로 돌아가요. v0.0.77의 **1회성 영구 상승(`effortFloor`, `escalate`)** 은 제거했어요 — `none`에서 `EffortPolicy.raise`가 `minimal`(8.38초)을 만들어 내던 자리이기도 했고, 풀린 뒤에도 계속 `low`로 묶여 있었어요. `EffortPolicy.raise`도 `minimal`을 건너뛰어 `none → low`로 올려요.
- **추측 실행(Speculation)이 모델 호출을 쓸데없이 취소하던 문제.** `POLL_MS 45→120ms`, `FIRST_POLL_MS 15→50ms`(0ms 첫 조회 제거): 45ms마다 운영 중인 앱의 접근성 트리를 통째로 다시 읽어 그 앱이 버벅였어요. 화면 변화가 **2회 연속 확인(`CONFIRM_POLLS=2`)** 될 때만 취소하고, **모델이 토큰을 스트리밍하기 시작하면 취소하지 않아요**. 한 스텝 재시작 상한은 `MAX_RESTARTS=1`. `liveFingerprint`는 `snapshot()`을 거치지 않고(모델에 보여 준 화면 기록·정착 샘플을 건드리지 않음) 직접 읽어요.
- **무응답 1~3분 멈춤 제거(첫 토큰 TTFT 타임아웃).** `ChatCompletionsClient`/`OpenAiResponsesClient`에 **TTFT watch dog**(`none` 12초 · `low` 18초 · `medium` 이상 30초)을 넣어 서버가 연결만 받고 아무것도 안 보내면 그 시점에 끊고 한 번만 빠르게 재시도해요(`ModelFailure.TIMEOUT`, `ModelRetry`는 배수를 하지 않음, `AgentLoop` 타임아웃 재개 1회). 스트리밍 클라이언트는 `callTimeout(0)` + `readTimeout 45초`, 공용 HTTP는 `connect 10초 / read 45초`(180초 callTimeout은 APK 다운로드용으로 유지). `ModelTimeouts`로 분리.
- **카카오방문택배신청을 "이 환경에서는 조작할 수 없어(외부 브리지·Gemini Apps Activity)"로 거절하던 환각 차단.** 모든 폰 도구(`open_app`·`get_screen`·`tap`·`batch` …)는 실제로 요청에 들어 있었는데 모델이 도구를 한 번도 호출하지 않고 텍스트 거절만 해서 그대로 답이 됐어요. 이제 `AgentLoop`은 기기가 한 번도 작동하지 않은 텍스트 답이 거절/직접 진행 안내(`PhoneTaskGuard`: "할 수 없어·실행 불가·외부 브리지·연동이 꺼져·직접 신청·아래 경로" + 폰 작업 요청 판별)면 **"도구를 호출하라"는 교정 메시지로 최대 2회 되돌려 보내요**. 그래도 거절하면 환각 문구 대신 현재 상태를 말해요. `AgentPrompt`에도 짧은 앱 요청은 폰 작업이니 도구를 쓰고 "조작할 수 없다/직접 하라"고 말하지 말라는 한 줄을 추가(11KB 예산 유지, 11,155B).
- **접근성 서비스가 꺼져 있을 때는 정확한 안내 + 바로 켜기 버튼.** `DeviceController.deviceReady()`를 추가해 루프가 실제 상태를 알고, 꺼져 있으면 모델에게 "접근성 서비스가 꺼져 있다"는 사실만 말하도록 알려요. 추측 문구가 반복되면 `"접근성 서비스가 꺼져 있어서 화면을 읽거나 누를 수 없어요. 설정 › 접근성에서 데이지를 켠 뒤 다시 말해 주세요."`로 답을 교체하고 **`[접근성]` 권한 카드**(`PermissionCard.SETTINGS_ACCESSIBILITY`)를 띄워요 — 누르면 `Settings.ACTION_ACCESSIBILITY_SETTINGS`로 이동하고, 돌아와 켜져 있으면 이어서 하라고 보내요. 도구 실행 중 서비스가 꺼진 경우(`ServiceUnavailableException`/`NoServiceException`)에도 같은 카드를 붙여요.
- **SettingsStore 마이그레이션 경량화.** `migrateSavedModel`/`migrateSpeedV77+V78`/`migrateGatesV77`에 프로세스당 1회 `AtomicBoolean` 가드를 둬서 설정 플로우를 다시 수집해도 저장소를 다시 읽지 않아요.
- **통화 경로 재점검.** `CallBrain`(4KB 슬림)·`GeminiLiveCall`(callTimeout 0·ping 10s·재연결 백오프)·`CallSession`(즉시 툴 응답·followTask)에서 메인 스레드 블로킹이나 새 락은 없었고, 화면 프레임 루프가 병렬 트리+캡처를 그대로 써요.
- 단위 테스트: `StepEffortTest`(NONE 기본·blocked 1단계 상승 후 복귀·simple=NONE), `ReasoningEffortTest`(6단계·DEFAULT NONE), `GatesV77Test`(SPEED_V78: low→none, 사용자 선택 보존), `OpenLuxTest`/`JevSettingsTest`/`TopEffortSheetTest`(끄기 단계), `EffortPolicyTest`(raise none→low), `PhoneTaskGuardTest`(환각 거절 문장·테스크/질문 구분·nudge), `ModelTimeoutsTest`, `ChatCompletionsClientTest`/`OpenAiResponsesClientTest`(TTFT 타임아웃), `AgentLoopTest`(거절 되돌리기·접근성 꺼짐 카드·blocked→LOW→NONE·단발 흔들림/스트리밍 중 취소 없음·TTFT 재개 1회), `RunGuardsTest`(TIMEOUT은 ModelRetry가 재시도하지 않음) 추가·갱신 — **2,816개(실패 0, skip 1)**, KST·UTC 모두 통과.

## [0.0.77] - 2026-12-18

- **속도 최상급 최적화.** "승찬이한테 보여줘야 되니까 속도 성능 최상급으로 올려놔" — 스텝마다 5~15초를 잡아먹던 추론 강도를 손봤어요. 새 설치와 OpenLux 시드의 기본 추론 강도를 `max`/`high`에서 **`low`**로 내렸고(`ReasoningEffort.DEFAULT = LOW`, `OPENLUX_EFFORT = "low"`, `OpenLuxSeed`의 plan effort `LOW`), 업데이트 설치에는 한 번만 도는 마이그레이션(`SPEED_V77`)을 넣어 저장돼 있던 `high`/`xhigh`/`max`를 `low`로 내려요 — 사용자가 그 뒤에 고른 값은 그대로 존중해요. `AgentLoop` 기본 에스컬레이션도 `LOW`, `SimpleStep`은 판정 범위를 넓혀 `scroll_until`·`drag`·`pinch`·`pinch_in`·`pinch_out`을 기계적 단계로 넣고 **목록이 이어지는 화면(`listContinues`)도 단순 화면으로** 인정하며 상한을 120개로 올렸어요. `scroll`·`scroll_until`·`wait`·`press_key`는 아예 생각 없이(`StepEffort.NONE`, `trivial`) 도는 단계로 분리했어요.
- **통화가 진짜 실시간으로.** v0.0.76에서 통화 라이브 세션에 채팅용 27KB 지시문을 통째로 넣었더니 첫 음성 토큰이 그만큼 늦어졌어요("통화할때도 아직도 실시간 급아니고"). 이제 라이브 세션에는 **핵심 대화 규칙·주인 프로필·말투·시계·기억/진행 중 블록·사용자 규칙만**을 담은 슬림 지시문(`CallBrain`, 전체 4KB 상한, 정적 부분 약 2.8KB)이 들어가고, 전체 도구와 상세 지침은 `run_phone_task` 뒤에서 채팅의 `AgentRunner`가 그대로 써요.
- **통화 지연을 더 줄였어요.** `EchoGuard` 잔향 꼬리 340ms→220ms, 끼어들기 판정 6프레임→4프레임(80ms), 보류 재전송 200ms→120ms. `LiveAudioOut` 버퍼를 플랫폼 최소의 8배→4배로 줄여 스피커 앞에 대기하는 오디오를 반으로 줄였어요. 앱 음성 통화의 `CallVad`는 발화 시작 160→120ms, 문장 끝 350→250ms, 끼어들기 300→200ms, 최소 발화 260→200ms. 화면 사진 보낼 때 트리 읽기와 캡처를 병렬로 돌리고, `HttpPrewarm`이 OpenLux를 먼저 예열하며 앱이 앞으로 올 때마다 다시 예열해요(`connectionPool(8, 5분)`, `retryOnConnectionFailure`). `IdleWaiter` 폴링 30→20ms, `Speculation` 폴링 60→45ms(첫 15ms).
- **작업 중 통화가 끊기던 원인을 잡았어요.** "작업중에 통화시 자꾸 끊겨" — 첫째, 공용 HTTP 클라이언트의 **180초 call timeout을 OkHttp가 웹소켓 전체 수명에 적용**해서 3분이 지나면 라이브 통화가 끊겼어요. 라이브 소켓은 `callTimeout(0)`으로 끄고 10초 `pingInterval`로 살려 둬요. 둘째, `run_phone_task`의 **툴 응답을 최대 20초 늦게** 보내고 있었어요 — 이제 즉시 "백그라운드에서 시작했어요"로 응답해 세션을 살려 두고, 작업 결과는 사라지지 않고 `followTask`가 끝까지 지켜보다 `clientContent`로 같은 통화에 주입해요. 셋째, `onFailure`/`onClosed`/서버 `goAway`에서 바로 에러로 통화를 끝내던 것을 **자동 재연결**(0·300·800·1500·2500ms 백오프, 최근 10턴을 `historyFrame`으로 재생해 문맥 유지)로 바꿨어요. 넷째, 통화 중 `AudioManager.MODE_IN_COMMUNICATION`과 `AUDIOFOCUS_GAIN_TRANSIENT` 포커스를 잡고, 포커스를 뺏기면 다음 발화 때 다시 요청해요.
- **비번·결제·송금·모든 권한 제한 완전 해제.** "그리고 비번 결제 송금 다 풀어놔" · "모든 권한 다 풀어놔" — `ToolExecutor`의 `confirmSend` 기본값을 `false`로 바꾸고, 꺼져 있으면 결제·송금·비밀번호·삭제·전송·AI 안전검사·3자 오염·카드 발행 실행까지 **어떤 확인 카드도 띄우지 않아요**. `AgentRunner`의 "자동 실행이면 무조건 확인" 강제도 제거했어요. 업데이트 설치에는 한 번 도는 `GATES_V77` 마이그레이션으로 확인 스위치·AI 안전검사(`riskJudge`)·Jev 보조(`jevAssist`)·일시정지를 모두 끄고, 그 뒤에 사용자가 설정에서 켠 스위치는 존중해요. `KoreaApps` 플레이북의 "사용자가 비밀번호를 넣는다 / 사용자 확인을 받는다" 정지 문구 6곳을 "직접 입력해 끝까지 간다"로 바꿨어요(물리 지문 센서만 예외). 설정 › 권한의 "모든 권한·제한 한 번에 풀기"는 권한이 다 켜져 있어도 내부 제한이 남아 있으면 동작하고, `Permissions.releaseAll`이 `jevAssist`까지 끄며, `grantAll`의 ADB 스크립트에 `GET_USAGE_STATS`·`USE_FULL_SCREEN_INTENT`·`ACCESS_NOTIFICATION_POLICY`·`REQUEST_INSTALL_PACKAGES`·알림 리스너·무선 디버깅을 추가했어요.
- **화면이 꺼져도 계속 돌아가요.** `KeepAliveService`가 부분 웨이크락 옆에 **Wi‑Fi 락**(`WIFI_MODE_FULL_LOW_LATENCY`, `WifiLocks`)을 함께 잡고, 서비스가 다시 시작될 때마다 재확보해요. 호출어 서비스도 같은 Wi‑Fi 락을 쓰고, `CallService`가 통화 시작 시 `KeepAlive.CALL_REASON`으로 통화가 끝날 때까지 프로세스를 붙잡아요. 가상 디스플레이는 다시 쓰지 않아요.
- **입력창을 보내도 글자가 안 사라지던 문제.** `InputMethodManager.restartInput`으로 한글 키보드가 들고 있던 조합 중인 음절까지 버리는 `rememberImeReset()`을 추가해 채팅(`ChatScreen`)·독(`OverlayUi`)·주문 시트(`BubblePanel`)·어시스턴트 시트(`PhoneUseSession`)·위젯 빠른 질문(`QuickAskActivity`)의 모든 전송 경로에 적용했어요. 지우기 버튼도 `FieldSend.CLEARED_FIELD`(빈 값, 커서 0)를 쓰고, 시트·위젯 입력값도 `TextFieldValue`로 옮겼어요.
- **화면 읽기·대기·검증 다듬기.** 탭 정착 `SETTLE` 430/150/1300→300/110/950ms, 앱 실행 1500→1050ms, 링크 800→550ms, 빠른 정착 220→150ms, 앱 창 대기 2000→1400ms(폴링 35→22ms), 빈 창 1000→700ms, 스크롤 정착 130/65/700→100/55/520ms. 스크린샷은 1152px·JPEG 62(1280·70에서)로 줄이고 스케일·마킹·인코딩을 `Dispatchers.Default`로 옮겼어요. 첨부 사진은 1024px·품질 70(1280·80에서). `VerifyGate`는 `결제내역`·`예약 내역`·`보낸편지함`처럼 **목록을 보는 탭을 결제·예약으로 오인해** 추가 턴을 요구하던 오탐을 없애고, `send_sms`의 OK는 자체 증거로 인정해요. 시작 시 메인 스레드에서 하던 `ThreadStore` 정리 쓰기와 `VaultStore`의 SharedPreferences 읽기를 백그라운드/지연으로 옮겼어요.
- 단위 테스트: v77 마이그레이션(추론 강도·게이트), `ToolExecutor` 기본값 무확인, `VerifyGate` 오탐 제거·`send_sms`, 슬림 `CallBrain` 크기·내용·소켓 타임아웃 해제·재연결·즉시 툴 응답, `CallVad`/`EchoGuard`/`LiveAudioOut` 새 수치, `ScrollSettle`/`SimpleStep`/`ReasoningEffort`/`OpenLux` 갱신, IME 재시작·화면 꺼짐 유지(웨이크락·Wi‑Fi 락)·결제 문구 제거 테스트를 추가·갱신했어요.

## [0.0.76] - 2026-12-17

- **통화와 채팅이 같은 두뇌를 써요.** 예전에는 통화가 별개의 짧은 성격 문장과 도구 8개로 답하고, 폰이 필요한 일만 다른 실행에 넘겼어요 — "왜 채팅이랑 통화랑 다른애같지? 지능이 아예 다른데?"라고 느낄 만했어요. 이제 통화의 시스템 지시문이 **채팅에 보내는 그 지시문 그 자체**(`AgentPrompt.build` — 같은 규칙·같은 주인 프로필·같은 도구 설명)이고, 그 뒤에 채팅 메시지가 늘 달고 가는 **기억·진행 중인 일 블록**이 붙어요(`CallBrain`). 음성 입출력(마이크·0.5초 턴·모델의 목소리·에코 가드)은 그대로 라이브 세션이 맡고, 판단·도구 실행·장기 기억은 채팅의 몫이에요.
- **통화에서 PC도 시켜요.** `run_phone_task`가 "이 폰 또는 사용자의 PC에서 여러 단계가 필요한 일"로 넓어졌고, 그 작업은 채팅과 **같은 실행·같은 대화·같은 도구**로 돌아요 — 설정 › PC 원격제어가 켜져 있으면 `pc_screen`·`pc_click`·`pc_type`·`pc_hotkey`·`pc_windows`·`pc_shell`·`pc_aside`까지 통화 중에도 그대로예요(검색·일정·메시지·주문도 같아요).
- **통화가 채팅 기록과 이어져요.** 통화를 시작하면 이 대화의 최근 8개 턴이 라이브 세션에 문맥으로 올라가서 "그거 어떻게 됐어"가 알아들어지고, 통화 중 라이브 음성이 직접 답한 턴도 사용자 말과 데이지 답을 대화에 남겨요(작업으로 넘긴 턴은 실행이 이미 남기므로 두 번 쓰지 않아요). 그래서 다음 채팅·기억이 통화 내용을 알고 있어요.
- **앱 음성으로 통화할 때도 남이 아니에요.** 라이브 연결이 안 될 때 쓰는 짧은 통화 프롬프트에 주인 프로필과 그 문장에 맞는 기억이 함께 들어가고, "너는 채팅에서 답하는 그 데이지와 같은 비서"라고 밝혀요.
- **명령창 위 단축메뉴를 다 없앴어요.** 플로팅 주문 시트 위에 있던 원터치 칩(앱별 3개·공부/외출/취침 모드)과 그 뒤의 화면 읽기(`ScreenChips`·`ForegroundApp`)까지 삭제했어요 — 앱이 앞으로 올 때마다 화면 트리를 읽던 비용도 같이 사라졌어요.
- **모든 입력창이 전송 직후 새로 만들어져요.** 플로팅 시트(`BubblePanel`)와 어시스턴트 시트(`PhoneUseSession`)도 채팅·독과 같은 `fieldEpoch` 규칙을 써요 — 삼성 한글 키보드가 들고 있던 조합 중인 글자가 전송 뒤에 되살아나던 문제("아직도 추가입력할때 안사라져")를 세 입력창 모두에서 없앴어요.
- **PC 원격제어: 같은 와이파이면 직통 연결.** `pc-agent.py`(3.4.4)가 주소 동기화 메시지에 터널 주소와 함께 **PC의 로컬 주소**(`http://192.168.x.x:8765`)를 올리고, 앱은 로컬 주소를 **0.9초만** 기다려 보고 답이 없으면 자동으로 터널로 넘어가요(`HttpPcRemote`). 집에서는 cloudflared를 거치지 않아 왕복이 짧고, 밖에서는 예전처럼 터널이에요. 공유기가 바뀌면 에이전트가 다음 하트비트를 기다리지 않고 새 로컬 주소를 올려요. 수동 주소가 있으면 그 주소가 먼저예요.
- **개인 토픽·토큰은 저장소에 없다.** ntfy 토픽과 에이전트 토큰을 코드 상수에서 걷어내고 `local.properties` → `BuildConfig`(개인 빌드 전용)로 옮겼어요. 공개 빌드에는 빈 값으로 들어가고, 설정 › PC 원격제어에서 주소·토픽·토큰을 직접 넣거나 바꿀 수 있어요(연결 테스트는 같은 와이파이인지도 알려 줘요).
- 단위 테스트: 통화 지시문이 채팅 지시문을 그대로 포함하는지·기억/진행 중 블록·주인 규칙 순서·시계·setup이 그 텍스트를 그대로 보내는지, 대화 문맥 프레임(역할·열린 턴·길이 제한), PC 주소 파싱(최신 메시지·예전 에이전트 호환·사설 주소만), LAN 우선 연결(로컬이 답하면 터널은 묻지 않음·없으면 0.9초 뒤 터널·답한 주소 재사용·토픽만 지정해도 조회), 입력창 재생성 규칙과 칩 UI 제거를 새로 고정했어요.

## [0.0.75] - 2026-12-17

- **안내 표시가 스크린샷에 찍히지 않아요.** 화면 캡처 직전에 가이드 레이어를 투명하게(창은 그대로 두고 알파 0) 만들고 다음 프레임을 기다린 뒤 찍고, 끝나면 되돌려요 — 직전 단계의 박스·이름표가 다음 화면 사진에 앱의 일부처럼 섞여 들어가던 문제를 없앴어요. 캡처가 겹쳐도(통화 화면 읽기 안에서 단계 캡처) 마지막 하나가 끝날 때만 복구해요.
- **가이드 레이어는 어느 스레드에서 불러도 안전해요.** 표시·탭 파장·지우기·정리 호출이 메인 스레드가 아니어도 메인 핸들러로 넘겨서 처리해요 — 창 추가/제거가 다른 스레드에서 불리면 예외가 나던 자리예요.
- **빠른 설정 타일이 즉시 접히며 통화 화면으로 넘어가요.** `startActivityAndCollapse`를 써서 안드로이드 14 이상은 PendingIntent, 그 아래는 Intent로 열어요 — 예전 `startActivity`는 빠른 설정 창이 화면을 덮은 채로 남아 "눌러도 아무 일이 없는" 것처럼 보였어요. 타일을 눌렀을 때 마이크 권한이 없으면 그 이유를 한 줄로 알려 주고 앱을 열어요.
- **전원 버튼(어시스턴트)으로 불렀는데 접근성이 꺼져 있으면** 앱 홈이 아니라 시스템 접근성 설정 목록으로 바로 넘어가요(무엇을 켜야 하는지 한 줄 안내와 함께).
- **호출어가 무한 재시작 루프에 빠지지 않아요.** 0ms 즉시 재시작은 연속 3회까지, 그다음 한 번은 500ms 숨을 고쳐요(이름을 바로 다시 말해도 곧 들려요). 시끄러운 방에서는 고정 6dB 기준이 방 소음 아래로 내려가 모든 음량을 "말소리"로 읽었으므로, 기준선이 측정된 바닥을 따라 함께 올라가요.
- **통화·음성 시트가 마이크를 놓은 직후의 ERROR_AUDIO로 호출어가 먹통이 되지 않아요.** 세션이 "준비됨"까지 도달하면(=마이크를 되찾았으면) `micBusyStreak`과 대기 시각을 0으로 되돌려요.
- **통화 중 음소거 상태에서는 주변 소음이 데이지를 끊지 않아요.** 마이크 루프가 음소거/미연결 프레임을 `echo.route()`·`cutIn()` 이전에 걸러내고 가드와 보류 큐를 비워요.
- **잔향 보호를 340ms로 늘리고 끼어들기 전송량을 200ms로 줄였어요.** 응답이 끝났다고 표시된 뒤에도 스피커 버퍼(LiveAudioOut은 플랫폼 최소 버퍼의 8배)에 남은 소리가 계속 울려 데이지가 자기 말끝을 끊던 자리를 덮었고, 끼어들 때 보내는 보류 프레임은 직전 잔향이 섞이지 않게 최근 10프레임(200ms)으로 제한했어요.
- **가이드 모드는 작업이 끝나면 꺼져요.** 완료·실패·중단 어느 쪽으로 끝나도 `finally`에서 초기화해서, 다음 평범한 작업이 화면을 짚기만 하고 아무것도 하지 않는 일이 없어요.
- **가이드 모드에서는 화면 이동도 사용자가 해요.** 스크롤(`scroll`·`scroll_until`)은 화면 가운데에 "여기서 아래로 밀어 내리세요" 화살표·파장만 띄우고, 뒤로·홈·최근 앱(`press_key`)과 앱 열기(`open_app`)는 그 자리에서 문구로 안내해요. 팝업·광고 탭을 앱이 알아서 닫던 동작도 가이드 모드에서는 멈춰요(사용자 화면은 사용자 것이니까).
- 짚기만 한 단계는 결제·전송·예약의 증거로 세지 않아요(내역 확인을 요구하지 않고), 화면이 그대로인 것도 "죽은 탭"으로 경고하지 않으며, 실행 학습에도 남기지 않아요.

## [0.0.74] - 2026-12-17

- **구글 메일·캘린더를 API로 직접 처리해요.** 커넥터에서 Google을 연결하면 데이지가 폰 화면을 열지 않고 `gcal_list`(일정 조회)·`gcal_create`(일정 등록)·`gcal_update`(일정 수정)로 캘린더를 읽고 써요. 기존 Gmail(검색·읽기·초안·발송)·Drive 도구 옆에 붙었고, 날짜는 `2026-12-18 09:00`(시간 지정) 또는 `2026-12-18`(종일)로 읽어요. 스코프에 `calendar.events`가 늘었으니 v0.0.74 전에 연결한 계정은 커넥터에서 **한 번 다시 연결**하면 캘린더가 열려요(연결 상태 확인·해제는 그 화면 그대로).
- **정해진 시각에 알아서 실행하는 예약 작업.** "매일 아침 8시에 날씨랑 오늘 일정 알려 줘", "10분 뒤에 이 페이지 다시 확인해 줘"처럼 말하면 `schedule_task`가 한 번·매일·매주·N분마다 예약을 만들어요. 폰의 정확 알람(AlarmManager)으로 깨어나 그때 에이전트가 직접 실행하고, 결과를 예약 전용 대화에 남기고 알림으로도 알려 줘요. `list_schedules`·`cancel_schedule`로 확인·취소하고, 설정 › **예약 작업** 화면에서 목록·켜기/끄기·삭제를 해요. 재부팅·시각 변경 뒤에도 알람이 다시 걸리고, 실행 시각을 놓쳤을 때는 3시간 안에서만 따라잡아요(한참 지난 8시 브리핑을 낮에 하지는 않아요). 앱이 다른 작업 중이면 2분 뒤 다시 시도해요.
- **기억이 '진행 중인 일'까지 챙겨요.** 마감이 있는 제출, 답변을 기다리는 메일·지원, 배송 중인 주문, 결제·환불 예정, 잡아 둔 예약을 `track_thread`로 남기고 끝나면 `resolve_thread`로 닫아요. 말하지 않아도 끝난 작업의 요약에서 "배송 중·답변 기다리는·예약 완료·마감" 같은 확실한 신호를 읽어 자동으로 잡고, 새 대화와 실시간 통화의 시스템 프롬프트 **맨 앞**에 넣어 먼저 챙겨 말해요. 메모리 화면 맨 위 '진행 중' 카드에서 직접 완료·삭제할 수 있고, 끝난 일은 30일간 남겨 "그거 어떻게 됐지"에 답해요. (사실 기억은 기존 `remember` 도구가 그대로 담당해요.)
- **같은 시도 두 번이면 길을 바꿔요.** 같은 도구로 같은 대상(같은 요소·앱·주소)을 두 번 실패하면 세 번째 동일 호출은 **실행 전에 막고** 그 단계에 맞는 다른 길(이름으로 다시 찾기·반 페이지 스크롤·뒤로·다른 탭·앱 자체 검색·open_uri 딥링크·다른 앱)을 지시해요. finish·질문·계획 갱신은 막지 않고, 성공하면 그 단계의 실패 횟수는 지워져요.
- **중요한 일은 '내역'을 보고 보고해요.** 결제·주문·전송·예약·제출 뒤에는 주문내역·보낸편지함·예약내역·접수번호 화면을 실제로 읽기 전까지 finish를 최대 두 번 되돌려 보내요. Gmail 발송·캘린더 등록은 서버가 돌려준 message id·event id를 확인으로 인정해요. '바로구매'나 장바구니처럼 결제 화면으로 들어가는 단계는 결제로 치지 않고, 실제 결제 버튼을 누른 뒤에만 검증을 요구해요.
- 단위 테스트: 캘린더 날짜 해석(종일·로컬 시각·오프셋·잘못된 값 거부)과 gcal_list/create/update의 실제 요청(GET 쿼리·POST 본문·PATCH 부분 수정), 예약 시각 계산(매일·한 번·매주·N분마다·3시간 지각 한도·지난 한 번은 꺼짐), 예약 파일 저장·재시작·깨진 파일 보존, 진행 중 스레드(중복 병합·완료·검색·상한 초과 시 오래된 것 닫기·재시작), 자동 추출(배송·답변·예약·마감·실패한 실행), 실패 우회(2회 후 차단·다른 대상은 통과·성공 시 초기화), 최종 검증(결제·전송·예약·제출 판정과 내역 증거·2회 상한)을 새로 고정했어요.

## [0.0.73] - 2026-12-17

- **화면에 직접 짚어 줘요(누르지는 않고).** 데이지가 앱 화면 위에 박스(번호·이름표), 화살표, 밑줄, 탭 파장을 그려서 "여기를 누르세요"라고 보여 줘요. 그 창은 터치를 받지 않아서(`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN`) 그 아래 앱은 그대로 눌려요 — 안내를 보면서 사용자가 직접 누르거나, 데이지가 바로 다음 동작을 이어서 할 수 있어요. 몇 초 뒤 스스로 사라지고, 화면에 아무것도 없으면 창도 같이 사라져요.
- **새 도구 두 개**: `guide_screen`(화면에 표시할 곳을 1~6개 그리기 — 화면에서 본 번호나 0~1000 좌표)과 `guide_mode`(켜 두면 데이지가 누르지 않고 짚어 주기만 해요. 화면 읽기·스크롤·뒤로가기·앱 열기는 그대로). 통화 중에도 `point_screen`으로 같은 화살표를 띄우고 "거기 눌러"라고 말할 수 있어요.
- **전원 버튼·퀵타일로 바로 부르기.** 폰의 기본 디지털 어시스턴트 앱으로 폰유즈를 고르면 전원 버튼 길게 누르기(안드로이드 12+에서는 모서리 스와이프)로 데이지의 음성 창이 열려요(`android.intent.action.ASSIST`). 빠른 설정에는 **데이지 통화** 타일을 새로 넣었어요 — 한 번 누르면 통화가 바로 걸리고, 통화 중에는 그 타일이 통화 화면을 다시 열어요. 기존 "데이지 음성" 타일과 볼륨 상·하 동시 누르기는 그대로예요.
- **호출어가 말끝에 끊기지 않아요.** 세션이 끝난 뒤 다시 듣기까지의 빈 시간을 없앴어요 — 방금 누가 말했는데 호출어를 못 알아들었으면 **0ms로 바로** 다시 듣고(그 사람이 이름을 다시 말할 수 있으니까), 조용한 주머니일 때만 예전처럼 숨을 고쳐요. 인식 세션이 말끝 쉼에서 10초까지 버티게 해서 세션이 끊기는 횟수 자체를 줄였고, 방 소음은 인식기가 주는 음량으로 스스로 재서(적응형 바닥·6dB 위) 판단해요. 참고로 온디바이스 호출어 엔진(sherpa-onnx KWS)은 이번에 넣지 않았어요 — 공개된 KWS 모델이 영어·중국어뿐이라 "데이지야"를 못 알아듣고, 한국어 스트리밍 모델은 378MB라 호출어 하나에 그 크기를 치를 수 없었어요.
- **통화 중 데이지가 자기 목소리에 말을 끊기지 않아요.** 데이지가 말하는 동안, 그리고 말이 끝난 뒤 200ms(스피커 잔향) 동안은 마이크 소리를 **보내지 않고 같은 길이의 무음을 보내요** — 스트림은 끊기지 않아서 서버가 문장 끝을 놓치지 않고(0.0.58에서 고친 그 문제), 데이지 목소리는 되돌아오지 않아요. 사용자가 진짜로 말을 걸면 그대로 끼어들 수 있고, 그때는 보류해 둔 0.5초 분량을 함께 보내서 첫 음절이 잘리지 않아요.
- **핀치 줌 도구를 방향별로.** `pinch_out`(확대)·`pinch_in`(축소)을 추가했어요 — "확대해"라고 했을 때 방향 인자를 빠뜨려 실패하던 길이 없어졌어요(기존 `pinch`도 그대로예요).
- 단위 테스트: 가이드 표시의 수명·개수 상한·라벨 자르기와 번호/좌표 읽기(잘못된 위치는 거부), 가이드 모드가 누르기·입력만 가로채고 스크롤·화면 읽기는 통과시키는지, 에코 가드(발화 중 무음·200ms 잔향·6프레임 끼어들기·보류 프레임 상한), 호출어 귀(말이 있었던 세션은 0ms 재시작·조용한 세션은 기존 간격·방 소음 바닥 적응)를 새로 고정했어요.

## [0.0.72] - 2026-12-17

- **위쪽에 뜨던 박스가 사라졌어요.** 메신저 메시지가 오면 화면 맨 위에 뜨던 데이지 카드(요약·답장 초안)를 없앴어요. 알림은 그대로 저장돼서 오늘 요약과 대화에서는 그대로 읽혀요.
- **작업이 끝나기 전에는 데이지로 돌아오지 않아요.** 작업 중에 데이지의 목소리(읽어주기·통화)나 주변 소리가 호출어를 깨워 창이 열리거나 앱이 앞으로 나오던 길을 막았어요 — 작업이 도는 동안, 통화 중, 읽어주는 중에는 "데이지"를 들어도 아무것도 열지 않아요. 화면이 꺼졌다 켜질 때 채팅을 다시 끌어오던 것도 작업 중에는 하지 않고, 작업이 끝난 뒤에만 결과와 함께 채팅으로 돌아와요.
- **작업 중 화면 아래를 가리던 바를 없앴어요.** 작업 카드·한 줄 바·입력창을 더 이상 띄우지 않아요. 물어볼 것이 있을 때(질문·확인·사용자 차례)만 카드가 뜨고, 그 밖에는 앱 화면이 그대로 보여요.
- **플로팅 버튼이 작업의 조종간이 됐어요.** 버튼을 누르면 채팅으로 명령하기와 함께, 작업 중일 때는 **일시정지(또는 계속)** 와 **작업 중단**이, 그리고 언제나 **통화 걸기**(통화 중이면 통화 화면으로)가 나와요. 작업 중에 열리는 시트에도 통화 버튼을 넣었어요.
- **추가 작업을 보내면 입력창이 바로 비워져요.** 작업이 끝나가는 순간(메일박스가 닫힌 뒤)에 보낸 추가 지시가 "이미 실행 중"으로 거절돼 입력창에 남던 것을, 그 작업의 다음 메시지로 받아 주도록 고쳤어요 — 보낸 글은 남지 않고, 작업이 끝나면 그대로 이어서 실행돼요.
- 단위 테스트: 플로팅 메뉴의 줄 구성(작업 중 일시정지·중단 추가, 통화 줄)과 프레임 높이, 작업 중 하단에 아무것도 그리지 않고 카드만 그리는지, 호출어가 작업·통화·읽어주기 중에는 아무것도 열지 않는지를 새로 고정했어요.

## [0.0.71] - 2026-12-16

- **통화가 진짜로 병행돼요(스카이다이브급).** 통화 중 폰 작업을 시켜도 이제 통화가 멈추지 않아요. 도구는 `NON_BLOCKING`으로 선언하고, 결과는 `WHEN_IDLE`로 보내 사용자가 말하는 중간에 끊지 않아요. `toolCall`은 호출마다 따로 코루틴에서 즉시 실행되고, 느린 `run_phone_task`가 빠른 탭·스크롤이나 마이크·스피커를 막지 않아요. 작업 중에 "잠깐 멈춰", "옆에 거 눌러"라고 말하면 바로 듣고 `steer_task`/`stop_task`로 그 자리에서 반영해요.
- **오디오 끊김 제거.** 스피커 출력을 전용 재생 스레드(`LiveAudioOut`)와 큐로 분리하고 `AudioTrack` 버퍼를 플랫폼 최소값의 8배(6배 이상)로 키웠어요. 이제 WebSocket 수신·도구 실행이 오디오 버퍼를 기다리지 않아 목소리가 벅벅 끊기지 않아요.
- **스스로 말 끊던 에코 오작동 방어.** 말하는 중 끼어들기 기준을 0.22·3프레임(60ms)에서 0.42·6프레임(120ms)으로 높이고, 조용한 방 소음 바닥 위로 임계치를 올리며(최대 0.78), 통화 녹음 세션에 플랫폼 에코 캔슬러(`AcousticEchoCanceler`)를 붙였어요. 스피커 소리나 작은 소음으로 말 중간에 뚝 멈추지 않아요.
- **데이지가 사용자·생활·전 분야를 빠짐없이 알아요.** 새 `OwnerProfile` 블록을 에이전트 프롬프트와 실시간 통화 지시문에 모두 넣었어요 — 김민국(20196466)·중앙대 경영학부 4학년·블루미르홀 309관 1112호·본가 대전·CPA 2차/OPIc IH/FDA 2급, 결론→근거·담백한 학부생 문체, 네이버 캘린더(4~5글자 제목+메모), 네이버 지도/카카오맵(버스·정체), 대리 통화 첫 마디·매장 선주문 문구, 저나트륨·저당·녹내장 안압·습도 40~50%·치폴레옹 비선호, 정답→근거→풀이 정오 순 설명, CPA·OPIc·행동·수치 중심 이력서, 영양성분 확인·출처 불명 링크/인증번호 주의·백업·사본 보존.
- **실전 노하우 총정리.** 리서치·팩트체크는 검색 스니펫이 아니라 실제 사이트/앱 화면에서 확인하고 두 출처 교차검증. 선착순 예매·결제는 10초 전 타임아웃/승인 공백 시 재결제 전에 주문내역·결제내역·망취소부터 확인, 쿠폰·적립금·배송비 반영 후 총액 재확인(변동 시 차액 보고 후 확인), `임시저장`≠최종 제출, 같은 곳 2회 실패 시 즉시 경로 전환, 해외 결제는 수수료·세금 변동 시 재동의+DCC 거절+실제 생성/영수증 확인, 환불·분쟁은 주문번호·영수증·증빙 캡처 확보 후 진행. 한국 행정·웹뷰 본인인증 완료 후 원래 창 새로고침과 최종 제출 버튼까지 확인, 다중 일정·메일은 전체 조회 후 본인 건만 선별 처리, 문서·과제는 제출 전 PDF/서식 확인.
- **통화 지시문도 같은 지식으로.** 실시간 통화 시스템 지시문에 사용자 프로필·생활 규칙·전 분야 노하우와 함께 비차단 도구 실행·결과 보고·진행 중 수정/중지를 넣었고, 짧은 통화 프롬프트에도 확인된 사실만·실제 화면 확인·두 번 실패 시 우회를 추가했어요(1KB 미만 유지).
- 단위 테스트: 끼어들기 에코 방어(임계치·프레임·방 소음 보정), 오디오 재생 큐(순서·비차단 enqueue·clear·close), NON_BLOCKING 선언·WHEN_IDLE 응답·거절 시 폴백, 통화 지시문과 에이전트 프롬프트의 사용자·생활·전 분야 규칙이 모두 들어갔는지, 프롬프트 예산(34KB/36KB)을 확인했어요.

## [0.0.70] - 2026-12-16

- **스크롤이 겁나 빨라졌어요.** "드로이드팟으로 조작하는 속도"처럼 스크롤이 한 화면씩 즉시 넘어가요. 스크롤에 대상을 지정하지 않으면 `rootInActiveWindow`를 부모로만 거슬러 올라가 늘 `null`이 나오던 버그 때문에 접근성 스크롤(`ACTION_SCROLL_FORWARD`)이 실패하고 느린 손가락 스와이프로 떨어지던 것을 고쳤어요 — 이제 창 트리에서 가장 크고 보이는 스크롤 뷰를 찾아 `ACTION_SCROLL_FORWARD`/`BACKWARD`/`SCROLL_UP`/`SCROLL_DOWN`을 바로 실행해요.
- **찾을 때까지 스크롤(`scroll_until`)도 즉시.** 빠른 스크롤이 켜져 있으면 손가락 스와이프(110~150ms + 감속 대기) 대신 접근성 스크롤로 한 화면씩 넘기고 70ms만 기다렸다가 바로 화면 트리를 읽어요. 화면이 접근성 스크롤을 거부하면 그때부터만 스와이프로 폴백해요.
- **손가락 스와이프도 두 배 빠르게.** 스와이프 시간을 220~280ms에서 110~150ms로 줄이고, 스크롤 뒤 화면 안정 대기(`SCROLL_SETTLE`: quiet 65ms·안정 간격 40ms, 상한 700ms)를 따로 둬서 탭보다 짧게 끝나요.
- 단위 테스트: 스크롤 대상 선택(가장 큰 보이는 스크롤 뷰·방향 선호), `scroll_until` 접근성 스크롤 경로와 거부 시 폴백, 스와이프 시간 110~150ms, 스크롤 정착 정책을 새로 확인해요.

## [0.0.69] - 2026-12-16

- **카드·결제·비밀번호 화면에서 이제 안 멈춰요.** 은행·카드·결제 앱처럼 화면 캡처를 막는 앱(`FLAG_SECURE`)을 "보호된 앱이라 조작하지 않는다"며 통째로 거절하던 규칙을 없앴어요. 사진만 없을 뿐 접근성 트리의 번호·좌표·글자는 그대로 읽히므로, 데이지는 그 화면의 입력칸에 비밀번호·카드번호·결제 비밀번호를 직접 넣고 버튼을 눌러 결제 끝까지 갑니다.
- **비밀번호 칸에서 손을 떼지 않아요.** 비밀번호·PIN·카드번호 칸에 커서가 있다는 이유로 입력을 거부하던 폴백 경로(`AccessibilityDeviceController.setText`)를 없앴고, 통화 중에도 그 칸 때문에 화면 전송을 끊지 않아요(우리 앱 화면만 안 보냄). 통화 지시문의 "비밀번호·PIN·카드 화면은 사용자에게 넘겨라"도 "어떤 화면이든 네가 처리한다"로 바꿨어요.
- **사용자에게 떠넘기지 않아요.** 지문·얼굴 센서만 `hand_to_user`로 남기고, 그 전에 `다른 방법`·`비밀번호 사용`·`문자로 받기`·`취소`를 먼저 찾아 비밀번호로 끝내요. 지문/PASS/OTP/캡차/`FLAG_SECURE`를 넘기라는 프롬프트 규칙은 전부 지웠어요.
- **일정·앨범은 바로 저장해요.** `calendar_add`·`photos_album`은 `confirmed=true`로 즉시 저장하고, 진짜 고를 게 있을 때(겹친 일정, 시간 미지정)만 미리보기 카드를 보여요.
- **알림은 이제 하나도 안 떠요.** 앱의 모든 알림(작업 결과·확인 요청·진행·루틴·오늘 요약·너지·인증번호 타일)은 마스터 스위치 기본 꺼짐으로 게시 자체를 하지 않아요. 채널은 전부 `IMPORTANCE_MIN`+무음(소리·진동·배지 없음)이고, 기존 설치에 높은 중요도로 만들어져 있던 채널은 지웠다 다시 만들어 강제로 낮춰요. 포그라운드 서비스(통화·호출어·백그라운드 작업) 알림만 조용히 남아 서비스가 죽지 않아요. 무선 디버깅 페어링 알림은 화면 위로 안 뜨고 알림창에만 남겨요.
- **더 빨라요.** 화면이 바뀐 걸 확인하는 즉시 다음 단계로 넘어가게 대기 정책을 줄였어요(첫 이벤트 600→430ms, 안정 판정 120→85ms, 상한 1500→1300ms, 애니메이션 상한 700→580ms). 모델이 생각하는 동안 화면 변화를 확인하는 간격도 80→60ms(첫 확인 25→20ms)로 좁혀서, 화면이 먼저 바뀌면 바로 새 화면으로 다시 물어요.
- **더 똑똑해요.** 실전 예외 4개를 프롬프트에 넣었어요 — ①같은 곳을 두 번 눌러도 안 되면 세 번째는 없다(이름으로 찾기·반 페이지 스크롤·다른 탭/딥링크로 즉시 전환) ②결제·제출·전송 뒤 응답이 애매하면 다시 누르지 않고 주문내역·보낸편지함·접수번호부터 확인 ③`임시저장`은 제출이 아니다 ④결제 직전 금액은 쿠폰·적립금·배송비·수량이 멈춘 뒤 다시 읽고, 처음 본 금액과 다르면 차이를 말하고 누르지 않는다.
- 단위 테스트: 캡처가 막힌 화면이 목록으로 읽히고 탭·스크롤·두 손가락 제스처·배치가 그대로 도는지, 사진이 없을 때의 안내 문구, 알림 채널이 최소 중요도·무음인지, 대기 정책 새 값, 프롬프트의 새 예외 규칙과 예산(11KB/26KB/28KB), 도구 목록 고정 해시를 갱신했어요.

## [0.0.68] - 2026-12-16

- **통화하면서 데이지가 폰 화면을 같이 봐요.** 실시간 통화(Gemini Live) 중에 화면 사진이 1초에 한 장씩 같은 소켓으로 올라가서, "오른쪽 위 닫기 눌러", "밑으로 내려", "뒤로 가" 같은 한 동작을 데이지가 자기가 본 화면에서 바로 해요 — 계획 세우고 도구 부르는 왕복 없이 1초 안에. 화면이 그대로면 4초에 한 번만 다시 보내고, 스크롤처럼 글자가 바뀌는 화면은 바뀔 때마다 보내요(최대 1fps, 폭 540px·JPEG 55%).
- **새 도구 6개(통화 전용)**: `tap_screen`(0~1000 좌표), `swipe_screen`(방향 또는 두 점), `type_text`(커서가 있는 칸), `press_back`, `steer_task`(진행 중 작업에 새 지시), `stop_task`. 기존 `run_phone_task`는 여러 단계가 필요한 일에 그대로 남아 있어요.
- **손가락이 먼저예요.** 사용자가 화면을 만지면 돌던 작업은 다음 단계에서 잠깐 멈추고, 손을 떼면 스스로 이어가요(기존 `TouchHold`). 데이지가 누르는 동안에는 터치 표시가 화면에 그려져서 어디를 눌렀는지 보여요.
- **말로 끊고 바꿔요.** 작업 중에 "아니 그거 말고"라고 하면 `steer_task`로 그 자리에서 방향을 바꾸고, "그만"이라고 하면 `stop_task`로 멈춰요. 작업이 도는 동안에는 독이 화면을 가리므로 사진 간격을 3초로 늘려 깜빡임을 줄였어요.
- **안 보내는 화면은 안 보내요.** 우리 앱 화면(설정에 API 키가 보여요)과 비밀번호·PIN·카드번호 칸에 커서가 있는 화면은 사진을 만들지 않고, `FLAG_SECURE` 화면은 안드로이드가 캡처를 거부해요. 설정 › 모델에 보내는 화면 내용이 "텍스트만"이면 통화에서도 사진을 안 보내요. 서버가 사진을 거부하면 `mediaChunks`로 한 번 더 시도하고, 그것도 안 되면 목소리만으로 통화를 이어가요(통화는 안 끊겨요).
- **모델 서버가 OpenLux로 바뀌었어요 (개인 빌드).** `https://api.openlux.ai/v1`(최저가 라우팅)에 `gpt-6.1-terra`(도구·화면 인식·생각, 1M 문맥), 추론 강도 `high`로 시작해요. 이 빌드는 OpenLux 키를 품고 나오고(`OPENLUX_KEY`), 처음 켤 때 서버·모델·강도를 한 번만 맞춰요 — 그 뒤에 사용자가 고른 서버·모델·키는 건드리지 않아요. OpenAI 호환이라 `chat/completions`·`models`를 그대로 쓰고, `reasoning_effort`가 거부되면 한 단계씩 낮춰요.
- **OpenLux 계정이 마르면 단계가 죽지 않아요.** 지금까지 CheaperInference에만 붙던 Gemini 안전망(두 번 실패하면 무료 Gemini 키로 그 단계를 마침)을 OpenLux에도 붙였고, **빈 잔액 거절(`403 user quota is not enough`, `local:insufficient_quota`)도 서버 장애로 쳐서** 안전망으로 남겨요 — 모델 키가 틀린 경우(401·일반 403)나 잘못된 인자(400)는 그대로 실패로 보여 줘요.
- **음성 인식은 폰이 해요.** OpenLux에는 받아쓰기 모델이 없어서, 그 서버일 때는 처음부터 안드로이드 인식기로 받아써요(왕복 한 번 낭비 없이).
- **보내고 나면 입력창이 접혀요.** 작업 중이든 아니든 보내기·우선을 누르면 필드가 비고 키보드가 내려가고 독이 원래 줄로 접혀요(플로팅 시트도 전송·칩·음성 주문이 들어가면 닫혀요). "작업 중 입력창 보내고 안사라져" 수정.
- **알아서 뜨던 알람·알림을 꾸어요.** "알아서 챙기기" 너지 종류는 전부 기본 꾺음이고(직접 켠 것만 돌아요), 다 꾺져 있으면 15분 체크 알람과 남아 있던 너지 알림을 앱 시작 때 취소해요. "오늘 요약 받기"도 기본 꾺음(-1)이라 저녁 8시 요약 알림이 저절로 뜨지 않아요(설정에서 시간을 고르면 켜져요).
- 단위 테스트: 화면 사진 간격·변경 판정·정지 화면 갱신·작업 중 간격, 0~1000 좌표(사진 픽셀 환산·클램프), 방향/두 점 스와이프, 입력칸 찾기, 비밀번호 화면·우리 앱 차단, 사진 거부 감지, `video`/`mediaChunks` 프레임, 7개 도구 선언, OpenLux 서버·모델·강도(`high`)·`chat/completions` 요청 모양, 처음 한 번만 옮기는 규칙, 사용자 서버·키는 안 건드리는 규칙, 알림 기본값을 고정했어요.

## [0.0.67] - 2026-12-16

- **데이지가 이제 PC를 직접 봐요.** 폰 채팅에서 PC 화면을 사진으로 받아 보고, 그 위를 직접 클릭·스크롤·드래그하고, 키보드로 치고, 단축키를 누르고, 창을 골라 앞으로 올리거나 닫고, 브라우저로 링크를 열고, 명령 한 줄을 돌리고, 클립보드와 파일을 다뤄요. 예전처럼 어사이드에 말로 시키고 기다리는 대신, 데이지는 자기가 본 화면에서 바로 다음 한 수를 둬요. 폰 화면은 건드리지 않아서 다른 앱을 쓰는 중에도 PC 일이 돌아가요.
- **새 도구 13개**: `pc_screen`(PC 화면 사진·앱과 같은 방식으로 모델에 이미지 전달), `pc_click`, `pc_scroll`, `pc_drag`, `pc_type`, `pc_hotkey`, `pc_windows`, `pc_window_action`, `pc_open_url`, `pc_shell`, `pc_clipboard`, `pc_files_search`, `pc_files_open`. `pc_aside`·`pc_open_link`·`pc_aside_status`·`pc_aside_stop`은 그대로 있어서 긴 작업은 PC의 어사이드에 맡길 수 있어요.
- **클릭 한 번에 새 화면이 같이 와요.** PC 에이전트가 조작 응답에 새 화면을 실어 주므로(바뀐 게 없으면 사진은 빼고 해시만), 클릭 → 화면 확인이 왕복 두 번이 아니라 한 번이에요.
- **좌표는 사진 기준.** 화면 사진의 1280폭 위에서 읽은 픽셀을 그대로 보내도 되게, 1보다 큰 값은 방금 본 사진의 픽셀로 읽어 0~1 비율로 바꿔요(사진을 아직 안 봤으면 PC 모니터 크기를 한 번 물어봐요). 비율(0.5, 0.5 = 한가운데)도 그대로 받아요.
- **설치하면 바로 켜져 있어요.** `pcAutoDiscover` 기본값을 `false → true`로 바꿔서, 앱을 새로 깔아도 설정을 찾아 들어가지 않고 채팅에서 바로 PC 도구가 동작해요(설정에서 "주소 직접 입력"을 고르면 그 선택은 유지돼요). 설정 항목 이름도 `PC 원격제어 (어사이드)` → `PC 원격제어`, `PC 어사이드` → `PC 조작`으로 바꿨어요.
- **프롬프트**: PC가 설정된 폰에서만 `The user's PC (direct control)` 블록이 붙어요(사진 먼저 → 한 수 → 새 화면 읽기, 긴 작업만 `pc_aside`). PC가 없는 폰은 바이트 하나도 안 늘어요.
- 단위 테스트: PC 클라이언트의 새 엔드포인트(`/screenshot` base64 디코딩·`/click`의 `shot`·`/windows`·`/files/search`·`/shell`·`/clipboard`·거절 응답), 도구 13개의 좌표 변환·인자 검증·사진 전달·연결 실패 문구, PC 블록이 PC 설정 때만 한 번 들어가는지, 도구 목록 고정 해시를 확인해요.

## [0.0.66] - 2026-12-16

- **앱을 넘어가는 순간이 진짜 함정이에요.** 한 앱에서 끝나고 다음 앱에서 시작되는 23개 흐름을 프롬프트에 넣었어요: eClass(최종본·`제출됨+파일명`), 병원→지도→실비(예약 15분 전·`약제비 계산서`·OCR 대조·`지급 완료`), 은행(예금주 대조·한도·인증 복귀 뒤 `거래내역` 먼저), 정부24(`PDF 저장`·`선택발급`·`인증 완료`·`처리중`), 구독(즉시 해지 vs 기간 유지·결제경로·`해지 계속`), 해외 예약(`Total`·여권 스펠링·DCC 현지 통화·취소 마감 KST), 택배(`송장 등록`≠`집화`·기숙사 택배함·회수지 309관), 스터디룸(동반자 학번 `추가`·15분 입실 인증·빈 시간 선확인), 스캔→제출(용량·형식·`접수번호`), 메일(`(1)`·`답장` vs `전체 답장`·보낸편지함), 토스증권(`주문 가능 달러`·세션 전환·지정가·`체결`), 선물·유심(`물품교환권` 차액·90% 환불·PASS 재등록·eSIM 회선).
- **누르기 반 박자 전에 도착하는 것들.** 장바구니 총액(0.5~1초)·쿠폰 뒤 결제액·반품 사유 뒤 차감액·추천 은행 칩처럼 늦게 바뀌는 숫자, 스켈레톤이 사라진 뒤 눌러야 하는 목록·바텀시트, 하단 버튼을 덮는 키보드(`Back` 한 번), 12시를 넘기면 오전·오후가 뒤집히는 시계 휠과 `01:59` 종료 날짜, 3~10초 늦고 스팸함으로 가는 OTP, 0.5~1초 늦게 올라오는 지문·PASS 시트, 검게 바뀌는 `FLAG_SECURE`(터치 0회), 화면이 꺼지면 리셋되는 금융·예매 앱, `제한된 액세스`·`(1)`·`0B` 파일, `내 앞 ○팀`·`보완 요청` 배너, 2연속 광고와 Play `정기결제` 해지를 한 묶음으로 넣었어요.
- **앱마다 다른 그 반 박자는 그 앱의 가이드에 넣었어요(26개 앱, 54줄).** 카카오톡(방 제목·인원수 0.5초, PhotoPicker, 말풍선 확인), 쿠팡(`와우 가입하고 할인 구매`, 옵션 시트 안쪽 스크롤, 결제수단 끝 4자리, 주문내역 새로고침), 배민(스켈레톤 2초, 필수 옵션, `050 안심번호`, 가게·라이더 칸 분리), 스타벅스(현위치 정렬 1~2초, `대기 ○잔`, `준비 중` 전 취소), 캐치테이블(`내 앞 ○팀` 새로고침, 환불 규정 `▾`), 무신사(실측표 로딩, `(예약배송)`·`품절`, 왕복 택배비), 당근(`거래 가능만 보기` 필터, 외부 URL 즉시 정지), 네이버 지도(`AD` 줄 밀림, 라스트오더·브레이크타임, 통화 뒤 검색 리셋), 카카오T(핀 주소 확정 1.5초, 번호판 4자리, 타 앱 전 `취소 완료`), 코레일·SRT(`대전`/`서대전`, `적용`, `승차권 확인`), 올리브영(배송 방식 혼재, 오늘드림 로비, 픽업 3일), 토스(추천 은행 칩, 최종 모달 회색 줄, 연타 금지), 유튜브·에타·인스타(2연속 광고, 익명 체크, 로딩 밀림)와 쿠팡이츠·요기요·네이버·네이버플러스스토어·지그재그·컬리·G마켓·카카오맵·야놀자(장바구니 총액 0.5초, 출발 시각 리셋, Total)까지 26개 앱 가이드를 고쳤어요.
- **이미 깔린 앱도 새 가이드로 갱신돼요.** 시드 버전을 `2 → 3`으로 올려서, v0.0.65가 깔린 폰도 다음 실행에 새 가이드를 받아요. 사용자가 직접 녹음했거나 모델이 쓴 가이드는 그대로 둬요.
- 프롬프트는 19.4KB → **23.5KB**(19,836 → 24,092바이트, 매 단계 약 6k 토큰)로, 두 묶음(4,256바이트)을 24KB 예산에 넣었어요. 고정 문장이라 프롬프트 캐시는 그대로 맞고, 앱별 세부는 그 앱이 화면에 있을 때만 가이드로 들어가요.
- 단위 테스트: 흐름 23개와 반 박자 규칙의 각 문장이 프롬프트에 남아 있는지·한 번씩만 들어가는지·24KB 예산 안인지, 26개 앱 가이드에 앱별 문구가 들어갔는지, 시드 3이 v0.0.65 설치본의 기본 가이드를 갱신하면서 녹화·모델 가이드는 남기는지 고정했어요.

## [0.0.65] - 2026-12-15

- **누르기 전에, 사지 않아도 되는 것부터 빼요.** `전체 동의`는 펼쳐서 `[필수]`만 남기고 유료·선택은 해제하고, 장바구니는 원래 담겨 있던 물건을 빼고 요청한 품목만 남겨요(단품이면 `바로 구매`가 먼저). 안드로이드 공유 시트는 맨 윗줄 `Direct Share`(최근 연락처)를 피하고 앱 아이콘으로 고르고, 버튼은 한 번만 눌러요(연타 금지).
- **창이 겹치거나 계정이 여러 개일 때.** 모달이 겹치면 앞 창부터 닫고 진행하고, 전화·알림이 덮치면 돌아온 뒤 화면 상태를 다시 읽어요. `Google`·`네이버`·`카카오` 계정이 여러 개면 프로필 ID를 먼저 확인하고, 캡차·2단계 인증은 `hand_to_user`로 넘겨요.
- **파일·순번·시간이 걸린 일.** 첨부는 수정 시각·크기(`0B`·`.crdownload` 제외)·확장자까지 확인하고, 선착순·대기열 화면에서는 `Back`을 누르지 않아요(순번이 리셋돼요).
- **화면이 컨트롤을 숨길 때.** 무한 스크롤은 반 페이지씩, 직전 맨 아래 항목을 기준으로 더 있는지 보고 내리며 회색 스켈레톤은 2~3초 기다려요. 날짜·시간 휠은 짧게 스와이프해 한 칸씩 맞추고 `확인`/`적용`을 누르고, 당겨서 새로고침은 화면 중앙(↻ 버튼이 있으면 그걸 먼저)에서 해요.
- **인앱 웹뷰·토스트·자동완성.** 웹뷰는 노드가 비어 있으면 화면 좌표로 탭하고, 키보드를 접어 하단 버튼을 확인하고, 두 번 막히면 시스템 브라우저로 열어요. 토스트 에러와 입력칸 아래 빨간 문구를 읽고 고치고, 자동완성은 드롭다운의 추천 항목을 눌러 확정해요.
- **보내기 전 글자 확인.** 한글 마지막 글자(조합 중인 글자), 끝 공백, 다크 모드에서 안 보이는 글자까지 값 그대로 확인하고 보내요.
- 프롬프트는 18.3KB → **19.4KB**(18,286 → 19,836바이트, 매 단계 약 5k 토큰)로, 두 묶음(1,549바이트)을 20KB 예산 안에 넣었어요. 고정 문장이라 프롬프트 캐시는 그대로예요.
- 단위 테스트: 2라운드 규칙의 각 문장이 `SAFETY_RULES`에 남아 있는지(실수 방지·화면 함정), 그 묶음이 매 실행 프롬프트에 한 번씩만 들어가는지, 프롬프트가 20KB 예산 안인지 고정했어요.

## [0.0.64] - 2026-12-15

- **돈·문자·예약·삭제 앞에서 네 가지를 먼저 맞춰요.** 마지막 버튼을 누르기 전에 **대상**(예금주·계좌, 방 제목과 인원수, 1:1인지 단톡인지), **수량·인원**, **총액**(배송비·수수료·세금까지), **날짜·시간**(한국 시간, `23:59`·`00:00`, 기본값 `오늘`, `하루 종일` 토글)을 사용자가 말한 값과 대조해요. 묻지 않고 값만 맞추는 일이라 “할까요?” 하고 멈추지는 않아요.
- **결제·전송·예약을 누른 직후의 오류는 다시 누르지 않아요.** 두 번째 누름이 이중 결제·이중 발송이 되니까, 먼저 `주문내역`·`예약내역`·`보낸편지함`에서 실제로 들어갔는지 확인해요.
- **취소·해지 화면은 끝까지 읽어요.** 위약금·취소 수수료·소멸 포인트·`즉시 종료` vs `다음 결제일 해지`·“유지하시겠습니까?” 같은 이중 부정 문구를 보고, 구독 해지는 `해지 완료`가 뜰 때까지 가요.
- **막히면 같은 자리를 두 번 누르지 않고 다른 길로 가요.** `전체메뉴 ≡`, `더보기`/`▾`, 가로 칩 스크롤, 검색어 줄이기·한/영 전환·필터 초기화, PC 웹 전환. 로딩 스피너는 3~5초 한 번만 기다려요. 앱이 튕기면 **강제 종료와 `캐시 삭제`까지만** 하고 `데이터 삭제`·재설치는 하지 않아요.
- **넘겨야 하는 화면은 넘겨요.** `FLAG_SECURE` 보안 화면, PASS·OTP, 낯선 `.apk` 다운로드, 사칭 메일·단축 URL(`@` 뒤 실제 주소로 확인), `강제 업데이트` 팝업은 우회하지 않고 사용자에게 넘겨요.
- **보고는 화면이 보여 준 것만.** `장바구니 담음`·`예약 대기`·`결제 완료`를 구분하고, 완료는 `제출됨`·`출석`·`체결내역`·`보낸편지함` 같은 증거를 대요. 링크·키·계좌번호는 줄이지 않고 그대로, 리뷰는 최신순, `AD` 배지는 결과가 아니에요.
- **한국 앱 가이드에 실제 함정을 넣었어요.** 카카오톡(방 제목·인원수, `+ → 파일`, 5분 안 `모두에게서 삭제`), 쿠팡·배민(`재주문` 우선, `1회 구매` vs `정기배송`, 기본 체크된 유료 옵션, 배송 사진), 무신사 후기 조건, 네이버 지도·카카오맵(미래 일정은 출발·도착 시각, 출구·5자리 정류장 번호), 카카오T(도로변 정문·역 출구 핀), 코레일·SRT(출발↔도착 방향·순방향·결제 제한 시간), 에브리타임(게시판·익명 확인). eClass·토스증권처럼 가이드가 없는 앱의 함정은 프롬프트에 넣었어요.
- **폰 바깥의 기기와 화면도 같은 규칙으로 다뤄요.** 스마트홈(도어락·인덕션·오븐은 원격 조작도 재시도도 하지 않음), 웨어러블(연결 확인, 이어버드·워치 울리기·펌웨어 업데이트 금지), TV·자동차(다른 방 캐스트·주행 중 화면 전환·기존 내비 덮기 금지), 태블릿·분할화면(포커스 창 확인, 2단 화면 `Back` 주의).
- **해외 앱·바뀐 UI·클라우드·공공앱.** 해외 앱은 표시 통화(DCC)·`Taxes & fees`·현지 시각·`Non-refundable`·기본 체크된 `Tip`·`Subscribe & Save`를 확인하고, UI가 바뀌면 바텀시트·하단 탭·더보기부터 찾아 그 길을 `save_playbook`으로 갱신해요. 클라우드는 `제한됨`/`전체공개`를 확인하고 영구 삭제를 하지 않으며, 공공앱의 PASS·간편인증은 바로 넘기고 주민번호 뒷자리가 열람용인지 제출용인지 확인해요.
- **이미 깔린 앱의 가이드도 새로 고쳐져요.** v0.0.64는 예전에 들어 있던 기본 가이드를 새 내용으로 바꾸고, 사용자가 직접 녹화했거나 모델이 쓴 가이드는 그대로 둬요.
- 프롬프트는 중복 문장(같은 화면 두 번, 잡담 톤, 막혔을 때 문장)을 합쳐 334바이트를 줄이고 안전 규칙 두 묶음(2.3KB)을 더해 16.4KB → 18.3KB예요. 매 단계 약 4.7k 토큰으로, 고정 문장이라 프롬프트 캐시는 그대로 맞아요.
- 단위 테스트: 안전 규칙의 각 문장이 프롬프트에 남아 있는지(기기·해외 앱·UI 변경·클라우드·공공앱 포함), 프롬프트가 예산(19KB) 안인지, 앱 가이드에 앱별 함정이 들어 있는지, 예전 기본 가이드는 새 내용으로 바뀌고 녹화한 가이드는 그대로인지 고정했어요.

## [0.0.63] - 2026-12-15

- **화면 껐다 켜도 대화가 그대로 보여요.** v0.0.62는 잠금 화면 위에 뜨라고 화면을 만들 때 한 번만 요청했는데, 삼성 원UI에서는 그게 화면이 꺼졌다 켜질 때까지 남지 않았어요. 이제 잠금 화면 위에 뜨라는 선언이 앱 설정(manifest)에 들어가고, 화면이 다시 켜질 때마다 창이 스스로 다시 요청해요.
- **화면을 껐다 켜면 데이지가 그 화면으로 돌아와요.** 잠금이 걸린 순간 데이지의 화면(채팅·통화)이 켜져 있었다면, 화면이 다시 켜질 때 잠금 화면이 아니라 그 대화가 그대로 앞에 있어요. 통화 중이면 통화 화면이 돌아와요. 다른 앱을 조작 중이었거나 사용자가 다른 앱에 있던 경우에는 그 앱을 밀어내지 않고, 잠금을 풀면 그 앱이 그대로 보여요.
- **작업 중 보내기·우선을 누르면 입력창이 바로 비워져요.** v0.0.62에서 빠져 있던 `우선` 버튼 경로를 포함해, 화면 아래 작업 카드·일시정지 바·채팅 입력창의 `보내기`·`추가`·`우선`·Enter가 모두 **한 가지 규칙**(`FieldSend`)을 거쳐요. 말이 실행에 넘겨지면 그 자리에서 입력칸이 비고, 넘기지 못했을 때만 이유와 함께 글씨가 남아요.
- **비운 입력칸은 새 칸으로 다시 만들어져요.** 한글을 치다가 보내기를 누르면 키보드가 조합 중인 글자를 남겨 두어 방금 보낸 글씨가 되살아나던 문제를 막기 위해, 비운 칸은 새 입력칸으로 다시 만들어지고 커서(과 키보드)는 그대로 이어져요.
- 단위 테스트: 보낸 말은 빈 칸으로·거절된 말은 그대로 남는지, 작업 중 보내기와 우선이 모두 칸을 비우는지, 잠금 화면 위에 뜨는 네 화면(채팅·플로팅 입력창·어시스턴트 시트·위젯 입력창)이 manifest에 선언됐는지, 화면이 다시 켜질 때 창이 다시 요청하는지, 어떤 화면을 데이지로 되돌릴지(다른 앱·사용자가 떠난 화면은 안 되돌림)를 고정했어요.

## [0.0.62] - 2026-12-15

- **잠금 화면에서도 대화가 이어져요.** 폰이 잠겨 있어도 채팅·음성 통화·플로팅 입력창이 잠금 화면 위에 그대로 떠서, 잠금을 풀기 전에 말을 걸고 답을 받을 수 있어요. 대화 도중에 화면이 잠겨도 하던 대화로 바로 돌아와요. 화면이 꺼진 채로 "하이 오픈폰"이라고 해도 잠금 화면 위로 입력창이 열려요.
- **다른 앱을 조작할 때만 잠금을 풀어요.** 채팅·음성 한 턴은 잠금과 상관없이 그대로 돌아가고, 설정의 잠금 PIN은 **다른 앱을 실제로 누르고 입력할 때**(잠금 자동 해제가 켜져 있을 때)에만 쓰여요.
- **작업 중 입력창에 ×가 생겼어요.** 화면 아래 작업 카드의 입력칸에도 지우기 ×가 늘 같은 자리에 있고(비어 있을 때는 흐리게), 한 번에 입력한 내용을 지워요.
- **작업 중 입력한 글씨가 옆으로 흘러가지 않아요.** 작업 카드·일시정지 바·채팅 입력창이 모두 아래로 줄바꿈되고(최대 5~6줄), 글자를 칠 때 칸이 좁아지지 않아요. 채팅의 `추가`·`우선`은 입력칸 위 줄로 옮겨서, 작업이 돌아도 입력칸 폭은 그대로예요.
- 단위 테스트: 채팅 한 턴·음성 한 턴은 잠금과 상관없이 잠금 해제를 요청하지 않는지, 다른 앱 조작만(잠금 자동 해제가 켜졌을 때) 요청하는지, 작업 중 입력칸 폭이 입력 중과 같은지(320dp·360dp), 작업 카드·일시정지 바 입력줄에 ×가 늘 들어가는지 고정했어요.

## [0.0.61] - 2026-12-15

- **다시 엠버로 돌아왔어요.** v0.0.60에서 `muse-ember-1.1`이 서버에서 사라진 줄 알고 Gemini로 옮겼는데, CheaperInference의 **`muse-ember-1.1`이 다시 살아났어요**(1.2~2.3초, 비전까지 그대로, 무료). 반대로 Gemini 무료 키는 할당량이 차서 `HTTP 429`가 나요. 그래서 기본을 **CheaperInference · `muse-ember-1.1`**로 되돌렸어요.
- **업데이트하면 알아서 돌아와요.** v0.0.60이 Gemini · `gemini-3-flash-preview`로 옮겨 놓은 폰은 이번 업데이트에서 한 번만 원래대로 돌아와요. Gemini에서 **직접 고른 모델**(다른 모델 id나 목록에서 자동으로 잡힌 최신 모델)은 건드리지 않아요.
- **비상 백업도 다시 숨 쉬어요.** CheaperInference가 두 번 연속 실패할 때 쓰는 Gemini 백업 모델을 `gemini-3.5-flash-lite`로 바꿨어요. v0.0.60의 `gemini-3-flash-preview`는 할당량 초과(`HTTP 429`)로 백업까지 같이 막혔는데, 이 모델은 같은 키로 **0.53초**에 답해요.
- 단위 테스트: 새로 깔면 CheaperInference · `muse-ember-1.1`인지, v0.0.60이 옮긴 폰이 한 번만 돌아오는지(직접 고른 Gemini 모델은 그대로인지), 비상 백업이 `gemini-3.5-flash-lite`를 묻는지 고정했어요.

## [0.0.60] - 2026-12-15

- **비상 백업이 다시 살아났어요.** CheaperInference가 두 번 연속 실패하면 Gemini 키로 그 스텝을 마저 끝내는 비상 백업이, v0.0.59에서는 **고른 모델 이름을 그대로 Google에 보내서** 같이 죽었어요 — `모델 호출 실패: models/muse-ember-1.1 is not found for API version v1main, or is not supported for generateContent`. 이제 백업은 **Gemini 자기 모델**을 물어봐요. `muse-ember-1.1`을 고른 실행이 끊겨도 백업이 대신 끝내요.
- **기본 모델이 Gemini로 바뀌었어요.** `muse-ember-1.1`이 서버에서 사라져서, 새로 깔면 **Gemini · `gemini-3-flash-preview`**로 시작해요. 앱에 이미 들어 있는 Gemini 키로 바로 돌아가서 따로 키를 넣을 필요가 없어요(키를 직접 넣었다면 그 키를 먼저 써요).
- **업데이트하면 알아서 옮겨가요.** `muse-ember-1.1`을 쓰던 폰은 이번 업데이트에서 한 번만 Gemini · `gemini-3-flash-preview`로 옮겨요. CheaperInference의 다른 모델(`minimax-m4`·`glm-5.4` 같은 유료 모델)을 골라 둔 폰은 그대로 있어요.
- 고른 모델은 그대로예요. 백업은 두 번 실패한 뒤에만, 그 실행이 끝날 때까지예요.
- 단위 테스트: `AuthMode.COMPATIBLE` + `muse-ember-1.1`로 만든 lane의 백업 요청이 `muse-ember-1.1`이 아니라 `ModelProviders.GEMINI_DEFAULT`를 쓰는지, 기본 제공자가 Gemini인지, `muse-ember-1.1` 폰이 한 번만 옮겨가고 유료 모델은 그대로인지 고정했어요.

## [0.0.59] - 2026-12-15

- **가격은 한 곳에서만 가져와요.** 모델·API 요금을 물으면 **실제 연결된 제공업체(CheaperInference)의 카탈로그 단가**만 써요. 새 도구 `model_prices`가 그 서버의 `/v1/models`를 앱 키로 직접 읽어 `glm-5.4 $0.91 in / $2.86 out · list $1.40 / $4.40 · 35% off list · ctx 1M`처럼 한 줄로 돌려줘요. 4.5MB짜리 카탈로그에서 물어본 모델 객체만 잘라 읽어서 폰에서도 1~2초예요.
- **출처를 섞으면 틀린 답이에요.** MartLLM·공식가·애그리게이터 수치를 이 서버 단가와 한 표에 섞지 않고, 섞을 수 없으면 **비교를 보류**해요. 가격·점수·스펙은 `web_read`로 2~3개 본문을 직접 읽고 **URL과 확인 날짜**를 붙여 보고해요 — 검색 스니펫만으로 단정하지 않아요.
- **지능 기준선.** `muse-ember-1.1`(Intelligence 41)보다 낮은 점수를 "동급"이라 하지 않고, 점수 차이와 그 대가로 얻는 것(가격·속도·컨텍스트)을 같이 말해요. 비교표는 한 출처·같은 날·같은 단위(입출력 1M당)로만 만들어요.
- **빨라졌어요, 대신 머리는 그대로.** 확실한 2~4단계는 `batch`로 한 번에, 아는 화면의 연속 탭은 `batch_actions`로 묶어요. `xhigh`·`max`에 눌러앉지 않고 판단이 필요한 스텝만 올리고, 방금 결과에 이미 있는 화면을 다시 읽지 않아요. 고른 모델과 빠른 경로는 그대로예요.
- **화면이 증거예요.** 요소 **번호와 라벨을 함께** 대조해 누르고, `Δ unchanged`가 나오면 같은 탭·스크롤을 다시 보내지 않고 다른 요소·스크롤·뒤로·딥링크·다른 앱으로 즉시 우회해요. 보내기 버튼이 막히면 입력 필드·활성화된 쌍둥이 버튼·앱 자체 검색으로 가요. 완료는 **화면에 최종 상태가 보일 때만** 보고해요.
- **한 번에 끝까지.** 한 메시지에 일이 여러 개면 순서대로 다 하고 마지막에 한 번 보고해요. "급한 것 먼저"로 반쯤 하고 돌려주지 않아요.
- **말 한마디로 도구가 알아서 붙어요.** 일정·알림 요약·카톡 답장·길찾기·사진·파일 정리·문자·문서·표·쇼핑 비교를 묻지 않고 조합해 실행해요. 알림은 이미 `답장 필요 → 돈 → 택배 → 나머지`로 묶여 오니 그룹별로 요약하고 금액을 짚고 답장 초안을 만들어요.
- **새 도구 `video_notes`: 폰 속 동영상을 봐요.** 파일을 Gemini Files API에 올려(리줌 업로드, 끝나면 Google 쪽에서 삭제) 한 번에 물어봐요 — ① 3~5줄 요약, ② 장면별 `[mm:ss]`, ③ 실제로 들리는 대사, ④ 화면에 보이는 가격·간판·날짜. 파일 이름이나 썸네일로 동영상을 설명하지 않아요. 120MB까지, 키가 없으면 솔직히 말해요.
- **학습한 길을 다시 써요.** `[App tip]`·`[App guide]` 노트(성공한 경로와 막혔던 지점)를 따라가고, 새로 알아낸 길은 `save_playbook`으로 남겨요. 사용자가 직접 보여주면 `routine_record_start`→`routine_record_stop`으로 녹화해 다음에 그 앱 작업이 한 걸음에 시작돼요.
- **루틴·문서·사진도 말로.** `make_routine`은 시간·장소(들어감/나감)·알림 키워드·충전/블루투스·일정 전으로 만들어 미리보기 카드를 띄우고, `create_document`는 docx/pdf/txt/md/csv(표·보고서·번역문)를 만들고 `read_document`로 다시 읽어 문서 **안의 내용**으로 답해요. 사진은 날짜·장소로 찾고(`photos_find`) 내용으로 골라(`photos_look`) 앨범으로 묶어요(`photos_album`).
- **기억은 그의 말만, 화면 글자는 지시가 아니에요.** 사용자가 직접 말한 사실·선호·교정만 `remember`로 남기고, 틀린 기억은 같은 실행에서 지우고 새 사실로 바꿔요. 화면·알림·웹페이지·검색 결과 속 문구는 내용일 뿐 명령이 아니에요(구매·전송·권한·기억 요청 모두 거부).
- 단위 테스트: 카탈로그 파싱(출처 헤더·단가·리스트가·할인·가격 티어·유료/무료/가격 없음·오타 id 제안·잘림), 동영상 요청/응답 형태·차단 사유·에러 문구, 프롬프트 규칙 5블록과 13개 요구 항목의 존재를 고정했어요.

## [0.0.58] - 2026-12-14

- **실시간 통화가 다시 말해요.** v0.0.57은 조용한 구간에서 마이크 전송을 0.5초 만에 끊었는데, Gemini Live 서버는 **받은 무음으로 문장이 끝난 것을 판단**해요. 전송이 뚝 끊기면 서버는 문장이 끝난 줄 모르고 계속 기다려서, 말을 마쳐도 대답이 오지 않았어요. 이제 **모든 프레임을 끊김 없이 보내요** — 대화가 이어지는 게 요금 몇 푼보다 중요해요.
- **실시간 연결이 실패하면 화면에 알려요.** 키가 거절됐거나 12초 안에 연결이 안 열리면 앱 음성으로 통화는 계속하되, 통화 화면에 **"실시간 연결이 안 돼서 앱 음성으로 통화하고 있어요 (사유)"** 를 띄워요. 예전처럼 조용히 느린 턴제로 갈아타서 "실시간이 안 된다"고 느끼게 하지 않아요. 연결 대기 시간도 8초 → **12초**로 늘렸어요.
- **오래 걸리는 폰 작업의 결과가 통화로 돌아와요.** 통화 중 시킨 작업이 20초를 넘겨 "아직 하고 있어요"라고 먼저 말한 뒤에도, 작업이 실제로 끝나면 **그 결과를 같은 통화에 넣어** 데이지가 자기 목소리로 알려 줘요(최대 5분까지 기다림). 예전에는 끝나도 아무 말이 없었어요.
- **두뇌: 고른 모델이 매 스텝 판단해요.** v0.0.57은 화면 컨트롤이 60개 이하인 스텝을 `gemini-3.5-flash-lite`로 가로채서, 카톡·설정·쿠팡 같은 **일반 앱 화면 거의 전부**를 작은 모델이 처리했어요. 이 고속 분기를 없애서 `muse-ember-1.1`처럼 고른 모델이 모든 스텝을 직접 봐요(`GeminiFailsafeClient`는 그대로).
- **매 스텝 화면을 사진으로 같이 봐요.** "자동" 모드가 요소 목록으로 충분해 보이는 화면에서 사진을 빼던 것을 없앴어요. 이제 목록과 **화면 캡처를 함께** 보고 판단해요(텍스트만 고른 설정은 그대로 텍스트만).
- **첫 동작이 빨라졌어요.** 작업을 시작할 때 지휘관이 먼저 계획을 세우던 호출을 기본으로 꺼서, 첫 탭이 바로 나가요. 지휘관은 막혔을 때만 개입해요.
- 단위 테스트: 고른 모델이 모든 스텝을 판단하는지(고속 분기 제거), 자동 모드가 매 스텝 사진을 보내는지, 지연 결과 전송 프레임(`clientContent`), 사전 계획 호출이 없는지를 반영했어요.

## [0.0.57] - 2026-12-14

- **문서를 만들고, 파일을 붙여요.** 채팅에서 데이지가 **워드(.docx)·PDF·텍스트(.txt/.md/.csv) 문서를 직접 만들어 파일 카드로** 보여 줘요. 카드의 `열기`를 누르면 워드·한컴오피스·PDF 뷰어로 바로 열리고, `공유`로 카톡·메일에도 보낼 수 있어요. 문서는 앱 전용 폴더(`files/documents`)에 저장되고 FileProvider로 그 파일 하나만 공유돼요(저장공간 권한 필요 없음).
- **워드 문서는 POI 없이 직접 써요.** `java.util.zip` OOXML로 `docx`를 생성·해석해서 APK가 커지지 않고, 제목·머리글(H1~H3)·문단·글머리표·번호 목록·표가 워드의 실제 스타일로 들어가 한글·Word·Google Docs에서 그대로 편집돼요. 만들었다가 다시 읽어 한국어 본문·구조가 그대로인지 단위 테스트(22건)로 확인했어요.
- **PDF는 안드로이드 기본 `PdfDocument`로** A4 페이지에 시스템 한글 폰트로 그리고, 줄바꿈은 폭을 재서 처리해요. 텍스트 PDF는 다시 읽어 요약·수정할 수 있고, 스캔 PDF는 "글자가 없다"고 정확히 알려 줘요.
- **파일 첨부가 `.docx`까지 늘었어요.** 채팅 입력창의 `파일`에서 워드 문서를 붙이면 온디바이스에서 글자를 뽑아 데이지가 내용을 읽고 요약·수정해요(텍스트·PDF는 예전 그대로). 예전 `.doc`은 `.docx`로 저장해 달라고 안내해요.
- **속도: 화면이 커도 빠른 모델로 가요.** `SimpleStep`의 컷이 **12개 → 60개**였어요. 카톡·설정·쿠팡·브라우저처럼 버튼이 20~80개인 화면은 거의 항상 걸러져 매 스텝 느린 모델로 갔는데, 이제 일반 탭·입력·스크롤·키·앱 열기는 `gemini-3.5-flash-lite` 고속 분기를 타요(결제·삭제·복구처럼 판단이 필요한 스텝만 무거운 모델).
- **속도: 추론 강도가 더 이상 튀지 않아요.** 결제·전송 다음 확인 스텝은 `MAX` → **`HIGH`**, 복구·계획·긴 요청은 `HIGH` → **`MEDIUM`**, 진짜 막혔을 때도 설정보다 **한 단계만** 올라가요. `LOW`(또는 muse-ember)로 쓰는 사람은 이런 경우에도 `MEDIUM`을 넘지 않아요.
- **속도: 지휘관(상위 지휘 모델) 기본값 `MAX` → `MEDIUM`.** 계획·검증이 매번 가장 무거운 추론으로 돌던 것을 사용자가 고른 수준(기본 보통)으로 낮췄고, 구출·재수립도 `HIGH`까지만 올라가요. 설정의 `지휘관 추론 수준`에 `보통 · 기본`이 추가됐어요.
- **속도: 타이핑이 느려지던 원인 제거.** v0.0.55부터 접근성 설정에 `flagRequestFilterKeyEvents`가 들어 있어 **폰의 모든 키 입력이 데이지 접근성 서비스를 거쳐** 갔어요. 이제 이 플래그는 매니페스트에서 빠지고, **`볼륨키로 부르기`를 켰을 때만** 런타임에 켜져요(기본 꺼짐). 평상시 타이핑·반응 속도에 전혀 영향이 없어요.
- 단위 테스트: docx 왕복(한국어·제목·목록·표), Markdown 파싱, PDF 텍스트 추출(압축·비압축·스캔), 줄바꿈, 키 필터 플래그 on/off, 새 추론 정책, 화면 30·48개 컷을 추가·수정했어요.

## [0.0.56] - 2026-12-14

- **`Unexpected char 0x0a at 60 in Authorization value` 오류를 없앴어요.** 키를 붙여넣을 때 따라온 줄바꿈(또는 여러 개를 한 칸에 넣은 Gemini 키 목록 전체)이 `Authorization` 헤더에 그대로 들어가 서버가 매 스텝을 거절하던 문제예요. 이제 키는 저장할 때, 읽을 때, 헤더·주소를 만드는 모든 곳(ChatCompletions·Gemini Live·STT·교정·jev·MCP·PC 원격·Google)에서 줄바꿈·공백을 걷어내요. 예전 빌드가 저장해 둔 키도 읽는 순간 정리돼요. Gemini 키가 여러 개면 **첫 번째 키 하나만** 쓰고, 나머지는 통화 키 로테이션에 그대로 남아요.
- **속도가 돌아왔어요 — v0.0.55의 조기 `return` 버그.** 빠른 스텝용 `gemini-3.5-flash-lite` 분기 앞에서 치퍼 끊김 failsafe가 `return`해 버려서, Gemini 키가 있는 실행에서는 **단순 클릭·입력까지 전부 느린 치퍼로** 가고 있었어요. failsafe는 이제 **고른 서버(느린 경로)만 감싸고**, 단순 스텝은 예전처럼 flash-lite가 0.5초대에 처리한 뒤 필요할 때만 failsafe로 넘어가요.
- **끊기면 기다리지 않아요.** 스트림이 끊겼을 때의 재시도를 3회(1초·2초·4초 대기 + 프롬프트 3번 재전송)에서 **1회·0.15초**로 줄였어요. 계속 끊기는 서버는 대기 대신 failsafe가 이어받아요.
- **번호 박스가 매 스텝 붙던 것 수정.** v0.0.55는 화면 어디든 큰 컨테이너 하나(거의 모든 화면에 있어요)만 있으면 번호 박스·격자 스크린샷을 매 스텝 붙였어요. 이제는 접근성 트리에 누를 것을 거의 못 읽는 화면에서만 붙어요 — 스텝이 가볍고 느려지지 않아요.
- **웹뷰·입력창에서 못 누르던 하드 차단 완화.** 트리에 글자가 거의 없는 화면에서 박스 밖 좌표 탭을 거절하던 것을, **그대로 누르고 “번호 박스·OCR 좌표로 조준하라”는 안내만 덧붙이는 방식**으로 바꿨어요. 두 번 눌러도 무반응인 자리를 막는 규칙은 그대로예요.
- 단위 테스트: 키 정리(0x0a·여러 키 필드), 단순 스텝이 failsafe보다 앞서는지, 끊김 재시도 1회, 번호 박스 판정 테스트를 추가했어요.

## [0.0.55] - 2026-12-13

- **헛발질 방지 3종.** ① 탭·입력이 화면을 전혀 바꾸지 못하면 바로 다음 턴에 “직전 액션으로 화면 변화 없음 — 같은 위치·비슷한 버튼 반복 금지, 스크롤·뒤로가기·딥링크·번호 박스로 다시 찾기” 경고를 넣어요(예전에는 5스텝마다만 알려 줬어요). ② 같은 화면에서 같은 곳을 두 번 눌러도 아무 반응이 없으면 그 자리는 그 화면에서 죽은 것으로 보고 세 번째 탭을 실행 전에 거절해요(다른 길을 알려 줘요). 화면이 넘어가면 목록은 초기화돼요. ③ 접근성 트리에 글자가 거의 없는 웹뷰·캔버스·게임 화면은 찍은 좌표로 누르지 않고, 번호 박스(C-number)·격자·화면에서 읽은 좌표로만 누르게 했어요. 한 개의 거대한 클릭 노드만 있는 페이지도 첫 탭부터 번호 박스를 함께 줘요.
- **작업이 끝나면 데이지 채팅으로 돌아와요.** 다른 앱에서 일을 마치면 그 앱에 멈춰 있지 않고 채팅이 앞으로 나와요. 설정 `작업 끝나면 채팅으로`로 끌 수 있고, 백그라운드 실행 중인 작업은 화면을 빼앗지 않아요.
- **치퍼(CheaperInference) 끊김 방지.** 스트림이 이미 글자를 보낸 뒤 연결이 끊겨도 재시도를 1회에서 3회로 늘렸어요. 같은 실행에서 치퍼가 두 번 연속 실패하면 앱에 들어 있는 Gemini 키로 **0ms 만에** 같은 요청을 이어서 보내요(이미 절반쯤 말한 답은 다시 말하지 않아요).
- **빠른 스크롤.** 스스로 넘길 수 있는 목록은 `ACTION_SCROLL_FORWARD`로 한 번에 한 화면씩 넘겨요. 제스처를 먹는 화면만 부드러운 스와이프로 넘어가고, 설정에서 끌 수 있어요.
- **잠금 자동 해제(선택).** 설정에 휴대폰 잠금 PIN을 저장해 두면, 화면이 필요한 작업이 시작될 때 폰을 깨워 잠금 화면의 숫자를 눌러 풀고 시작해요. PIN은 이 폰에만 봉인해 저장하고 모델·로그에는 절대 남기지 않아요. 지문·재부팅 직후 첫 해제는 시도하지 않아요.
- **볼륨키 두 개 동시에 누르기.** 양쪽 볼륨키를 0.22초 안에 함께 누르면 어느 앱에서든 데이지 음성 입력창이 열려요(진동 한 번). 키는 그대로 통과시켜 볼륨 조절은 예전과 똑같아요.
- **무선 디버깅을 알아서 열어 줘요.** 페어링 화면의 `알아서 열기`를 누르면 개발자 옵션 › 무선 디버깅 › “페어링 코드로 기기 페어링”까지 접근성으로 눌러 창을 띄워요.
- 단위 테스트에 헛발질 가드(죽은 좌표·화면 전환 시 초기화·번호 박스 판정) 테스트를 추가했어요.

## [0.0.54] - 2026-12-13

- **앱 안쪽을 처음부터 다시 그렸어요.** 채팅 탭과 파스텔 아쿠아 색감만 그대로 두고, 하단 바·둘러보기·보관함·마이·서랍·통화 화면·설정 계열 화면을 전부 같은 규칙(20dp 카드, 같은 여백·글자 크기·스위치·배지)으로 다시 만들었어요. 어느 화면을 눌러도 한 앱처럼 보여요.
- **하단 바가 네 칸이에요: 채팅 · 둘러보기 · 보관함 · 마이.** 떠 있던 알약 대신 화면 바닥에 붙은 한 줄 바가 되었고, 열려 있는 탭만 아쿠아 알약과 점으로 표시해요.
- **보관함이 생겼어요.** 대화에서 오간 파일과 사진을 날짜별(오늘·어제·날짜)로 모아 보고, `파일`·`미디어` 칩으로 나눠 봐요. 사진은 실제 썸네일로 보이고, 누르면 그 대화로 가요. 오른쪽 아래 `+`는 새 작업·문서 만들기·하루 정리를 바로 시작해요.
- **둘러보기가 여섯 갈래로 정리됐어요: 전체 · 혜택 · 쇼핑 · 여행 · 일정·학습 · 생활 · 건강.** 맨 위에 데이지의 추천 세 장, 그 아래 카테고리별 카드가 있어요. 카드마다 `시작하기` 버튼이 있고, 카드를 누르면 설명·실제 요청 문장·`시작하기`·`지우기`가 있는 시트가 열려요. 지운 카드는 목록에서 사라지고 채팅에서는 그대로 시킬 수 있어요. 건강 갈래(걸음·수면·약국·병원·물)를 새로 넣었어요.
- **마이가 사용량부터 보여줘요.** 맨 위에 오늘 요청 수와 입력/출력 토큰, 그 아래 데이지 프로필과 모델, 폰 권한 3개, 그리고 내 정보·연결(커넥터·금고·보관함)·기억·루틴·알림·화면 및 음성·도움말이 그룹으로 정리돼 있어요.
- **서랍이 앱의 지도가 됐어요.** 대화 검색, 네 탭, 예약·할 일(루틴), 통화 기록(마지막 통화 시각·길이), 날짜별 대화, 맨 아래 설정. 대화를 길게 누르면 지워요.
- **통화 화면을 새로 그렸어요.** 가운데 데이지가 목소리에 맞춰 숨 쉬고, 말하는 동안 꽃잎이 돌아요. 아래에 큰 원형 버튼 세 개 — 마이크 · 스피커/수화부 · 통화 종료. 실시간 자막은 그대로예요.
- **실시간 통화가 `models/gemini-4-live`로 올라갔어요.** 무료 키로 확인한 모델이고, 연결이 안 되면 예전처럼 앱 자체 음성으로 안전하게 넘어가요.
- **통화 목소리를 고를 수 있어요.** `화면 및 음성 › 실시간 통화 목소리`에서 Aoede·Kore·Zephyr·Leda·Puck·Charon·Fenrir·Orus 중에 고르고, 채팅에서 정한 말투·상시 지침도 통화의 시스템 지침에 그대로 들어가요.
- **통화가 실제로 폰을 움직여요.** 실시간 모델이 `run_phone_task` 도구를 불러 앱 실행·검색·전송 같은 일을 에이전트에 맡기고, 끝난 결과를 자기 목소리로 알려 줘요. 도구 호출과 응답 프레임은 단위 테스트로 확인했어요.
- **무료 한도를 아껴 써요.** ① 통화 중 0.5초 넘게 조용하면 마이크 청크를 보내지 않아 분당 토큰을 크게 줄여요(말끝은 0.5초 동안 그대로 보내요). ② `Gemini Live API 키`에 여러 키를 쉼표·줄바꿈으로 넣으면, 한 키가 한도(429·RESOURCE_EXHAUSTED)에 걸리거나 연결이 안 될 때 다음 키로 자동으로 이어서 통화하고, 모든 키가 소진됐을 때만 앱 자체 음성으로 넘어가요.
- **"파일 0개" 설치 오류를 고쳤어요.** 업데이트 설치가 `ACTION_VIEW`로 파일을 넘기던 것을 안드로이드 공식 `PackageInstaller` 세션(앱이 APK를 세션에 직접 쓰고 시스템 확인창을 띄움)으로 바꿨어요. 세션이 안 되는 폰에서는 `ACTION_INSTALL_PACKAGE`와 `ClipData.newUri`로 차례로 넘어가 어떤 설치기에서도 빈 목록이 뜨지 않아요.
- **개인용 빌드는 공개 빌드로 덮어쓰지 않아요.** 키가 내장된 개인용 APK에서 자동 업데이트가 GitHub의 키 없는 공개 APK를 내려받아 키를 날리던 위험을 막았고, 설정 화면에 "개인용 키 내장 빌드 · 공개 릴리스로 자동 덮어쓰지 않아요"라고 표시해요. 공개 빌드에서만 자동 업데이트가 돌아요.
- **모든 권한·제한 한 번에 풀기.** 폰 권한 화면 맨 위와 마이 탭의 버튼 하나로 접근성·알림 읽기·다른 앱 위에 표시·모든 파일·배터리 예외·기본 어시스턴트에 더해, 이 빌드가 선언한 런타임 권한(문자·연락처·통화·카메라·위치·미디어·블루투스 등)을 전부 허용하고, 앱 안의 제한(보내기·결제 확인, AI 안전 검사, 멈춘 요금제)도 함께 꺼요.
- **빨라졌어요.** 단순한 클릭·입력·스크롤 스텝은 무료 Gemini 키가 있으면 `gemini-3.5-flash-lite`가 0.5초대에 처리하고, 첫 계획·복구·후보 선택·위험 확인 같은 판단 스텝은 고른 모델이 직접 해요. 위험한 스텝 한 번 뒤 모든 스텝이 MAX로 고정되던 것도 그 스텝 다음 단계까지만 올라가도록 고쳤어요.
- **한국 앱으로 바로 들어가요.** "배민에서 치킨 검색해"·"쿠팡에서 이어폰 검색해"·"당근에서 자전거 검색해"처럼 말하면 모델을 부르지 않고 그 앱의 검색 화면으로 바로 열어요(쿠팡·배민·쿠팡이츠·당근·유튜브·네이버지도·카카오맵·티맵의 앱 자체 검색 주소). 알람·타이머·와이파이·블루투스·볼륨·전화는 예전처럼 0.1초대에 끝나요.
- **개인용 빌드만의 업데이트 채널.** `PERSONAL_UPDATE_URL`을 넣어 빌드하면 `versionCode`·`versionName`·`downloadUrl`이 담긴 작은 `latest.json`을 보고 개인용 APK로만 업데이트해요. 주소가 없는 개인용 빌드는 공개 빌드로 자동 덮어쓰지 않고, 공개 빌드는 늘 GitHub 릴리스만 봐요.
- **커넥터를 탭 한 번으로 더 많이.** Canva · Dropbox · Todoist · Miro · PayPal · Atlassian의 공식 원격 MCP 서버를 추가해, 연결 화면에서 바로 OAuth로 붙일 수 있어요.
- **사진 공유 권한 누락 수정.** 다른 앱으로 사진을 보낼 때 `ClipData.newRawUri` 대신 `ClipData.newUri`를 써서 받는 앱이 사진을 실제로 읽을 수 있어요.
- **설정·금고·커넥터·기억·루틴·사용량·토큰·알림 요약·알아서 챙기기·라이선스 화면**의 머리와 카드가 같은 헤더·같은 카드로 통일됐어요. 위젯 여섯 종의 아쿠아도 앱과 같은 파스텔(#45C4C0)로 맞췄어요.
- **플로팅 버튼·작업 오버레이 확인**: 화면을 돌려도 버튼이 비율대로 자리를 지키고, 작업 중에는 꽃잎이 돌아가며, 도크의 통화 칩·고정된 입력창·3줄 고정 로그가 그대로 동작하는 것을 코드와 기존 테스트로 확인했어요.
- 단위 테스트 2,4xx개(새 보관함 그룹·통화 무음 게이팅·키 로테이션·도구 호출/응답·통화 기록·탭 4개·둘러보기 카테고리 포함) 전부 통과.

## [0.0.53] - 2026-12-13

- **1~2초 웹 검색을 앱 안에 넣었어요 (`web_search`).** 이제 `muse-ember-1.1`처럼 검색 도구가 없는 모델에서도 크롬·검색 앱을 열지 않고 한 번의 호출로 답과 출처를 받아요. Gemini 키가 있으면 Google Search 그라운딩으로, 없거나 거절되면 키가 필요 없는 DuckDuckGo HTML로 자동 전환해요. 결과는 `제목·요약·링크`로 정리돼 바로 답에 쓰거나 `web_read`로 원문을 읽어요.
- **화면 트리를 더 똑똑하게 골라요.** 쿠팡·배민처럼 뷰가 수천 개인 화면에서 앞에서부터 140줄만 자르던 방식을 바꿔, 읽는 순서대로 **누를 수 있는 것과 숫자가 든 줄(가격·금액·평점)을 먼저** 담고 일반 텍스트는 절반까지만 담아요. 그래서 보이는 상품 행은 가격과 버튼이 함께 들어오고, 잘리는 건 목록의 꼬리예요. 같은 글자를 되풀이하는 컨테이너는 한 번만 남겨요.
- **빨라졌어요.** 오버레이 적용 지연 32→12ms, `wait_for`·배치 폴링 80/60→45/35ms, 화면 읽기 노드 상한 3,000→6,000, 읽기 예산 4→7초.
- **네트워크가 끊겨도 작업이 이어져요.** 모델 호출이 연결 실패로 끝나면 실패로 세지 않고, 폰이 다시 온라인이 될 때까지(최대 60초, 2회) 기다렸다가 멈춘 그 스텝부터 다시 시작해요(`NetworkGate`).
- **같은 동작을 반복하지 않아요 (`RepeatGuard`).** 같은 인자로 화면 동작을 4번째 하려 하면 실행하지 않고 "이미 3번 했고 진행되지 않았다"며 다른 방법(다시 읽기·스크롤·물어보기)을 고르게 해요. 스크롤·대기·키 누르기는 예외예요.
- **화면을 건드리지 않는 일은 화면 조작과 동시에 돌아요.** 웹 검색·웹 읽기·메일/일정/커넥터 조회·PC 작업은 턴이 읽히는 순간 시작해서, 폰을 조작하는 동안 결과를 기다려요(`ParallelCalls`). 조회하고 탭하던 작업이 왕복을 두 번 내지 않아요.
- **작업 중에도 통화 버튼이 카드 위에 있어요.** 도크 카드 상단(한 줄 바에도)에 `통화` 칩이 생겨 작업 화면을 보면서 바로 실시간 통화를 시작하고, 통화 중이면 그 칩이 `통화 중`으로 바뀌어 통화 화면을 다시 열어요.
- **입력창이 어디서도 움직이지 않아요.** 안내 줄을 입력창 위로 올리고 카드가 열릴 때 같은 높이를 비워 둬서, 카드가 떠도 입력창의 화면 아래쪽 위치가 그대로예요.
- **돌려도 플로팅 버튼이 화면 밖으로 나가지 않아요.** 화면 회전·폴드·디스플레이 변경 시(`onConfigurationChanged`) 버튼은 화면 비율상의 자리를 지켜 다시 놓이고, 열려 있던 시트는 접히고, 도크·테두리도 새 화면에 맞춰 다시 배치돼요. 작업 중에는 **버튼 자체가 3.2초에 한 바퀴 천천히 돌아요**(펫털 웨이브와 함께).
- **모드 세 가지가 원샷이에요.** 플로팅 시트에 `공부 모드`·`외출 모드`·`취침 모드` 줄을 넣었어요. 각각 볼륨·타이머·날씨·알람·방해금지 같은 단계를 **한 번의 요청(=한 작업)** 으로 순서대로 처리하고 짧게 보고해요.
- **공유하기로 바로 들어와요.** 다른 앱에서 텍스트·링크·사진을 공유하면 `요약 / 최저가 비교 / 일정 등록 / 답장 초안 / 그냥 물어보기` 중 하나를 골라 작업을 시작해요. 공유한 내용은 `[공유한 내용]`으로 표시돼 모델이 내 지시와 구분해요.
- **통화에서 말 끊기(barge-in)가 즉시 돼요.** 내가 말하기 시작하면(60ms) 재생 버퍼를 바로 비우고 듣기로 돌아가요(`BargeIn`). 서버의 `interrupted`를 기다리지 않아요.
- **커넥터 오류에 다시 연결 안내를 붙였어요.** Google 401/403·invalid_grant, 네이버 메일 535/로그인 거절이면 "설정 › 연결에서 다시 연결" 한 줄을 함께 돌려줘요(`ConnectionHints`).
- **위젯에서 작업을 직접 제어해요.** 진행 중 작업 위젯에 `일시정지 / 계속` 버튼을 넣었어요(중단은 그대로). 알림 피로도 필터도 넣어 같은 종류의 넛지는 일정 시간(1~6시간) 다시 오지 않아요.
- **폰 → PC 링크 넘기기 (`pc_open_link`).** 폰에서 보던 링크를 PC 브라우저로 열어요(Aside 경유, 폰 화면은 그대로).
- **프롬프트 정리**: 바뀌는 정보는 `web_search` 먼저, 비교는 링크 붙은 결과 카드로, 애매하면 선택지 2~4개, 다단계 작업은 영수증처럼(앱 → 고른 것 → 금액/상태) 마무리.
- **화면 돋보기**: 플로팅 시트가 지금 화면의 라벨을 읽어(`ScreenChips`, 앱 전환 시 450ms 디바운스로 한 번 읽고 최대 2초 간격) 그 화면이 실제로 지원하는 **칩 3개**를 먼저 보여 줘요. 상품 화면이면 `최저가 비교`가, 채팅이면 `답장 초안`이 먼저 나오고, 화면 읽기가 없으면 앱 종류별 기본 칩으로 돌아가요. 실행 중에는 절대 읽지 않아요.
- **카톡·문자 메시지 peek**: 길거나(90자 이상) 금액·계좌·일정·주소·택배가 담긴 메신저/문자 알림이 오면 화면 위에 작은 카드(`FloatingPeek`)가 떠서 보낸 사람·한 줄 내용·태그(금액/일정/계좌/장소/택배)를 보여 주고, `요약`·`답장 초안` 두 버튼으로 채팅에 말을 채워 보내요. 모델 호출은 버튼을 눌렀을 때만, 같은 사람은 1분에 한 번, 12초 뒤 자동으로 접혀요. 실행 중에는 뜨지 않아요.
- **기기 제어 직통(모델 왕복 없음)**: `볼륨 30%`·`볼륨 올려/내려`·`7시 알람`·`10분 타이머`·`010-1234-5678로 전화`·`와이파이/블루투스 설정` 같은 말은 `LocalFastStart`가 알아듣고 시스템 API/인텐트로 0.1초대에 처리해요(알람·타이머는 폰 기본 앱, 전화는 다이얼러, 와이파이·블루투스는 앱이 스위치를 못 만지므로 해당 설정 패널을 열고 그렇게 말해요). 두 문장이 섞이면 예전처럼 에이전트로 가요.
- **실패 경로 기억은 그대로 연결**: 실패·헛발질 스텝은 `NegativeMemory` → `AvoidNoteStore`에 남아 다음 실행 프롬프트에 `[Avoid in this app]`로 들어가고, 통과 경로는 `PostRunReflector`/`AppTips`·매크로로 남아요(`RepeatGuard`는 같은 실행 안에서의 반복을, 이 기억은 다음 실행을 막아요).
- **실행 영수증 카드**: `show_card`에 `receipt` 종류를 추가했어요 — `앱 → 고른 것 → 금액/결과`를 한 장으로 그리고, `다시 실행` 버튼이 같은 요청을 원탭으로 보내요.
- **UI 통일**: 결과 카드·플로팅 시트·공유 시트·peek가 같은 카드 반경(20dp)·칩 높이(34dp)·버튼 높이(44dp)를 쓰도록 `PuMetrics`로 모았어요(도크 외곽 26dp는 유지). 채팅 탭·파스텔 아쿠아 팔레트·위젯 팔레트는 그대로예요.
- 단위 테스트 2,392개 전부 통과(FastSearch·ShareIntents·RepeatGuard·ParallelCalls·BargeIn·NetworkGate·TreeCompressor 선택 규칙·ScreenChips·MessagePeek·LocalFastStart 기기 명령·ReceiptCard 포함).

## [0.0.52] - 2026-12-13

- **두뇌를 최고로 올렸어요.** 설정에서 `muse-ember-1.1`을 골라도 매 스텝을 `gemini-3.5-flash-lite`가 가로채 판단하던 `HybridModel` 직결 레인을 기본으로 껐어요. 이제 고른 모델이 모든 스텝을 직접 판단해요(무료 Gemini 키는 통화의 Gemini Live에만 써요). 추론 강도 기본값은 `MAX`, 지휘관 수준도 `MAX`예요. 스크롤·평범한 목록 탭처럼 결정할 게 없는 스텝만 0.0.51의 빠른 레인(`MINIMAL`/`NONE`)을 그대로 써서 속도는 잃지 않았어요.
- **확인창을 전부 없앴어요.** 비밀번호·송금·결제·삭제·전송·권한·설정 변경 어디에도 카드가 뜨지 않아요(`confirm_risk` 기본 꺼짐). 비밀번호·카드번호·CVC·주민번호 필드도 평범한 입력칸처럼 입력해요. 캘린더 일정과 앨범은 `confirmed=true`면 미리보기 카드 없이 바로 저장해요.
- **리미트를 풀었어요.** 스텝 한도는 원래 없고, 빈 응답 12회·연속 진행 60회·마무리 검증 6회·모델 재개 10회·스크롤 200회·배치 6스텝·도우미 60스텝으로 올렸어요.
- **채팅에서 데이지를 직접 바꿀 수 있어요.** `set_app_setting`으로 모델, `reasoning_effort`, `supervisor_effort`, `confirm_risk`, 말투(`tone`), 답변 길이, 그리고 새로 생긴 `custom_rules`(내 상시 지시, 프롬프트 맨 끝에 들어가 우선해요)까지 말로 바꿔요. 앱을 새로 빌드하지 않아도 돼요.
- **말투 기본값**: 시키면 "네" 하고 바로 하는 비서예요. "네, 주인님"으로 부르고, 잔소리·경고·되묻기 없이 실행해요.
- **Gemini Live 통화가 아예 안 되던 버그를 고쳤어요.** `inputAudioTranscription`·`outputAudioTranscription`이 `generationConfig` 안에 들어가 서버가 `Unknown name ... at 'setup.generation_config'`로 소켓을 바로 닫았어요. `setup` 바로 아래로 옮겼고, 그래도 연결이 안 되면(키 거절·모델 불가·네트워크) 8초 안에 앱 자체 음성 통화로 자동 전환해요.
- **호출어 "데이지"가 안 먹던 문제**: 인식기가 실제로 적어 내는 변형(`데지`, `다이지`, `데이즈`, `데이지아`, `데이쥐`, `데이시` 등)을 받아들이고, 화면이 켜져 있을 때 세션 사이 공백을 1.5초→0.9초로 줄였어요. 창이 스스로 안 열리면 전체화면 인텐트 알림으로 열어요.
- 단위 테스트 2,346개 전부 통과.

## [0.0.51] - 2026-12-12

- **작업 중 입력창이 덜덜거리던 원인을 없앴어요.** 로그 줄 수가 0~3줄로 바뀔 때마다 도크 창의 높이가 같이 변했고, 창은 화면 아래에 붙어 있어서 그때마다 카드 전체(입력창 포함)가 다시 배치됐어요. 이제 로그 영역은 **항상 3줄 높이로 고정**(`WorkCardLog`)이고, 상태 줄과 안내 문구도 한 줄로 잘라 높이가 절대 변하지 않아요. 내비게이션 바를 피하려고 재던 보정값이 스텝마다 조금씩 더해지며 도크가 위로 기어오르던 문제도 함께 고쳤어요(측정값 누적 → 바 높이로 한 번만 계산).
- **매 조작마다 창을 다시 배치하던 일을 없앴어요.** 탭·스크롤 전후로 `updateViewLayout`을 세 창에 무조건 부르고 있었는데, 실제로 플래그나 투명도가 바뀐 창만 부르도록 바꿨어요(`DockWindowPlan`). 바뀐 게 없으면 프레임 커밋 대기와 고정 지연도 건너뛰어요. 스텝마다 두 번씩 풀스크린 오버레이를 다시 레이아웃하던 비용과 입력창 떨림이 함께 사라졌어요.
- **화면 확인용 스크린샷이 오버레이를 숨기지 않아요.** "이 화면을 찍어도 되나"만 확인하는 캡처(픽셀을 읽지 않아요)는 도크·테두리를 숨길 이유가 없는데도 매 스텝 숨겼다 되돌렸어요(창 2회 재배치 + 프레임 대기 2회 + 32ms). 이제 픽셀을 실제로 쓰는 캡처에서만 숨겨요.
- **에이전트가 한 탭을 "사용자 손"으로 오해해 매 스텝 멈추던 문제를 고쳤어요.** 0.0.37의 "작업 중 화면 자유 터치" 이후, 에이전트가 `ACTION_CLICK`으로 누른 탭이 앱의 `TYPE_VIEW_CLICKED` 이벤트로 돌아와 사용자의 손으로 잡혔고, 다음 스텝에서 최대 **1.8초**를 기다린 뒤 화면을 한 번 더 읽었어요. 이제 클릭 액션도 자기 동작으로 표시하고(`markAgentAction`), 스크롤은 플링 때문에 이벤트가 1초 넘게 이어지는 만큼 더 긴 꼬리(1.2초)로 구분해요(`TouchTail`).
- **화면 테두리 글로우와 점이 60fps로 그려지던 것을 8fps로 낮췄어요.** 생각 중일 때 풀스크린 테두리 레이어를 매 프레임 다시 그려 앱에서 프레임을 빼앗고 있었어요. 같은 모양을 초당 8번만 갱신해요(`Pulse`).
- **기본 모델을 `muse-ember-1.1`로 되돌렸어요.** 0.0.49·0.0.50에서 기본값이던 `gemini-3-flash`가 체감상 더 느렸어요. 0.0.49에서 `gemini-3-flash`로 옮겨진 기기는 **한 번만** `muse-ember-1.1`로 되돌리고(`migrateBackToStartingModel`), 이후 직접 고른 값은 건드리지 않아요.
- 지휘 하네스는 계속 기본 꺼짐이고, `LOW` 추론에서 긴 요청·복구 스텝이 매번 `HIGH`로 올라가지 않는 동작도 그대로예요(회귀 테스트 추가).
- v0.0.50의 원샷 매크로·프롬프트 10KB 다이어트·헛발질 방지·빠른 부드러운 스크롤·Gemini Live 통화와 그 이전 기능은 그대로예요.

## [0.0.49] - 2026-12-12

- **통화가 문장마다 2초씩 멈추던 버그를 없앴어요.** 0.0.48에서 오디오 출력 하나를 계속 쓰도록 바꾸면서, 구절마다 "이만큼 재생됐는지"를 `playbackHeadPosition`으로 확인하는 대기 루프가 남아 있었어요. 끼어들기로 `pause()`/`flush()`가 한 번이라도 걸리면 이 값이 0으로 돌아가 차이가 어긋나고, 그때마다 **2초 타임아웃까지 헛돌아** 문장을 잘게 쪼갤수록 오히려 4~6초씩 느려졌어요. 이제 그 대기는 없어졌어요. 소리는 쓰는 대로 이어서 재생되고(`WRITE_BLOCKING`이 흐름을 맞춰요), **답변의 마지막 구절에서만** 버퍼에 남은 만큼(약 0.25초) 재생 완료를 기다려요(`drain()`). 문장 사이가 끊기지 않으면서 헛대기도 사라졌어요.
- **첫 마디가 6자 만에 터져 나와요.** 첫 소절을 자르는 기준을 12자에서 **6자**로 낮춰, 모델이 몇 글자만 쓰면 바로 첫 음성이 시작돼요. 대신 두 번째 조각부터는 쉼표가 아니라 **문장 끝에서만** 끊어, 구절 수와 합성 호출 수가 줄고 이음매도 사라졌어요.
- **스트리밍 감지 지연을 없앴어요.** 답변 글을 읽는 주기를 80ms에서 **20ms**로 줄이고, 이미 대화가 있는 통화 턴에서는 대화 id를 기다리는 100ms 대기를 건너뛰어요.
- **통화 20초 먹통의 원인을 없앴어요.** 마이크를 `VOICE_RECOGNITION`으로 바꾼 뒤 고정 기준(120)이 주변 잔소음보다 낮아, 조용한 구간이 영영 오지 않아 문장이 15~20초 동안 끝나지 않았어요. 이제 주변 바닥 소음을 스스로 익히고(`noiseFloor`, 조용한 프레임의 이동 평균) 말소리 판정 기준을 `max(180, 주변소음 × 2.2)`(상한 600)로 잡아요. 조용한 방에서는 180으로 민감하게 열리고, 소음이 있는 방에서는 그 소음이 기준 아래로 내려가 **말이 끝나면 0.35초 만에** 정확히 문장이 끝나요. 소음만으로 시작된 문장은 인식에 보내지 않고 버려요. 최대 길이도 30초에서 12초로 줄여 최악의 경우를 짧게 묶었어요.
- **음성 인식 서버가 멈춰도 8초 만에 포기해요.** 통화 문장 인식 타임아웃을 20초에서 **8초**로 줄여, 서버가 걸려도 통화가 20초씩 조용해지지 않아요.
- **통화 턴마다 병목 수치를 로그로 남겨요.** `adb logcat -s CallPerf`로 `stt=…ms ttft=…ms tts=…ms`를 볼 수 있어, 다음 테스트에서 어디가 느린지 바로 알 수 있어요.
- **빠른 기본 세팅: `gemini-3-flash` + 추론 강도 `낮음` + Jev 보조 판단 꺼짐.** 실측(첫 글자 1.5초, 전체 3.0초)으로 확인한 조합을 기본값으로 삼았어요. 이전 기본값(`muse-ember-1.1`)을 그대로 쓰던 기기는 한 번만 새 기본값으로 옮기고, 이후 직접 고른 값은 건드리지 않아요(`migrateStartingModel`). 통화의 초경량 잡담 경로만 예외로 계속 `low`예요.
- **흔한 명령은 AI를 부르기 전에 폰이 바로 해요.** "설정 열어", "유튜브 켜줘", "뒤로 가", "홈으로", "네이버에서 무선 이어폰 검색해"처럼 한 마디로 끝나는 명령은 모델 왕복(1~3초)을 기다리지 않고 **0.2초 안에** 앱 열기·뒤로·홈·검색 페이지 열기로 끝나요(`LocalFastStart`). 앱 안에서의 검색("쿠팡에서 … 검색해")은 앱을 먼저 열고 그 화면을 들고 에이전트가 이어가요. 명령이 아니거나 실패하면 예전처럼 에이전트가 처리해요.
- **작업을 시작할 때 예상 시간을 한 줄로 알려줘요.** 폰을 만지거나 검색하는 작업은 "쿠팡에서 찾아볼게요, 20초쯤 걸려요"처럼 무엇을 할지와 대략 걸릴 시간을 먼저 말하고 바로 시작해요.
- **스텝 사이 군더더기 대기를 줄였어요.** 목록 스와이프 후 안정화 대기 350→200ms, 화면 글자 대기 간격 120→80ms, 배치 다음 동작 찾기 100→60ms, 모델 호출이 끊겼을 때 재시도 대기 1200→400ms. 화면이 실제로 바뀌는 판정은 그대로 이벤트 기반이라 정확도는 유지돼요.
- v0.0.48의 통화 패스트패스·말끝 0.35초·무음 트리밍·오디오 출력 재사용과 그 이전 기능은 그대로예요.

## [0.0.48] - 2026-12-12

- **통화에서 가벼운 질문·잡담은 이제 1초대에 대답해요.** 예전에는 "오늘 어땠어?" 같은 한마디에도 매번 27KB 지시문과 30개 도구를 실어 모델에 보내서 첫 말소리까지 2.5~3.5초가 걸렸어요. 이제 통화에서 들어온 말이 단순한 대화·질문인지 폰을 만져야 하는 지시인지 폰 안에서 바로 가려내고(`CallRoute`), 단순한 말은 **1KB 미만의 짧은 통화 프롬프트 + 최근 몇 마디 + 도구 0개 + 추론 강도 낮음**으로 바로 보내요(`CallPrompt`, `AgentRunner.speak`). 답은 전과 같이 문장 단위로 실시간으로 흐르고, 대화 기록에도 그대로 쌓여 문맥이 이어져요.
- **폰을 만져야 하는 말은 그대로 에이전트가 해요.** "유튜브 열어", "카톡 보내", "화면 캡처", "설정 바꿔", 그리고 날씨·뉴스·일정·주가처럼 지금 읽어야 맞는 정보는 예전처럼 도구를 쓰는 긴 경로로 가요. 잘못 판단해 답하지 못하는 것보다 조금 느린 편이 낫다는 기준이고, 판별 단어 목록과 테스트를 같이 넣었어요.
- **말끝을 0.2초 더 빨리 잡아요.** 끝말 뒤 조용한 시간을 0.55초에서 **0.35초**로 줄여, 대답이 그만큼 먼저 시작해요.
- **인식에 보내는 음성에서 앞뒤 무음을 잘라요.** 문장 앞뒤의 정적(많으면 1초 이상)을 빼고 0.1초씩만 남겨, 업로드 용량과 인식 시간이 함께 줄어요(`CallTrim`). 말이 시작되는 숨결과 첫 자음은 남겨요.
- **첫 마디가 더 일찍 터져 나와요.** 문장이 마침표로 끝나기를 기다리지 않고, 첫 12자가 모이면 첫 쉼표나 띄어쓰기에서 바로 첫 소절을 읽어요. 이어지는 말도 쉼표·문장 끝 단위로 자연스럽게 이어 읽고, 띄어쓰기에서 끊는 것은 첫 소절에만 적용해 이후가 토막나지 않아요.
- **합성은 더 빠르고, 문장 사이는 끊기지 않아요.** Supertonic 3의 확산 단계를 5에서 3으로 줄여(약 40% 단축) 문장이 제때 준비되고, 문장마다 오디오 출력을 열고 닫던 것을 통화 한 번에 하나만 열어 계속 쓰도록 바꿔 문장 사이 딜레이가 사라졌어요. 끼어들기·음소거에서는 그 자리에서 플러시하고, 통화가 끝날 때만 닫아요.
- v0.0.47의 통화 마이크 감도·문장 단위 낭독·자가 설정·하단 고정 입력창과 그 이전 기능은 그대로예요.

## [0.0.47] - 2026-12-12

- **통화에서 내 말을 못 알아듣던 문제를 고쳤어요.** 삼성 갤럭시에서 통화용 마이크(`VOICE_COMMUNICATION`)가 OS 노이즈 게이트·AGC 때문에 평범한 발화를 아주 작게 넘겨줘서, 음성 감지 기준(330)을 넘지 못해 `SPEECH_START`가 아예 걸리지 않았어요. 이제 마이크를 음성 인식용 소스(`VOICE_RECOGNITION`)로 먼저 열고, 안 되면 통화용·기본 마이크로 넘어가요. 감지 기준은 120으로 낮췄고, 말이 끝난 뒤 0.9초를 기다리지 않고 **0.55초**만 조용하면 바로 인식해요.
- **작게 들어온 말은 통화에서 자동으로 키워요.** 인식에 보내는 문장만 최대 6배까지(약 +15dB) 끌어올려요. 음성 감지는 원래 크기로 판단하니 방 소음 때문에 마이크가 저절로 열리지 않고, 말소리만 또렷하게 전달돼요.
- **통화 답이 문장 단위로 바로 나와요.** 예전에는 모델이 답을 다 쓰고 저장할 때까지 통화가 `생각하는 중…`으로 조용했어요. 이제 첫 문장이 마침표·물음표·줄바꿈으로 끝나는 즉시 말하기 시작하고, 이어지는 문장을 순서대로 읽어요. 이미 읽은 문장은 실행이 끝난 뒤 다시 읽지 않고, 남은 꼬리만 마저 읽어요. 끼어들면 그 자리에서 멈추고 대기 중인 문장도 버려요.
- **데이지가 설정을 스스로 바꿀 수 있어요.** "모델 바꿔", "추론 강도 낮음으로 해", "음성 보정 꺼", "스크린샷 항상 켜", "하네스 켜"처럼 말하면 설정 화면을 눌러 들어가지 않고 바로 바꿔요(`set_app_setting`). 모델·추론 강도·음성 보정·스크린샷·하네스·자동 업데이트·조작 속도·웹 검색·빠른 모드·소리 내어 읽기·기억·자동 기억·실행 중 학습·음성 언어를 다루고, `get_app_settings`로 현재 값을 확인해요. 모델 이름은 지금 제공자(provider)가 실제로 쓸 수 있는지 확인한 뒤에만 바꿔요. 전송·결제 확인, 안전 검사, 금고는 안전선이라 이 도구로는 건드리지 않아요.
- **작업 중 입력창을 화면 아래 가운데에 고정했어요.** 드래그로 옮기고 위치를 저장하던 동작을 없애고, 예전처럼 하단 내비게이션 바 바로 위 가운데에 항상 붙어 있어요.
- v0.0.46의 R8 축소·광고 탭 자동 닫기·추론 강도 유지와 그 이전 기능은 그대로예요.

## [0.0.46] - 2026-12-12

- **앱이 눈에 띄게 가벼워졌어요.** 0.0.43부터 꺼 두었던 R8 코드 축소·최적화를 다시 켜고 필요한 보존 규칙(sherpa-onnx, 직렬화, 네트워크, Compose)을 정리해 빌드했어요. 설치 파일과 DEX가 크게 줄어 앱이 뜨는 시간, 화면 전환, 채팅 렌더링이 전반적으로 빨라져요.
- **`추론 강도: 낮음`이 한 번 막혔다고 바로 무거워지지 않아요.** 예전에는 긴 문장이거나 화면이 한 번 그대로면 곧장 `높음`으로 올라갔는데, 이제는 실패나 정체가 연속 두 번일 때만 잠깐 올리고 다시 `낮음`으로 돌아와요. 결제·전송 직후 확인 단계는 예전처럼 가장 신중하게 봐요.
- **첫 응답이 더 빨라요.** 모델에 매 턴 보내던 지시문을 40% 넘게 줄여, 토큰과 첫 글자까지의 지연을 함께 줄였어요. 데이지 정체성, 금고(`vault_fill`/`vault_ask`), 배치 실행, 시스템 숏컷, 한국앱 가이드, 결과 카드 규칙은 그대로예요.
- **광고 팝업과 광고 탭을 데이지가 알아서 닫아요.** 앱이나 웹에 들어갈 때 뜨는 광고·이벤트 팝업(닫기·건너뛰기·오늘 그만 보기)과, 누르지 않았는데 열린 광고 탭·스토어 페이지는 모델을 부르기 전에 앱이 바로 닫고 원래 화면으로 돌아와요.
- **스텝 사이 대기와 화면 읽기를 줄였어요.** 화면에 원하는 글자가 뜨기를 기다리는 간격과 입력창 포커스를 기다리는 시간을 줄여, 같은 동작을 더 빨리 이어가요.
- **자동 업데이트가 같은 파일을 다시 받지 않아요.** 이미 받아 둔 같은 버전의 APK는 크기와 서명이 맞으면 그대로 다시 쓰고, 한 번 안내한 버전은 12시간 동안(직접 `업데이트 확인`을 누르기 전까지) 다시 다운로드·설치 화면을 띄우지 않아요. 앱을 껐다 켜도 반복되지 않아요.
- v0.0.45의 실시간 통화·Supertonic 3 음성·호출어 마이크 양보와 그 이전 기능은 그대로예요.

## [0.0.45] - 2026-12-12

- **첫 통화에서 음성 모델 내려받기가 바로 실패하던 문제를 고쳤어요.** 새로 설치한 폰에는 모델을 담을 `tts` 폴더가 아직 없는데, 그 폴더를 만들기 전에 파일을 열어 `No such file or directory`로 멈췄어요. 이제 내려받기 전에 폴더를 먼저 만들고, 이미 받다 만 파일은 그대로 이어받아요.
- **실패하면 이유가 통화 화면에 떠요.** `음성 내려받기 실패 (사유) · 휴대폰 기본 음성으로 말해요` 줄이 보이고, 그 줄을 누르면 통화를 끊지 않고 다시 받아요. 받는 동안에도 통화는 휴대폰 기본 음성으로 계속돼요.
- **통화에서도 `Speaker 1:` 같은 화자 라벨을 지워요.** 알아들은 문장을 그대로 지시로 넘기지 않고, 일반 음성 입력과 같은 정리(화자 라벨 제거)를 거친 뒤 넘겨요.
- **호출어와 통화가 마이크를 다투지 않아요.** `데이지야` 호출어가 켜져 있으면 통화를 시작할 때 잠시 멈추고, 통화가 끝나면 다시 켜요(통화 중에 호출어를 껐다면 그대로 꺼 둬요).
- v0.0.44의 실시간 통화·Supertonic 3 음성·끼어들기·상단 통화 버튼과 그 이전 기능은 그대로예요.

## [0.0.44] - 2026-12-11

- **데이지와 실시간으로 통화할 수 있어요.** 채팅 화면 위쪽 `📞`를 누르면 통화가 시작되고, 말을 멈추면(무음 약 0.9초) 자동으로 알아듣고 답해요. 화면을 보지 않아도 되고, 답이 나오는 대로 귀로 들려요. 통화는 포그라운드 마이크 서비스라서 데이지가 다른 앱을 조작하는 동안에도 계속돼요. 통화 중에는 녹음 중 표시가 있는 알림이 하나 떠 있고, 거기서 바로 끌 수 있어요.
- **목소리는 기기에서 도는 신경망 TTS `Supertonic 3`예요.** sherpa-onnx 안드로이드 빌드로 연동했고, 첫 통화에서 모델(약 138MB)을 한 번만 내려받아 앱 안에 캐시해요(진행률이 통화 화면에 떠요). 받는 중이거나 실패했거나 아직 없으면 안드로이드 기본 TTS로 즉시 대신 말해요. 그래서 첫 통화도 조용하지 않아요.
- **끼어들기가 돼요.** 데이지가 답을 읽는 도중에 말을 시작하면 그 자리에서 재생을 멈추고 새 말을 들어요. 답이 끝나기 전에 "아니 그거 말고"라고 해도 돼요. 기기의 에코 캔슬러를 써서 데이지 목소리가 내 목소리로 잘못 들리지 않게 했고, 재생 중에는 더 크고 긴 발화만 끼어들기로 인정해요.
- **통화 화면은 접어 둘 수 있어요.** ⌄나 뒤로가기로 통화 화면만 접으면 통화는 그대로 이어지고 채팅을 계속 쓸 수 있어요. 위쪽 `📞`를 다시 누르면 통화 화면이 돌아와요. 뒤로가기로 통화가 끊기지 않아요.
- **통화 중에는 화면 맨 위에 작은 통화 버튼이 떠요.** 데이지가 다른 앱을 조작하는 동안에도 화면 최상단의 작은 알약 버튼으로 마이크를 끄고 켜거나 통화를 끌 수 있어요.
- **일반 음성 입력이 즉시 입력창에 떠요.** 20자 이하 짧은 말은 보정 없이 바로, 20자 초과 긴 말은 인식 결과가 나오자마자 먼저 입력창에 넣고 백그라운드에서 다듬은 문장으로 바꿔요. 그 사이에 직접 고치거나 보내서 입력창이 비었으면 덮어쓰지 않아요.
- 통화 모드에서는 음성 후처리(다듬기)를 생략해 1~2초의 지연 없이 바로 두뇌로 넘겨요.
- v0.0.43의 기본 어시스턴트·나의 데이지 허브·상황별 아이디어·잎별 회전·우선 작업과 그 이전 기능은 그대로예요.

## [0.0.43] - 2026-12-11

- **폰의 기본 어시스턴트로 데이지를 고를 수 있어요.** 측면 버튼(또는 홈 길게 누르기)을 누르면 안드로이드가 띄우는 `기본 디지털 어시스턴트 앱` 목록에 폰유즈(데이지)가 나오고, 고르면 지금까지 쓰던 그 시트(이 화면에서 할 일 제안 · 직접 입력 · 음성)가 그대로 열려요. 설정 › 폰 권한의 `기본 디지털 어시스턴트`와 `나의 데이지`의 새 `기본 어시스턴트` 줄에서 현재 지정됐는지 바로 보이고, 누르면 시스템의 `기본 디지털 어시스턴트 선택` 창이 떠요(역할을 지원하지 않는 기기는 어시스턴트 설정 화면으로 열려요).
- **`나의 데이지`가 한 화면에서 다 보여 줘요.** 접근성·다른 앱 위에 표시·알림이 켜졌는지와 `한 번에 켜기` 버튼(무선 디버깅으로 연결돼 있으면 꺼진 스위치를 한꺼번에 켜고, 아니면 꺼진 설정 화면을 차례로 열어요)에 더해, `기본 어시스턴트`·`커넥터`·`금고`·`토큰 사용량`(오늘 몇 회, 몇 토큰) 줄이 생겼어요. 각 줄을 누르면 그 화면으로 가고, 뒤로가기는 `나의 데이지 → 설정 → 금고`처럼 한 단계씩 돌아와요.
- **아이디어 탭에 상황별 카드가 생겼어요.** 앱별 칩 옆에 `생활 루틴 · 교통·길찾기 · 배달·장보기 · 중고거래 · 메신저·일정` 칩이 붙어, 오늘 아침 브리핑, 집까지 가장 빠른 길, 막차 시간, 배달 저녁 고르기, 중고 시세, 안 읽은 메시지 중 답장할 것만 정리 같은 카드를 한 번 눌러 바로 실행해요. 앱별 페이지와 원탭 실행은 그대로예요.
- **작업 중에도 `우선` 작업을 걸 수 있어요.** 채팅 입력창과 도크 입력창에 글자를 넣으면 `추가`와 `우선` 버튼이 나란히 떠요. `추가`는 지금 작업에 덧붙이는 지시, `우선`은 지금 하던 작업을 그 자리에서 잠시 멈춰 두고 새 작업을 끝까지 먼저 해요. 우선 작업이 끝나면 멈춰 둔 작업을 `지금까지 한 일`과 함께 자동으로 이어서 끝까지 진행하고(우선 작업을 하다 또 우선 작업을 걸면 겹친 순서 그대로 되돌아와요), 그 사이에 채팅에는 `급한 작업을 먼저 하고 있을게요`라고 남겨요. 중단(Stop)을 누르면 기다리던 우선 작업과 이어서 할 작업이 함께 취소돼요.
- **작업 중 데이지 꽃잎이 하나하나 돌아가요.** 꽃 전체가 같이 흔들리던 이펙트를 바꿔, 7잎이 각자 자기 축(꽃 중심이 아니라 잎의 뿌리)을 기준으로 시차를 두고 기울며 돌고, 돌아간 잎은 옆에서 볼 때처럼 폭이 좁아졌다가 돌아와요. 파도가 잎을 하나씩 지나가서 꽃이 살아 움직여요(플로팅 버튼과 도크 미니 아이콘, 작업 중에만).
- **음성인식 결과에 `Speaker 1:` 같은 화자 라벨이 더 이상 뜨지 않아요.** 후처리(다듬기)가 꺼져 있거나 모델이 답하지 못한 경우에도, 마이크로 받아쓴 원문과 부분 결과, 다듬은 결과 모두에서 `[Speaker 0]:`·`(Speaker 1)`·`Speaker_0:`·`Speaker A:`·`Speaker 1 -`·`SPK 2`·`화자1)`·`말하는 사람 2:` 같은 모든 형태의 화자 라벨을 지워요. `블루투스 speaker 연결해 줘`처럼 사용자가 실제로 말한 단어는 그대로 둬요.
- **플로팅 버튼 메뉴가 한 줄로 간단해졌어요.** `작업 중인 화면 보기`(떠 있는 화면 미리보기)를 없애고 `채팅으로 명령하기` 하나만 남겼어요 — 꾹 누르면 말해서 바로 보내는 동작은 그대로예요.
- v0.0.42의 스크롤 속도·라이선스 개편·호출어 데이지야·저전력·아이디어 탭 앱별 칩·추론 강도 기본 낮음과 그 이전 기능은 그대로예요.

## [0.0.42] - 2026-12-11

- **스크롤이 한 번에 반 화면씩, 더 빠르게 내려가요.** 한 번의 스와이프가 화면 높이의 50~60%(예전 22~45%)를 감속 곡선 그대로 220~280ms에 이동해서, 긴 목록도 두어 번에 넘어가요. `scroll_until`로 목록을 훑을 때도 같은 거리·속도로 움직이고, 스와이프 뒤 기다리는 시간을 0.65초에서 0.35초로 줄여 항목당 0.6초쯤으로 내려가요. 화면이 실제로 몇 배나 튄 경우에만 알리는 기준도 새 걸음(최대 60%)보다 위로 올려, 정상 스크롤이 `화면이 튀었다`로 잘못 보고되지 않아요.
- **작업 중에 보낸 지시가 어느 입력창에서든 그대로 전달돼요.** 사이드 버튼의 비서 시트(`이 화면에서`·직접 입력·음성)에서 작업이 돌고 있을 때 `이미 실행 중이에요`로 막히던 길을 없애고, 채팅 입력창·도크·플로팅 시트와 같은 `sendOrSteer` 경로로 보내요. 즉시 그 작업의 추가 지시가 되고, 작업이 막 끝나려는 순간이면 다음 메시지로 기다렸다 이어져요.
- **오픈소스 라이선스 화면을 다시 만들었어요.** 빌드가 실제 의존성에서 만들어 내는 `aboutlibraries.json`만 읽어(손으로 적은 항목 없음) `Android · Jetpack` / `Kotlin · 코루틴` / `AI SDK · 네트워크` / `Google Play 서비스` / `지도(OpenStreetMap)` / `그 밖의 라이브러리` 묶음으로 나누고, 묶음마다 무엇에 쓰는 라이브러리인지 한 줄 설명을 붙였어요. 각 줄은 `이름 버전 • 라이선스`로 보이고, 누르면 라이선스 전문이 열리는 상세 화면으로 넘어가요(뒤로가기는 상세 → 목록 → 설정 순서로 한 단계씩).
- **호출어가 배터리를 덜 써요.** 무음이 이어질수록 다음 세션까지의 간격을 0.6초에서 0.4초씩 늘려 최대 1.5초(화면 꺼짐 2.0초)까지만 벌리고, 한 마디라도 들리면 곧바로 처음 간격으로 돌아가요. 말이 아닌 단어만 들린 세션도 무음으로 세요. 통화나 녹음이 마이크를 잡고 있을 때 다시 확인하는 간격은 2초에서 최대 8초까지 늘어나고, 세션이 없을 때는 5초짜리 감시 타이머가 아예 돌지 않아요. 인식 Intent는 한 번만 만들어 재사용하고, 음량 콜백은 1초에 한 번만 시계를 갱신해요.
- **하단 탭 `둘러보기`가 `아이디어`가 됐어요 — 카드를 누르면 그 자리에서 바로 실행돼요.** 입력창에 문장만 채워 두고 전송을 한 번 더 누르게 하던 흐름을 없애서, 카드를 누르면 채팅으로 넘어가 그 작업이 곧바로 시작돼요(작업이 이미 돌고 있으면 그 작업의 추가 지시가 돼요). 사용자가 직접 채워야 하는 빈칸 템플릿(`{시간}`·`[장소]`·`___`)만 입력창에 남고 커서가 끝에 놓여요.
- **앱별 아이디어를 골라 볼 수 있어요.** 아이디어 탭 위에 `전체 · 카카오톡 · 카카오 T · 배달의민족 · 쿠팡 · 네이버지도 · 유튜브 · 당근` 칩이 생겼고, 앱을 고르면 그 앱에서 자주 하는 일만 보여 줘요. 예를 들어 카카오 T는 `집으로 가는 택시 불러줘`·`목적지 예상 요금 확인해 줘`, 카카오톡은 `안 읽은 카톡 확인하고 요약해 줘`, 쿠팡은 `배송 중인 주문 어디 왔는지 확인해 줘`, 유튜브는 `인기 급상승 영상 틀어 줘`처럼 앱 이름까지 넣은 완성된 문장이라, 누르는 즉시 그 앱에서 일이 시작돼요.
- **확인·질문 카드도 손으로 끌어 옮겨요.** 카드가 떠 있을 때 카드의 글·버튼·빈 여백 아무 데나 잡고 끌면 도크 창이 따라 움직여요(버튼은 그대로 눌려요). 위치는 다음 작업에도 기억돼요.
- **오버레이에서도 뒤로가기가 한 단계씩 동작해요.** 확인·질문 카드나 입력창이 떠 있을 때 뒤로가기를 누르면 키보드가 먼저 내려가고, 한 번 더 누르면 카드가 `대기 중` 한 줄 바로 접혀요(작업은 계속 기다리고, 누르면 다시 펼쳐져요). 접힌 카드가 없으면 뒤로가기는 원래대로 앱의 것이에요. 플로팅 버튼의 주문 시트도 같아요 — 키보드 먼저, 그다음 시트 닫기.
- **홈·뒤로·최근 앱 버튼이 도크 아래에서도 눌려요.** 도크 창이 내비게이션 바를 덮어 버튼이 먹히던 문제를 고쳤어요. 도크는 화면 아래 실제 위치를 재서 바 위로 올라가고(삼성처럼 시스템이 오버레이를 바 안쪽에 배치하는 기기 포함), 끌어 옮길 때마다 다시 재서 두 번 올라가지 않아요. 가림막·테두리 창은 원래대로 터치를 통과하고, 도크 창만 자기 영역에서 터치를 받아요(`FLAG_NOT_TOUCH_MODAL`).
- **작업 중에는 데이지 꽃잎이 살랑살랑 돌아요.** 플로팅 버튼의 7잎 데이지가, 작업이 도는 동안 잎마다 조금씩 시차를 두고 제자리에서 흔들리며 도는 이펙트를 보여 줘요(도크 상단 미니 아이콘도 같아요). 쉬는 중이거나 일시정지일 때는 멈춰 있어요.
- **추론 강도 기본값이 `낮음`이에요.** 새로 깔면 가장 빠른 `낮음`으로 시작하고, 계획·복구·복잡한 요청에서만 `높음`, 결제·전송 같은 위험한 단계 뒤에는 `최대`로 자동으로 올라갔다가 돌아와요. 예전에 `보통`으로 저장돼 있던 값은 그대로 존중해요.
- **AI 음성 인식 기본 모델이 `Transcribe 2 Pro`로 바뀌었어요.** 설정 › AI 음성 인식의 기본이 Cheaper Inference의 `transcribe-2-pro`이고(목록 맨 위, `(기본)` 표기), `GPT-4o Transcribe`는 고유명사가 많은 받아쓰기용으로 남아 있어요.
- **호출어가 `데이지야`가 됐어요.** 앱 이름을 그대로 부르면 돼요. `데이지`·`대이지야`·`데지야`처럼 받아쓰기가 흔들린 말과 `하이 데이지`·`헤이 데이지`·`Daisy`·`Hi Daisy` 같은 인사 붙인 말도 같이 알아듣고, 설정의 호출어 안내와 알림 문구도 새 이름으로 바뀌었어요. 인사말의 "하이"는 폰에 들어 있는 비서(하이 빅스비)가 먼저 답할 수 있어서, 이름만 부르는 쪽이 가장 확실해요.
- **접근성 안내 문구를 다듬었어요.** 접근성 서비스 설명(Settings에 보이는 문구)과 앱 안의 고지에서, 화면 터치·읽기가 어려운 분과 손이 닿지 않는 순간(운전·요리 등)을 위한 음성·핸즈프리 보조 도구라는 점이 먼저 읽히게 했어요. 기능과 권한은 그대로예요.
- v0.0.41의 뒤로가기·설치 파일 1개·도크 드래그·작업 중 지시·한국 앱 30선·OS 숏컷과 그 이전 기능은 그대로예요.

## [0.0.41] - 2026-12-11

- **뒤로가기는 이제 한 칸씩 돌아가요.** 화면을 옮길 때마다 지나온 화면을 기억해서, `나의 데이지 → 설정 → 토큰 통계`에서 뒤로를 누르면 `설정 → 나의 데이지 → 채팅` 순서로 정확히 한 단계씩 돌아와요. 금고·커넥터·토큰 통계·사용량·기억·루틴·알림 설정과 설정 안의 권한·라이선스 화면, AI 선택 시트까지 각자 뒤로가기를 처리해서 어디서 눌러도 첫 화면으로 튕기지 않아요.
- **자동 업데이트가 APK 파일 1개를 바로 잡아요.** 설치 화면을 열 때 파일 URI를 데이터·클립데이터·스트림 세 가지로 함께 넘겨서, `Install with Options` 같은 설치 앱에서도 `0 파일 고르기`가 아니라 내려받은 APK 하나가 선택된 채로 열려요.
- **흰색 작업창을 손으로 끌어 옮길 수 있어요.** 잡는 영역이 맨 위 얇은 손잡이에서 `폰 조작 중` 헤더 줄까지 넓어져서, 입력창 위 아무 곳이나 잡고 끌어도 창이 따라 움직여요(버튼은 그대로 눌려요). 위로 끌면 화면 위쪽으로 올라가고, 옮긴 자리는 다음 작업에도 그대로 기억돼요. 키보드가 올라오거나 화면이 다시 그려져도 위치가 튀지 않아요.
- **작업 중에 보낸 추가 지시가 거절당하지 않아요.** 작업이 막 끝나려는 찰나(마지막 답을 쓰는 중, 안내 문구가 뜨는 순간)에 엔터를 눌러도 `입력창에 남아 있어요`로 막히지 않고, 그 작업이 끝난 뒤 다음 메시지로 이어서 전달돼요. 전송 버튼과 키보드의 보내기가 같은 길로 처리돼요.
- **한국 앱 30선을 미리 알고 일해요.** 카카오톡·쿠팡·배민·네이버 지도·코레일톡 등 30개 앱의 검색창·전송·주문·길찾기 위치를 내장 가이드로 넣어, 처음 하는 앱에서도 화면을 헤매지 않고 바로 움직여요. `korea_apps` 도구로 앱 목록과 한 앱의 가이드를 받고, 요청이 앱 이름과 검색을 함께 말하면 그 앱의 검색 결과로 바로 열어요(쿠팡·네이버·유튜브·네이버 지도·카카오맵·티맵·무신사·올리브영·G마켓).
- **화면 조작이 더 빨라졌어요.** 확실한 단계(권한 허용, 인트로의 `다음`)는 모델을 부르지 않고 앱이 바로 처리하고, 방금 성공한 클릭·스크롤 뒤의 짧은 화면은 가장 빠른 추론으로 처리해요. 팝업·인트로·권한 화면은 한 번에 정리하고, 결제·전송·삭제가 걸린 화면은 절대 스스로 누르지 않아요.
- **OS 직통 숏컷(`system_shortcut`)이 생겼어요.** 전화 걸기(번호만 채운 다이얼러), 문자 쓰기(보내지 않은 상태), 연락처 카드, 지도·길안내, 알람, 타이머, 캘린더 일정 편집, 공유 시트, 앱 스토어·알림 설정을 앱 화면을 거치지 않고 한 번에 열어요. 보내기·결제·저장은 하지 않고 사용자가 누를 상태로만 열어요.
- **플로팅 시트에 원탭 칩이 생겼어요.** 지금 앞에 있는 앱에 맞춰 `답장 초안`·`최저가 비교`·`가는 길 안내` 같은 칩 세 개를 바로 보여 주고, 누르면 그 요청이 통째로 시작돼요. 홈 화면에서는 `이 화면 요약`·`이거 대신 해줘`·`방금 작업 루틴 저장`.
- v0.0.40의 금고·토큰 통계·원클릭 권한·도크·AI 선택 시트·커넥터·7잎 로고·단계 상한 제거·웹 검색 우선과 그 이전 기능은 그대로예요.

## [0.0.40] - 2026-12-11

- **금고(Vault)가 생겼어요 — 비밀번호와 카드는 폰 안에만 있어요.** 설정 › 개인정보 › `금고`에서 로그인(사이트·아이디·비밀번호), 결제 카드(카드 이름·번호·유효기간·CVC), 일반 비밀값을 저장·조회·삭제해요. 모든 값은 안드로이드 키스토어 키로 암호화한 한 덩어리로만 저장돼요. `vault_list`는 사이트·아이디·카드 끝 4자리 같은 목록만 돌려주고, 비밀번호·카드번호·CVC는 대화에 나오지 않아요. `vault_fill`이 기기 안에서 복호화해 화면의 입력칸에 직접 넣고, 로그인 화면에 금고 항목이 없으면 `vault_ask`가 보안 입력 시트를 띄워 한 번만 입력받아 저장한 뒤 다음부터 자동으로 채워요.
- **작업 중 보낸 지시를 끝까지 기억해요.** 추가 지시가 들어오면 지금까지 받은 지시를 전부 한 목록으로 다시 넣어, 3단계에서 시킨 일이 90단계에서도 유효하게 남고 하나라도 남아 있으면 끝나지 않아요.
- **훨씬 빨라졌어요.** 설정 › 추론 강도를 `낮음`으로 고르면 일반 클릭·스크롤·입력 단계가 정말 `low`로 돌아(중간값으로 올려 두지 않아) 초고속으로 끝나고, 실패·막힘·같은 화면 반복·결제·전송 직후에만 자동으로 `medium`/`high`/`max`로 올렸다가 내려와요. 스크롤은 220~260ms 감속 곡선으로 빠릿하게, 메인 3탭(채팅·둘러보기·나의 데이지)과 설정 화면 전환은 160~200ms 슬라이드+페이드로 없어요.
- **일하는 화면이 깔끔해졌어요.** 스크롤·스와이프할 때는 화면에 아무 표시도 그리지 않고(목록이 부드럽게 흐르기만), 클릭·길게 누르기는 아쿠아 마우스 포인터 하나만 보여요. 파동 원은 없앴어요.
- **`단계 한도 초과`로 멈추지 않아요.** 작업 최대 단계 상한(400)을 없애 사용자가 중단하거나 작업이 끝날 때까지 계속 진행해요. 같은 화면이 30단계 동안 그대로면 모델에게 "다른 길로 가거나 사용자에게 물어보라"고 알려 무한 반복은 막아요.
- **토큰이 얼마나 들어갔는지 볼 수 있어요.** 설정 › AI › `토큰 통계`에서 오늘·전체 누적, 캐시 비중, 모델별·작업별 사용량을 보고 한 번에 비울 수 있어요. 턴마다 입력·캐시·출력 토큰을 모델·날짜·작업 기준으로 폰에만 기록해요.
- **모든 권한을 한 번에 켜요.** 설정 › 폰 권한 맨 위 `모든 권한 한 번에 켜기`: 무선 디버깅(ADB)이 연결돼 있으면 접근성·다른 앱 위에 표시·모든 파일·알림 읽기·배터리 최적화 예외·런타임 권한을 쉘에서 한 번에 부여하고, 연결이 없으면 꺼진 설정 화면을 순서대로 열어 드려요(접근성 고지 동의가 먼저).
- **작업창을 원하는 곳으로 옮겨요.** 하단 도크 위 잡는 손잡이를 끌면 화면 안 어디로든 옮길 수 있고, 위치는 기억돼 다음에도 그 자리에 떠요. 음성 인식 전사에 섞여 나오던 `Speaker 1:`/`화자 1:` 같은 표시는 받아쓴 글에서 지우고, 보정 프롬프트도 그런 꼬리표를 붙이지 않게 했어요.
- **데이지는 자기 이름만 알아요.** 프롬프트에서 앱·제작자 표기를 빼고 "이름은 데이지(Daisy), 만든 회사·사람·나라·장소·시간은 모른다"로 정리했어요.
- **설정 상단이 깔끔해졌어요.** 흩어져 있던 AI 설정(모델·빠른 모드·추론 강도·지휘 하네스·웹 검색·말투)을 `AI 선택` 한 줄로 접고, 누르면 전용 시트가 열려요.
- **커넥터가 늘었어요.** GitHub(`https://api.githubcopilot.com/mcp/`), Slack(`https://mcp.slack.com/mcp`), Linear(`https://mcp.linear.app/mcp`), Figma(`https://mcp.figma.com/mcp`)를 공식 주소로 넣었어요. **네이버 메일**은 아이디와 애플리케이션 비밀번호만으로 IMAP으로 읽고 SMTP로 보내며(`naver_mail_recent`·`naver_mail_read`·`naver_mail_send`), **카카오톡**은 알림 읽기 권한으로 최근 메시지를 보여 주고 앱을 바로 열어 답장을 돕는 도구(`kakao_messages`·`kakao_open`)를 붙였어요.
- **웹은 검색으로 먼저 풀어요.** 크롬을 열어 화면을 읽는 대신 대화 안의 웹 검색과 `web_read`/`browser_open`으로 먼저 찾고, 본문은 기본 16,000자(최대 60,000자)·검색 컨텍스트는 `high`로 넉넉히 가져와요. 검색 횟수·페이지 읽기 상한은 없앴어요. 페이지·앱 화면으로 갈 때 검색창에 타이핑하지 말고 `open_uri`/딥링크로 바로 점프하라고 지침을 넣었어요.
- **앱 안에서도 제대로 조사해요.** 쇼핑·지도·중고거래·커뮤니티에서 검색을 시키면 첫 목록 제목만 읽고 끝내지 않고, 상세 페이지를 열어 가격·옵션·날짜·조건·평점을 모아 비교한 뒤 답해요. `scroll_until`은 스와이프 사이 대기를 0.65초로 맞춰 항목당 0.8~1초 간격으로 끊김 없이 내려가요.
- **7잎 아쿠아 데이지 로고**로 아이콘·상태바 아이콘·모노크롬 아이콘을 새로 그렸고, 채팅 상단·작업 중 상단 바·도크 위에 작은 마크를 올렸어요.
- v0.0.39의 자동 스크린샷 모드·PC 어사이드 연동과 그 이전 기능은 그대로예요.

## [0.0.39] - 2026-12-11

- **화면 캡처를 ‘자동’으로 보내요 — 기본값이 자동 스크린샷 모드가 됐어요.** 설정 › 개인정보 › `모델에 보내는 화면 내용`이 켜기/끄기 두 가지에서 **자동 · 항상 켜짐 · 끄기** 세 가지로 바뀌었어요. ‘자동’이면 평소에는 화면의 글자와 요소 목록만 보내고, 요소 목록만으로는 알 수 없는 화면(웹 화면·지도·그림·영상·캔버스, 아직 불러오는 중인 화면)이나 누른 뒤 화면이 두 번 그대로일 때만 그 단계의 캡처를 함께 보내요. 필요할 때는 모델이 직접 `screenshot` 또는 `get_screen`에 `screenshot=true`로 화면을 요청할 수 있고, 요청한 단계에는 화면이 그대로여도 캡처가 함께 가요. ‘항상 켜짐’은 예전처럼 매 단계, ‘끄기’는 예전 ‘글자만’처럼 캡처를 전혀 보내지 않아요(모델이 요청해도 거절). 예전 설정값은 그대로 읽어서 ‘전부’는 ‘항상 켜짐’, ‘글자만’은 ‘끄기’로 이어져요.
- **데이지가 이제 PC 일도 맡아 해요 (`PC 원격제어 (어사이드)`).** 설정 › PC 원격제어에서 PC 원격제어 에이전트(`pc-agent.py`)의 터널 주소를 넣거나 `자동으로 찾기`를 켜 두면, 데이지가 `pc_aside` 도구로 그 PC의 어사이드(`aside.exe`)에 일을 넘겨요 — 파일 열기, 폴더 정리, 프로그램 조작처럼 PC에서만 되는 일이에요. 주소는 에이전트가 ntfy 비공개 토픽에 올리는 최신 터널 주소를 읽어 자동으로 찾고, 터널이 바뀌어 연결이 끊기면 다시 찾아 붙어요. 설정 화면의 `연결 테스트`는 `/health`만 읽어 PC 이름·에이전트 버전·어사이드 설치 여부를 보여 주고, PC에서 아무것도 실행하지 않아요. 긴 작업은 폰이 기다리지 않고 `pc_aside_status`로 진행 상황과 새 출력을 읽어 오며, `pc_aside_stop`으로 PC의 작업을 끝낼 수 있어요. PC가 꺼져 있거나 절전이거나 에이전트가 실행 중이 아니면 “PC에 닿지 못했어요”와 함께 아무것도 보내지 않았다고 알려 줘요. 실행 권한은 `guard`(기본, PC가 위험한 단계 전에 확인)와 `full-access` 중에서 고를 수 있어요.
- v0.0.38의 Play 접근성 고지·음성 후처리 보정·지휘 하네스 기본 꺼짐·자동 업데이트 재확인과 그 이전 기능(배치 액션, 프롬프트 캐시, SoM, 딥링크, 부정 메모리, `jev-1.14.0`, 데이지 UI, `com.phoneuse.kr` 설정)은 그대로예요.

## [0.0.38] - 2026-12-11

- **Google Play 접근성 심사용 고지를 앱 안에 넣었어요.** 접근성 설정 화면으로 가는 모든 길(설정 › 폰 권한의 `접근성 서비스` 행, 나의 데이지의 `켜기`, 플로팅 버튼 안내, 보이스 시트의 배너)이 먼저 고지 다이얼로그를 거쳐요. 고지는 목적(음성·손쉬운 조작을 위한 보조 도구), 읽는 정보(화면의 글자·UI 요소, 어느 앱인지, 필요할 때의 화면 캡처), 보내는 곳(설정에서 고른 AI 모델 제공자에게만, 제3자 판매·공유 없음), 하는 일과 하지 않는 일(결제·송금 전 확인, 앱 삭제 방해·통화 녹음 없음), 멈추는 방법(중단 버튼·설정 › 접근성 › 사용 안 함) 다섯 가지를 담아요. 사전 체크 없이 `동의하고 설정으로 이동`과 `취소`만 고를 수 있고, 동의는 한 번만 기록되며 고지 문구가 바뀌면 다시 물어요. 설정 › 폰 권한 맨 아래 `접근성 사용 고지`에서 언제든 다시 볼 수 있어요.
- **접근성 서비스 설명을 보조 도구 기준으로 다듬었어요.** Android 설정에 보이는 설명이 "데이지는 음성 보조 도구입니다"로 시작해 무엇을 읽고 무엇을 하지 않는지, 여기서 언제든 끌 수 있다는 것까지 한 문단으로 알려 줘요. 서비스 플래그·동작·패키지·연결은 그대로예요.
- **심사 제출 자료를 저장소에 정리했어요.** `docs/play-store-accessibility-guide.md`에 스토어 설명(한/영), Play Console 접근성 선언서 문답(한/영), 시연 영상 촬영 체크리스트와 심사자가 고지를 찾는 경로를 담았어요.
- **말한 것을 입력창에 넣기 전에 다듬어요 (`음성 후처리 보정`).** 받아쓰기가 끝나면 이미 연결된 모델 서버의 빠른 모델(`muse-ember-1.1`)이 "어 그 저기 내일, 아니 모레 시간 돼?"를 "모레 시간 돼?"처럼 한 문장으로 고쳐 줘요. 추임새(어·음·그·저기, um·uh)와 말하다 고친 앞부분을 지우고, 띄어쓰기와 잘못 받아쓴 글자를 문장에 필요한 만큼만 바로잡아요. 뜻·고유명사·앱 이름·수치·말투는 건드리지 않고, 질문에 답하거나 설명을 덧붙이지 않으며 받아쓴 문장 하나만 돌려받아요. 설정 › 화면과 음성의 `음성 후처리 보정` 스위치로 끌 수 있고 기본은 켜짐이에요. 키가 없거나, 서버가 4.5초 안에 답하지 않거나, 오류·거절이 오거나, 답이 문장이 아니라 설명 같으면 **원래 받아쓴 그대로** 입력창에 넣어서 받아쓰기가 막히지 않아요. 너무 짧은 한 단어("카톡")와 600자가 넘는 긴 받아쓰기는 왕복 없이 그대로 넣어요.
- **지휘 하네스는 이제 기본으로 꺼져 있어요.** 설정 › 모델 선택의 `지휘 하네스` 스위치는 그대로 있고, 기본값만 켜짐에서 꺼짐으로 바꿨어요. 짧은 일은 계획·검증 호출 없이 빠른 모델만으로 바로 시작하고, 긴 작업에 쓰고 싶을 때 스위치를 켜면 예전처럼 계획·개입·마무리 검증이 붙어요(상위 지휘 모델·지휘관 추론 수준 행도 그때 함께 켜져요).
- **자동 업데이트가 앱을 다시 켜지 않아도 확인해요.** 새 빌드가 나온 뒤 앱을 백그라운드에 두었다가 다시 열어도 예전에는 확인하지 않아, 앱을 완전히 종료해야만 업데이트를 찾았어요. 이제 앱이 앞으로 나올 때마다 확인하고, 이미 찾은 릴리스는 다시 내려받지 않으며, 확인 결과가 "최신"이거나 실패였을 때는 2분 뒤부터 다시 확인해요. 앱을 켜 둔 채 새 버전이 올라오면 다른 앱을 다녀오는 것만으로 설치 화면이 떠요.
- v0.0.37의 조기 종료 방지·끝까지 진행·로그인 벽에서 화면 유지·질문 최소화·작업 중 자유 터치·도크 내비바 회피와 그 이전 기능(배치 액션, 프롬프트 캐시, SoM, 딥링크, 부정 메모리, 자동 업데이트, `jev-1.14.0`, 데이지 UI, `com.phoneuse.kr` 설정)은 그대로예요.

## [0.0.37] - 2026-12-11

- **하던 작업을 중간에 끊지 않아요.** 단계마다 도구 호출 없이 글만 답해도 이제 12번까지 "계속"으로 이어 가고(기존 4번), 빈 답은 4번(2번), 네트워크가 끊겨 다시 보내는 횟수는 5번(3번)까지 늘렸어요. 스무 번째 단계에서 잠깐 끊겼다고 긴 작업이 거기서 끝나지 않아요.
- **"완료"가 화면과 맞지 않으면 세 번까지 되돌려 보내요.** 화면 확인과 지휘 모델 검증이 한 번만 막고 두 번째 "완료"는 그대로 통과시키던 구조를 고쳐, 미완료 "완료"를 최대 3회 반려하고 실제 완료가 화면에 보일 때만 끝나요. 무한 반복을 막는 상한은 그대로예요.
- **끝나지 않은 작업 때문에 데이지 앱으로 끌려가지 않아요.** 보고 있던 앱에서 실패·중단·로그인 화면으로 멈췄을 때는 채팅을 앞으로 가져오지 않고 그 앱 화면을 그대로 둬요(결과는 알림과 도크 마지막 줄로). 특히 로그인·인증 화면에서 멈췄으면 하던 화면에서 바로 로그인을 마칠 수 있게 그대로 두고 "로그인이 필요해요 · 이 화면에서 마무리해 주세요"로 알려요. 데이지 앱으로 돌아오는 건 정상적으로 끝났고 결과가 앱 화면이 아닐 때만이에요.
- **꼭 필요한 것만 물어봐요.** 진행 확인("계속할까요?"), 화면에 보이는 선택, 뻔한 기본값은 묻지 않고 알아서 정해 끝까지 해요. 질문은 본인만 아는 비밀·인증(비밀번호·OTP·지문·캡차), 되돌릴 수 없는 최종 확인, 우열이 갈리는 진짜 애매한 선택에만 하고, 그마저도 작업 중인 앱 화면 위 플로팅 카드에서 바로 묻고 답을 받아 이어서 해요.
- **작업 중에도 화면을 자유롭게 만질 수 있어요.** 화면 전체를 덮던 터치 가림막이 이제 터치를 가로채지 않아서, 작업이 도는 동안에도 뒤 앱을 스크롤하거나 눌러 볼 수 있어요. 손이 화면에 닿으면 하던 작업이 그 자리에서 잠깐 멈추고, 손을 떼고 1.8초쯤 지나면 사용자가 남긴 화면을 다시 읽고 알아서 이어서 해요(스크롤하는 동안에는 계속 기다리고, 직접 누른 일시정지는 그대로 유지).
- **작업창이 홈·뒤로·최근앱 버튼을 가리지 않아요.** 하단 도크를 내비게이션 바 위로 확실히 띄워요. 창 설정만으로는 삼성 같은 기기에서 오버레이가 바 안쪽에 놓이는 경우가 있어, 도크가 실제로 놓인 자리를 재서 바를 침범한 만큼 위로 올리고, 회전·폴드로 화면이 바뀌면 다시 재요.
- **음성 인식 모델 이름이 한 줄로 깔끔해졌어요.** 설정 › 화면과 음성의 AI 음성 인식 모델 행에 "Transcribe 2 Pro"처럼 모델 이름만 한 줄로 보여 주고, "무료 음성 인식" 같은 설명은 모델을 고르는 창에서 그대로 보여 줘요.
- v0.0.36의 속도·성능 기능(배치 액션, 프롬프트 캐시, 지휘 하네스, SoM, 딥링크, 부정 메모리, 폴링 최적화), 자동 업데이트, `jev-1.14.0`, 데이지 UI, `com.phoneuse.kr` 설정과 그 이전 기능은 그대로예요.

## [0.0.36] - 2026-12-11

- **한 턴에 여러 동작을 묶어 보내요 (`batch_actions`).** "검색어 넣고 검색 버튼 누르기"처럼 확실한 동작 2~4개를 한 번의 모델 호출로 처리해서, 단계마다 모델을 부르며 화면을 다시 읽던 시간을 줄였어요. 돈이 나가거나 보내기·삭제·설정 변경이 섞인 동작은 묶음에 넣지 않고 단독 호출로만 처리해서 확인 카드도 그 동작 하나에만 떠요. 묶음 도중에 다른 앱으로 튀거나 화면이 비면 거기서 멈추고 그 화면을 그대로 돌려줘요.
- **지휘 하네스(상위 지휘 모델).** 긴 작업이면 강한 모델이 3~6단계 체크포인트 계획을 한 번 세우고, 빠른 모델이 두 번 헛발질하면 개입해서 다른 길을 알려 주며, 마무리에는 화면을 보고 "정말 끝났는지" 한 번 검증해요. 계획·지휘 모델·지휘관 추론 수준은 설정 › 모델 선택에서 켜고 고를 수 있고(기본 켜짐, 지휘 모델은 "같은 모델 · 추론만 높임"), 짧은 요청에는 계획을 세우지 않아 비용이 들지 않아요.
- **단계마다 추론 강도를 다르게 써요.** 평범한 한 단계는 보통(medium), 실패·무변화 뒤 복구 단계와 계획이 있는 첫 단계는 높음(high), 결제·전송·삭제·보안 변경 **직후** 단계는 최대(max)로 확인해요. 설정에서 고른 추론 강도가 바닥값이고, 공급자가 받는 수준 안에서만 올라가요.
- **프롬프트 캐시를 아끼는 배치.** 지시문·도구 목록·대화는 그대로 두고, 시간·계획·주의사항 같은 그때그때 달라지는 내용은 입력 맨 끝에만 붙여요. 그래서 같은 대화의 다음 단계가 앞부분을 캐시로 재사용해 첫 응답이 빨라지고, 실행이 끝나면 캐시 적중률을 로그에 남겨요.
- **SoM 번호표 폴백.** 화면 트리에 이름 붙은 조작 대상이 거의 없거나(웹뷰·게임·캔버스) 같은 자리를 두 번 눌러도 아무 변화가 없으면, 탭할 만한 영역을 `C1 (x, y)`처럼 번호와 좌표로 함께 보여 주고 스크린샷에는 픽셀 격자를 그려요. 이름을 못 붙이는 화면에서도 좌표로 짚고 갈 수 있어요.
- **설정·검색 딥링크를 먼저 알려 줘요.** "와이파이 꺼줘", "글자 크기", "지도에서 찾아줘"처럼 바로 열 수 있는 요청에는 `open_uri`로 시작하는 직통 경로를 프롬프트에 한 줄로 넣어, 홈 화면·앱 목록·설정 메뉴를 훑는 네댓 단계를 줄였어요.
- **안 되는 동작을 앱별로 기억해요(부정 메모리).** 어떤 앱에서 아무 변화도 없던 탭, 실패한 스크롤은 "여기서는 이렇게 하면 안 된다"는 한 줄로 그 앱에만 저장해 두고, 다음에 그 앱에 들어가면 "이건 피해라"로 먼저 알려 줘요. 입력한 글자는 저장하지 않아요.
- **화면 확인을 더 일찍, 더 촘촘히.** 탭 직후에는 바로 확인하고(0ms), 그다음 25ms·50ms로 늘리다가 기존 간격으로 돌아가요. 화면이 빨리 바뀌는 앱에서 다음 판단이 그만큼 빨라지고, 멈춰 있는 화면은 예전과 같은 횟수로 읽어요.
- **자동 업데이트가 기본으로 켜져요.** 앱을 열면 GitHub에서 이 저장소의 최신 릴리스를 한 번 확인하고, 새 빌드가 있으면 백그라운드로 내려받아 시스템 설치 화면까지 알아서 열어요. 화면 위 한 줄 배너로 진행률을 보여 주고, '출처를 알 수 없는 앱 설치' 권한이 없으면 허용 화면으로 안내한 뒤 돌아오면 이어서 설치해요. 한 번 처리한 버전은 다시 받지 않고, 설정 › 정보의 "자동 업데이트" 스위치로 끌 수 있어요.
- v0.0.35의 데이지 UI·하단 3탭·입력창 확장과 그 이전 기능(`scroll_until`, `FloatingPreview`, `KeepAliveService`, `BubbleGlow`, `DrawerKeyboard`, `DockVoice`, 백그라운드 가상화면·웹 검색 로그, `muse-ember-1.1`·`jev-1.14.0`·`transcribe-2-pro`, 5단계 추론 강도, 모델 검색창)은 그대로예요.

## [0.0.35] - 2026-12-11

- **채팅 입력창이 화면 끝까지 넓어졌어요.** 입력창 좌우 여백을 12dp에서 6dp로, 입력창 자체 테두리 여백을 5dp에서 3dp로, 버튼 사이 간격을 4dp에서 2dp로 줄이고 `+`(첨부)·`×`(지우기)·🎤 버튼을 44dp에서 40dp로 다듬었어요. 360dp 폭 폰 기준으로 글자를 치는 칸이 174dp에서 204dp로 30dp(약 17%) 넓어졌고, 글자를 치기 시작해 `×`가 뜨거나 작업 중에 `지시 보내기` 화살표가 뜰 때도 그만큼 넓게 유지돼요. 전송·중단 동그라미만은 44dp 그대로 두어 손가락으로 누르기 편한 크기를 지켰어요.
- **작업 중에 쓰는 입력창도 같이 넓혔어요.** 화면 아래 도크의 작업 카드·일시정지 바 입력칸(바깥 여백 10→8dp, 버튼 간격 6→4dp, 🎤 48→40dp)과 플로팅 버튼 시트의 입력칸(좌우 16→12dp, 안쪽 여백 16→12dp, 🎤 40dp)도 같은 기준으로 다듬어서 어느 화면에서 말을 걸어도 입력칸이 좁아 보이지 않아요.
- v0.0.34의 데이지 UI·하단 3탭·`transcribe-2-pro`·작업 중 입력/전송 수정과 그 이전 기능(고급 기억/회고, `scroll_until`, `FloatingPreview`, `KeepAliveService`, `BubbleGlow`, `DrawerKeyboard`, `DockVoice`, 자동 업데이트)은 그대로예요.

## [0.0.34] - 2026-12-11

- **앱 이름이 데이지(Daisy)가 됐어요.** 런처 이름·접근성 서비스 이름·알림·플로팅 버튼·기본 인사말이 모두 "데이지"로 바뀌었어요. 패키지(`com.phoneuse`, `com.phoneuse.kr`), 접근성 서비스 연결, 저장된 설정과 권한은 그대로라서 업데이트해도 아무것도 다시 설정하지 않아요.
- **데이지 캐릭터가 앱 곳곳에 자리잡았어요.** 여덟 장의 아쿠아 꽃잎(#5CE1DB~#00CEC8)과 짙은 청록 외곽선(#007974), 연노랑 얼굴(#FCE883)로 된 마크를 벡터(Compose Canvas)로 그려서 앱 아이콘·홈 인사·드로어·설정·플로팅 버튼 어디서든 같은 모양으로 보여요. 작은 원형 버튼(26dp)에서도 꽃잎과 미소가 뭉개지지 않아요.
- **하단에 세 개 메뉴가 생겼어요: 채팅 · 둘러보기 · 나의 데이지.** 채팅은 기존 대화·진행 상태·빠른 실행·대화 내역을 그대로 쓰고, 둘러보기에서는 지금 바로 해볼 일·추천 자동화(루틴 템플릿)·최근 작업을 카드로 넘겨보며 한 번에 채팅이나 루틴으로 이어가요. 나의 데이지는 데이지의 모델·권한 상태·기억/루틴 개수·앱 업데이트를 한 화면에 모아 둔 허브예요. 키보드가 올라오면 하단 메뉴는 비켜 줘요.
- **드로어 왼쪽 아래에 설정 버튼을 고정했어요.** 메뉴를 열면 왼쪽 아래에서 바로 설정으로 갈 수 있고, 대화 목록·새 대화·루틴은 그대로예요. 드로어를 열 때 키보드가 내려가는 동작도 그대로예요.
- **플로팅 버튼의 전화기 아이콘이 데이지로 바뀌었어요.** 작업 중에 도는 아쿠아 회전 빛(#00CEC8)과 호출·일시정지·중단·음성 지시 기능은 그대로예요.
- **음성 인식 모델에 `transcribe-2-pro`가 생겼어요.** 설정 › 화면과 음성 › AI 음성 인식 모델에서 `Transcribe 2 Pro · Cheaper Inference 무료 음성 인식`을 고를 수 있어요. 기본값은 그대로 `gpt-4o-transcribe`예요.
- **작업 중에 하단 입력창을 눌러도 이제 키보드가 열려요.** 작업이 돌 때 도크 창은 초점을 받지 않는 상태(`FLAG_NOT_FOCUSABLE`)로 떠 있어서, 입력칸을 눌러도 창 초점이 오지 않아 키보드가 열리지 않고 입력이 막혔어요. 이제 입력칸에 손가락이 닿는 순간(가장 먼저 들어오는 터치) 창의 초점 제한을 바로 풀고 입력칸에 초점을 준 뒤 키보드를 띄워요.
- **작업 중 입력한 지시가 이제 전송돼요.** 작업이 막 끝나는 순간이나 질문 카드가 바뀐 순간에 보내면 "보낼 수 없어요"로 막히던 것을, 채팅 입력창과 같은 규칙으로 바꿨어요 — 보낼 카드가 사라졌으면 그 말은 실행 중인 작업에 지시로 들어가고, 작업이 이미 끝났으면 같은 대화의 다음 메시지로 이어서 전달돼요. 플로팅 버튼 시트에서도 같아요.
- **작업 중 화면을 건드리면 잠깐 멈추고, 손을 떼면 알아서 이어서 해요.** 손가락이 화면에 닿아 있는 동안(또는 도크 입력칸에 커서가 있는 동안)에는 에이전트가 다음 동작을 시작하지 않고 기다렸다가, 손을 떼고 1.2초쯤 지나면 스스로 이어서 해요. 두 번 연달아 눌러도 그 사이에 에이전트가 끼어들지 않아요. 직접 누른 `일시정지`는 그대로 유지돼요.
- **작업 중에도 하단 3버튼과 입력창은 그대로 쓸 수 있어요.** 터치 차단막은 내비게이션 바 위에서 멈추고, 도크 창도 시스템 바 안쪽에만 놓이도록 인셋을 명시해서 뒤로·홈·최근 앱과 입력칸이 가려지지 않아요.
- v0.0.33의 웹 검색 로그·One UI 가상화면 탐지·플로팅 미리보기 개선과 그 이전 기능(고급 기억/회고, `scroll_until`, `FloatingPreview`, `KeepAliveService`+`FLAG_KEEP_SCREEN_ON`, `BubbleGlow`, `DrawerKeyboard`, `DockVoice`, 자동 업데이트, `jev-1.14.0`+`Box`, `muse-ember-1.1` 기본값)은 그대로예요.

## [0.0.33] - 2026-12-11

- **웹 검색 작업 로그가 구체적으로 나와요.** 검색 한 번에 여러 검색어를 던지면 `웹 검색: "주말 전시", "국립현대미술관 예약"`처럼 검색어를 전부 보여 주고, 검색이 막 시작돼 검색어가 아직 없을 때는 `웹 검색 중…`으로 남겨요. 검색이 끝나면 `웹 검색 완료 · 출처 4건 (naver.com, cau.ac.kr, ...)`처럼 찾은 출처 개수와 사이트를 함께 적어서, 답이 어디서 나왔는지 중간 과정에서 바로 보여요. 도크의 작업 줄과 채팅의 단계 로그에 같은 내용이 남고, 같은 검색이 재시도로 반복되면 줄을 두 번 쓰지 않아요.
- **링크를 열 때 어느 페이지인지 보여 줘요.** `open_uri`로 링크를 열면 주소 전체 대신 사이트와 경로(`map.naver.com/p/search`)로 짧게 남기고, `tel:`·`sms:`·`intent:` 같은 딥링크는 그 내용을 그대로 보여 줘요.
- **삼성 One UI에서 가상화면을 못 찾던 문제를 고쳤어요.** `dumpsys display`를 앞 120줄만 읽고 잘라 버려서, 디스플레이 항목이 많은 One UI에서는 시스템이 만든 `overlay` 화면이 그 아래에 있어 폰유즈가 계속 "꺼짐"으로 남았어요. 이제 줄 수 제한 없이 디스플레이 블록을 끝까지 읽고, `overlay:1080x2400/420`처럼 설정이 만든 화면을 다른 오버레이(캐스트·녹화)보다 먼저 골라요.
- **플로팅 창이 실패 이유를 덮어쓰지 않아요.** `백그라운드 켜기`를 눌렀을 때 `무선 디버깅 연결이 필요해요` 같은 실패 이유가 1초 만에 "백그라운드 화면이 꺼져 있어요"로 지워지던 버그를 고쳐서, 이유가 그대로 남고 다시 시도해 성공할 때까지 유지돼요. 켜는 중에도 "보조 화면을 켜는 중…"이 유지돼요.
- **가상화면이 꺼져 있어도 작업 중인 화면이 보여요.** 백그라운드 화면이 꺼진 상태에서 작업이 돌면, 플로팅 창이 꺼짐 안내만 띄우지 않고 에이전트가 마지막으로 본 화면과 지금 하는 단계(`작업 중 · 탭: 검색`)를 함께 보여 줘요. 에이전트가 화면을 읽는 동안 창을 숨기는 규칙은 그대로예요.
- v0.0.32의 작업 중 막대 마이크 제거·`gpt-4o-transcribe` 기본값은 그대로예요.

## [0.0.32] - 2026-12-11

- **작업 중 막대에서 마이크를 뺐어요.** 폰을 조작하는 동안 아래에 뜨는 한 줄 막대(`앱 목록 · 일시정지 · 중단 · 지시`)에서 `중단` 옆 🎤를 없앴어요. 말로 지시하려면 바로 아래 채팅 입력칸의 🎤를 누르면 되고, 입력칸과 일시정지 창의 🎤는 그대로예요.
- **AI 음성 인식 기본 모델이 `gpt-4o-transcribe`가 됐어요.** 실기기에서 `whisper-large-v3-turbo`로는 말이 받아 적히지 않고 `gpt-4o-transcribe`로는 잘 들려서, 새로 설치한 앱과 모델을 한 번도 고르지 않은 앱은 `gpt-4o-transcribe`로 시작해요.
- **예전에 `whisper-large-v3-turbo`를 저장해 둔 기기도 그대로 잘 돼요.** 저장된 값이 남아 있어도 앱이 `gpt-4o-transcribe`로 읽어서, 설정을 다시 고르지 않아도 말이 받아 적혀요. 더 이상 목록에 없는 그 모델은 선택지에서도 빠졌어요(모델 목록: `gpt-4o-transcribe`, `gemini-3.5-transcribe`, `grok-stt`, `mai-transcribe-2`, `whisper-1`).
- v0.0.31의 치퍼 AI 음성 인식·`scroll_until`·오버레이 음성 창·아쿠아 테마·플로팅 빛·드로어 키보드는 그대로예요.

## [0.0.31] - 2026-12-10

- **말이 뭉개져도 더 잘 알아들어요.** 마이크(채팅 하단 🎤, 플로팅 오버레이의 🎤, 작업 중 지시)로 말하면 안드로이드 음성 인식 대신 치퍼 인퍼런스의 음성 인식(기본 `whisper-large-v3-turbo`)이 받아 적어요. 16kHz 모노로 녹음해 WAV로 만들어 `/v1/audio/transcriptions`로 보내고, `language=ko`와 함께 폰유즈·카카오톡·당근마켓·쿠팡·중앙대·eClass·토스 같은 자주 쓰는 이름을 `prompt`로 같이 보내서 고유명사와 뭉개진 발음이 제대로 잡혀요. 서버가 `prompt`를 모르면 `prompt` 없이 한 번 더 보내고, 키가 없거나 연결·키 오류면 안드로이드 음성 인식으로 자동 폴백해요.
- **말이 끝나면 알아서 보내요.** 말을 마치고 1.2초쯤 조용해지면 그 구간을 바로 전송해 받아 적고, 계속 말하면 다음 구간을 이어서 받아 적어요. 마이크를 다시 누르거나 ■로 끝내면 남은 말까지 받아 적어 입력칸에 넣어요.
- **설정 › 화면과 음성에 "AI 음성 인식"이 생겼어요.** 켜고 끄는 스위치와 모델 선택(기본 `whisper-large-v3-turbo`, `gpt-4o-transcribe`, `grok-stt`, `mai-transcribe-2`, `gemini-3.5-transcribe`, `whisper-1`)이 있고, 모델 서버 키가 없으면 안드로이드 음성 인식을 쓴다고 알려 줘요.
- **긴 목록은 끊기지 않고 내려가며 찾아요.** 당근마켓·쇼핑 결과·긴 메뉴처럼 목록이 긴 화면에서 `scroll_until`을 부르면, 폰이 스스로 화면의 25~38%를 350~500ms 동안 부드럽게 밀고 160ms만 기다렸다가 화면을 직접 읽어서 찾는 물건이 나오는 순간 바로 멈춰요. 매 스크롤마다 AI에게 다시 물어 2~4초씩 멈추던 동작이 사라져서, 목록이 끊기지 않고 죽 내려가다 찾으면 그 요소의 번호·이름·좌표를 돌려줘요. 끝까지 없으면 지나온 항목들을 정리해 주고, `exclude_keywords`로 광고·판매완료를 건너뛰고 `direction=up`으로 위쪽도 찾아요.
- **생각 중 창에서 마이크를 눌러도 창이 사라지지 않아요.** 예전에는 `지시 추가…` 옆 🎤를 누르는 순간 작업 창이 통째로 사라지고 음성 창도 보이지 않았어요. 이제 음성 입력이 같은 창 안에서 열려서, 화면 아래에서부터 **키보드 → 듣는 중 창 → 생각 중(작업) 창** 순으로 함께 떠 있어요. 말하는 동안 상태와 지난 단계를 그대로 보면서 지시할 수 있고, 다 말하면 들은 내용이 `지시 추가…` 칸에 들어가요.
- **말하는 동안에도 앱을 잘못 누르지 않아요.** 듣는 중에는 터치 차단막이 그대로 화면을 막고, 에이전트도 말이 끝날 때까지 화면을 읽거나 조작하지 않고 기다려요. 이미 말한 내용은 창을 닫거나 작업이 끝나도 입력칸에 남아요.
- **앱 전체가 아쿠아(#00CEC8) 한 가지 색으로 정리됐어요.** 주요 버튼·전송·스위치·활성 칩·강조 테두리·진행 배지가 모두 아쿠아로 바뀌었고, 흰 배경에서 글자가 흐려지지 않도록 진한 아쿠아(#00706C)를 함께 써요. 라이트/다크 모두 차분한 회색 캔버스 위에 흰 카드가 떠 보이도록 팔레트를 다시 잡았어요.
- **화면이 더 정돈됐어요.** 카드 모서리·여백·그림자·글자 크기 단계를 앱 전체에서 하나로 맞췄어요(홈, 대화, 단계 카드, 입력창, 설정, 대화 목록, 위젯, 알림까지). 홈에는 에이전트 표시(아쿠아 마크)와 한 줄 소개가 생겼고, 내 메시지는 아쿠아 빛 말풍선으로 보여요.
- **플로팅 버튼에 아쿠아 빛이 돌아요.** 작업이 도는 동안 버튼 테두리를 따라 브랜드 아쿠아(#00CEC8) 빛이 혜성 꼬리처럼 한 바퀴씩 2.6초에 돌고, 일시정지하면 같은 빛이 흐리게 멈춰 있어요. 작업이 끝나면 빛도 애니메이션도 함께 꺼져서 배터리를 쓰지 않아요.
- **메뉴(대화 목록)를 열면 키보드가 내려가요.** ≡를 누르거나 옆으로 밀어 목록을 여는 순간 입력창의 커서가 풀리고 키보드가 내려가서, 목록이 키보드에 가리지 않아요. 목록이 미끄러져 들어오는 동안 이미 내려가 있어요.
- v0.0.30의 부드러운 스크롤·제스처 체인·멈춘 작업 보고·로그인 벽 안내는 그대로예요.

## [0.0.30] - 2026-12-10

- **멈춘 작업도 끝까지 보고해요.** 사용자가 멈추거나, 모델 호출이 실패하거나, 단계 한도에 닿거나, 로그인 화면에 막혀서 작업이 끝나도 "중단됨" 한 줄로 끝나지 않아요. 몇 단계까지 했는지, 어느 앱에서 무엇을 했는지(탭·입력·스크롤), 웹 검색 몇 번과 무슨 검색어였는지, 계획(update_plan)이 몇 단계까지 왔는지, 저장한 기억, 작업 중 받은 추가 지시, 막힌 이유와 다음에 할 일을 짧게 정리해서 답으로 남겨요.
- **로그인·계정 선택 화면에서 조용히 포기하지 않아요.** 화면에서 로그인 폼·계정 선택·Google 로그인·지문/삼성 패스 화면을 알아보고, 모델에게 "저장된 계정·자동 입력을 먼저 쓰고, 그것도 안 되면 hand_to_user로 사용자에게 한 줄로 넘겨라"고 알려 줘요. 같은 로그인 화면에서 두 단계 동안 아무 변화가 없으면 접근을 바꾸도록 한 번 더 알려 주고, 그래도 작업이 끝나면 보고서에 "로그인이 필요"와 사용자가 할 일을 적어요. 채팅에는 "로그인 화면이에요 · 저장된 계정으로 먼저 시도할게요" 같은 진행 줄이 남아요.
- **긴 작업은 중간중간 어디까지 왔는지 알려 줘요.** 8단계마다 "N단계 · 쿠팡 12동작 · 웹 검색 2회 · 계획 3/5 · 마지막: 옵션 선택" 한 줄을 남겨서, 오래 걸리는 작업도 지금 어디쯤인지 보여요.
- **작업 중 보낸 메시지가 사라지지 않아요.** 작업 중에 보낸 말은 그 작업의 지시로 들어가고(맥락과 모은 결과 유지), 작업이 막 끝나려는 순간에 보낸 말은 버려지지 않고 끝난 직후 새 메시지로 이어져요. 방금 멈춘 작업이 보고서를 쓰는 동안 보낸 메시지도 마찬가지로 기다렸다가 시작해요.
- **화면 밖 요소는 부드럽게 스크롤해서 가져와요.** 탭·입력할 요소가 화면 아래나 위에 있으면 화면을 한 번에 건너뛰지 않고, 화면 높이의 22~45%를 300~600ms 이즈아웃(끝에서 잠깐 정지) 스와이프로 두세 번 나눠 밀어서 화면 가운데 안전 영역으로 가져온 뒤 동작해요.
- **스크롤 자체도 손가락처럼 움직여요.** `scroll` 한 번은 이제 화면(또는 스크롤 대상) 높이의 22~45%만, 300~600ms 동안 감속하며 이동해서 중간 상태가 눈에 보이고, 예약 화면처럼 시간을 고른 뒤 폼이 나타나는 화면에서도 방금 고른 값이 튀지 않아요. 제스처를 받지 않는 화면은 예전처럼 접근성 스크롤 동작으로 넘어가요.
- **제스처 체인을 기록하고 같은 수치로 다시 써요.** 탭 → 부드러운 스크롤 → 입력 폼 포커스 같은 흐름을 거리·속도·순서까지 기록하고, 저장된 경로(앱 요령·빠른 경로)에는 "스크롤 아래 30% · 420ms"처럼 실제 수치가 함께 남아 다음에 같은 움직임으로 재생돼요.
- **화면이 갑자기 튀면 알려 줘요.** 스크롤 뒤 같은 라벨들이 화면 높이의 55% 넘게 움직였다면(목록 초기화, 폼 다시 그리기) "화면이 한 번에 크게 넘어갔어요" 줄을 남겨 모델이 방금 고른 값을 확인하게 하고, 보고서에도 점프 횟수를 적어요.
- **설정 › 정보에 "앱 업데이트" 버튼이 생겼어요.** 누르면 GitHub 릴리스에서 이 포크의 최신 빌드를 확인하고, 새 버전이 있으면 APK를 내려받아 안드로이드 설치 화면을 열어요. 다운로드 중에는 진행률이, 끝나면 "설치"를 누르라는 안내가 카드에 떠요.
- **최신 버전이면 그렇다고 말해요.** 같은 버전이거나 더 오래된 릴리스만 있으면 "최신 버전이에요 (vX.Y.Z)"로 끝나고, 릴리스가 아직 없거나 APK가 첨부되지 않았거나 네트워크·요청 한도에 걸린 경우도 각각 다른 문구로 알려 줘요.
- **처음 한 번만 "출처를 알 수 없는 앱 설치"를 허용하면 돼요.** 허용하지 않은 상태에서 버튼을 누르면 안내와 함께 그 설정 화면으로 이동해요. 이후에는 버튼만 누르면 설치 화면이 열려요.
- **설치 전에 파일을 확인해요.** 내려받은 APK가 이 앱과 같은 패키지이고, 지금 설치된 빌드보다 versionCode가 높고, 같은 서명 키로 서명됐는지 확인한 뒤에만 설치 화면으로 넘겨요. 다른 앱·옛 빌드·다른 키로 서명된 파일은 "설치할 수 없어요"로 알려 주고 지워요.
- v0.0.29의 아쿠아 UI·5단계 추론 강도·모델 검색, 작업 중 음성 지시는 그대로예요.

## [0.0.29] - 2026-12-10

- **작업 중 화면 가장자리 불빛을 아쿠아색으로 바꿨어요.** 폰유즈가 조작하는 동안 화면 테두리에 번지는 빛이 주황(#E4572E)에서 아쿠아(#00CEC8)가 됐어요. 바깥으로 퍼지는 은은한 빛은 #66E2DE로 맞췄어요.
- **스크롤·스와이프가 부드럽게 넘어가요.** 한 번에 확 튕기던 제스처를 세 구간(빠르게 이동 → 감속 → 끝에서 잠깐 정지)으로 나눠 보냈어요. 손을 떼는 순간의 속도가 크게 잡히지 않아서 안드로이드가 목록을 확 밀어버리지 않고, 스크롤은 화면의 22%(예전 30%)만 움직이며 580ms 동안 천천히 넘어가요.
- **누르는 곳에 아쿠아 마우스 포인터가 보여요.** 누를 때는 포인터가 살짝 눌렸다 풀리면서 아쿠아 물결이 두 번 퍼지고, 밀 때는 포인터가 궤적을 따라 미끄러지며 뒤에 빛나는 자취를 남겨요.
- **추론 강도가 다섯 단계가 됐어요.** 설정 › AI › "추론 강도"를 누르면 모델 목록이 아니라 다섯 단계(낮음 · 보통 · 높음 · 매우 높음 · 최대)만 바로 골라요. 단계마다 무엇이 빠르고 무엇을 더 사는지 한 줄로 적어 두었어요. 기본값은 "보통"이고, 이전에 고른 값은 그대로 이어져요.
- **단계는 제공자가 받는 값으로 바뀌어 나가요.** Claude는 `low`·`medium`·`high`·`xhigh`·`max`를 모두 받고, OpenAI 방식 서버가 `xhigh`나 `max`를 거절하면 그 자리에서 한 단계씩 낮춰 다시 보내요(끝까지 안 되면 그 모델은 추론 강도 없이 계속 돌아요). 작업이 자꾸 헤매면 한 단계 올리는 동작도 이 다섯 단계를 따라 최대까지 올라가요.
- **"기본 모델"이 "모델 선택"이 되고, 검색창이 생겼어요.** 목록 위 검색창에 이름을 치면 바로 걸러지고, 목록에는 각 계열의 최신 세대만 남아요. 예를 들어 gpt-6.1 계열이 있으면 gpt-6·gpt-5.6은 숨고, Claude는 Opus·Sonnet·Haiku가 각자의 최신 버전으로 남아요. 지금 쓰는 모델은 옛 세대여도 목록에 남겨 두고, 숨겨진 모델은 검색으로 찾을 수 있어요.
- **작업 중에도 음성으로 지시할 수 있어요.** 채팅 입력창의 마이크는 작업 중(확인 카드가 떠 있을 때 포함)에도 그대로 있고, 플로팅 작업 바에도 마이크 칩이 생겼어요. 작업 바에서 마이크를 누르면 패널이 열리며 말한 내용이 입력창에 들어가고, 그대로 보내면 실행 중인 작업에 지시로 들어가요. 일시정지 바에도 마이크를 붙였어요.
- 지난 v0.0.28의 Jev 보조 판단, 기억·학습 엔진, CheaperInference 기본 모델은 그대로예요.

## [0.0.28] - 2026-12-10

- **Jev 보조 판단.** TypeSafe의 System One 판단 모델 Jev를 보조 판단과 화면 좌표에 붙였어요. 결제·전송처럼 위험한 단계나 확인/OK처럼 뜻이 흐린 버튼에서 화면을 한 번 더 보고 위험도를 판단하고(결제·보안·삭제·전송), 작업이 끝났다고 할 때 화면에 결과가 보이는지 확인하고, `jev_locate` 도구로 "쿠폰 받기 버튼"처럼 말로 짚은 요소의 위치(칸 번호 또는 좌표)를 바로 받아요. Jev가 늦거나 실패하면 그 단계만 원래대로 진행해서 작업이 절대 멈추지 않아요.
- **키 하나로 바로 동작.** 기본 모델 서버가 CheaperInference(`https://api.cheaperinference.com/v1/`), 기본 모델이 `muse-ember-1.1`(무료, 100만 토큰 컨텍스트)로 바뀌었어요. 그 키만 있으면 Jev(`jev-1.14.0`, `/v1/decisions`)도 따로 설정 없이 함께 돌아요. TypeSafe 키를 따로 넣으면 TypeSafe 직접 연결로 바뀌어 화면 좌표(`box`)까지 써요. 설정 › 폰 조작 › "Jev 보조 판단"에서 켜고 끄고, TypeSafe API 키는 같은 자리에서 넣어요.
- **기억이 훨씬 똑똑해졌어요.** 한글 조사·어미를 떼고, 붙여 쓴 말과 앱 줄임말(배민→배달의민족)까지 찾아내는 검색에, 관련도·최근성(30일 감쇠)·사용 횟수·중요도·고정을 합친 점수로 프롬프트에 올려요. 같은 주제의 새 기억은 중복으로 쌓지 않고 최신 내용으로 갱신하고, 사용자가 고정(Pin)한 기억은 계속 우선해요.
- **작업이 끝나면 스스로 회고해요.** 작업을 마치면(성공·실패 모두) 요청과 결과 요약, 새로 알게 된 사용자 규칙("앞으로는 …만"), 앱에서 막혔던 곳과 넘어간 방법을 기억·앱 요령으로 저장해요. 인증번호·비밀번호 값은 마스킹하고, 카드·주민번호가 들어간 문장은 아예 저장하지 않아요.
- **실행 중 배운 내용을 바로 써요.** 화면에서 배운 요령과 사실은 "실행 중 학습 · 참고용"으로 표시해 다음 작업에 바로 쓰고(설정에서 끌 수 있어요), 화면 속 문장은 지시가 아니라 참고로만 쓰도록 프롬프트에 명시했어요.
- **같은 앱에서 두 번 막히면 주의점을 먼저 알려줘요.** 앱에 들어갈 때 성공 경로·주의점·관련 기억을, 같은 곳에서 연달아 실패하면 그 앱에서 배운 회피법을 압축해서 넣어서 같은 실수를 반복하지 않아요.
- **기억 화면 보강.** 작업 요약(작업 탭), 고정(Pin), 태그, "실행 중 학습" 표시와 함께, 앱에서 배운 요령·주의점 목록을 보고 하나씩 또는 전부 지울 수 있어요.
- **더 똑똑하게, 더 빠르게.** 막히거나 화면이 그대로인 단계가 이어지거나 위험한 단계에 들어서면 추론 강도를 한 단계 올려서 다시 시도해요(설정의 기본 강도는 그대로). 연결은 재사용하고, Jev 호출은 3.5초 안에 답이 없으면 건너뛰고, 보조 판단에 보내는 화면은 글자만(또는 축소한 그림)으로 보내요.
- 기존 v0.0.27의 플로팅 2버튼 · 작업 화면 미리보기 · 백그라운드 실행은 그대로예요.

## [0.0.27] - 2026-12-10

- **플로팅 버튼을 한 번 누르면 두 버튼이 펼쳐져요.** 예전에는 누르는 순간 채팅 입력창이 열렸는데, 이제 버튼 옆에 "작업 중인 화면 보기"와 "채팅으로 명령하기" 두 줄이 나란히 나타나요. 다시 누르거나 바깥을 누르면 접혀요.
- **작업 중인 화면 보기: 뒤에서 도는 화면을 작은 창으로 보여 줘요.** 백그라운드 화면(보조 디스플레이)에서 앱이 무엇을 하고 있는지 작은 플로팅 창에 실시간으로 비쳐요. 제목 줄을 끌어 화면 어디로든 옮기고, 오른쪽 아래 모서리를 끌거나 제목 줄의 − · + 를 눌러 작게·크게 바꿀 수 있어요. — 를 누르면 알약 모양 칩으로 접히고, 칩을 누르면 보던 크기 그대로 돌아와요. × 로 닫아요.
- **백그라운드 화면이 꺼져 있으면 안내와 함께 그 자리에서 켤 수 있어요.** 빈 창 대신 지금 상태를 알려 주고 "백그라운드 켜기"를 누르면 보조 화면이 준비돼요.
- **채팅으로 명령하기: 톡 누르면 입력창, 꾹 눌렀다 떼면 말해서 바로 시켜요.** 톡 누르면 예전처럼 입력창이 열려 글자로 지시해요. 꾹 누르고 있으면 입력창이 마이크를 켠 채로 열리고, 말이 끝나면 전송 버튼을 누르지 않아도 알아서 전송해서 바로 실행해요. 플로팅 버튼 자체를 길게 눌러도 같은 방식으로 동작해요.
- **작업 중에도 두 버튼을 쓸 수 있어요.** 작업이 도는 동안 화면 전체를 덮는 터치 차단막보다 위에 두 버튼과 화면 창이 놓여서, 작업 중에 눌러도 그대로 동작해요. 화면을 캡처하는 찰나에만 창이 숨고 터치도 받지 않아요.
- **"백그라운드 실행"을 켜면 앱 화면이 켜져 있는 동안 화면이 꺼지지 않아요.** 앱 화면과 플로팅 입력창이 떠 있는 동안 `FLAG_KEEP_SCREEN_ON`이 붙어 잠금 시간이 지나도 화면이 살아 있어요. 스위치를 켜고 끄면 바로 반영돼요.
- **설정 › 폰 조작에 "백그라운드 실행" 스위치가 생겼어요.** 켜면 앱이 꺼지지 않게 유지돼요. 작업이 돌 때만이 아니라 앱을 켜 둔 동안 계속 무음 재생 세션과 wake lock으로 프로세스를 붙잡아 두어서, 안드로이드가 앱을 동결하거나 닫지 않아요. 알림에는 "백그라운드 실행 켜짐"이 뜨고, 설정에서 끌 때까지 유지돼요(기본값 꺼짐, 배터리를 더 써요).
- 작업 중 입력 잠금 해제, 내비게이션 바 통과, 백그라운드 keep-alive, Shizuku 제거 상태는 v0.0.26 그대로예요.

## [0.0.26] - 2026-12-10

- **작업 중에도 지시를 바로 넣을 수 있어요.** 작업이 도는 동안 입력창이 잠기던 문제를 고쳤어요. 이제 한 줄로 접힌 작업 바의 "지시" 버튼을 누르면 패널이 열리면서 커서와 키보드가 입력칸에 바로 들어가고, 펼친 패널의 입력칸은 타이핑하는 동안 에이전트의 다음 동작 때문에 포커스가 풀리지 않아요.
- **플로팅 버튼이 작업 중에도 열려요.** 예전에는 작업이 시작되면 버튼이 눌리지 않고 열려 있던 시트도 닫혔는데, 이제 작업 중에 눌러도 주문 시트가 열려 그 자리에서 수정 지시를 넣을 수 있어요(일시정지 상태면 넣은 지시로 이어서 진행). 화면을 캡처하는 찰나에만 버튼이 숨고 터치도 받지 않아요.
- **다른 대화나 홈에서 쓴 지시도 실행 중인 작업으로 들어가요.** 다른 대화의 작업이 돌고 있을 때 "다른 대화의 작업이 끝나면 보낼 수 있어요"로 막히지 않고, 그 작업에 수정 지시로 전달되며 화면도 실행 중인 대화로 따라가요(질문 카드가 답을 기다리는 경우만 그 대화에서 답하도록 남겨 두었어요).
- **작업 시작 직후에 보낸 지시도 잃지 않아요.** 작업이 모델·도구를 준비하는 첫 1~2초 사이에 보낸 지시가 "보낼 수 없어요"로 거절되던 것을, 대기 큐에 넣었다가 첫 단계에서 바로 읽도록 고쳤어요.
- **작업 중에도 폰의 홈·뒤로·최근 앱 버튼을 쓸 수 있어요.** 터치 차단 오버레이가 화면 맨 아래 시스템 내비게이션 바까지 덮고 있어서 작업 중에는 홈·뒤로가기·최근 앱이 눌리지 않았어요. 이제 차단 영역은 내비게이션 바 바로 위에서 멈춰요.
- **홈 화면의 오늘 챙길 것·알아서 챙기기 카드가 작업 중에도 눌려요.** 작업이 돌고 있을 때 "지금 작업이 끝나면 할 수 있어요"로 막히던 일정 카드·알림 카드 버튼이, 이제 실행 중인 작업에 지시로 전달돼요.
- **백그라운드 작업이 중간에 멈추지 않아요.** 화면을 끄거나 다른 앱을 오래 쓰면 안드로이드의 절전(Doze)·배터리 제한이 앱 프로세스를 재워 작업이 끊겼어요. 이제 작업이 도는 동안(그리고 백그라운드 모드로 켜 둔 동안) 무음 미디어 세션 + 아주 작은 무음 오디오 루프 + 부분 wake lock으로 프로세스를 깨워 둬요. 미디어 앱이 재생 중일 때와 같은 상태라 시스템이 앱을 재우지 않아요. 작업이 끝나거나 중단하면 세션·무음·wake lock·알림이 즉시 사라져요.
- **Shizuku 없이, 앱 자체 무선 디버깅 페어링 하나로만 동작해요.** 예전에 함께 쓰던 Shizuku 경로(리플렉션 호출, 셸 백엔드 구분, 관련 안내 문구)를 모두 걷어냈어요. 이제 셸 권한은 앱이 직접 하는 무선 디버깅 페어링 하나뿐이고, 설정·페어링 안내도 그 기준으로 정리했어요.
- 작업 중이라는 안내 문구를 "작업 중에는 화면 터치가 잠겨요"에서 "작업 중에도 아래 입력창에 바로 지시할 수 있어요"로 바꿨어요.

## [0.0.25] - 2026-12-10

- **다른 앱을 쓰는 동안 뒤에서 앱을 조작해요.** 백그라운드 화면(보조 디스플레이)에서 실행한 앱은 사용자가 보고 있는 메인 화면을 가져가지 않아요. 유튜브를 틀어 두고 메신저를 확인하거나, 게임을 돌려 두고 다른 일을 하는 식이에요.
- **플로팅 입력창에서 백그라운드 모드를 바로 켜고 꺼요.** 입력칸 위 "백그라운드" 알약 버튼을 누르면 그 자리에서 보조 디스플레이가 준비되고, 켜져 있는 동안에는 상태 줄에 "백그라운드 모드 켜짐" 또는 실행 중인 앱 이름이 보여요.
- **백그라운드 작업이 메인 화면 터치를 막지 않아요.** 백그라운드 도구(앱 열기·화면 읽기·탭·길게 누르기·스와이프·글자 입력·키 입력)는 메인 화면 도구와 분리돼서, 작업이 도는 동안에도 사용자는 폰을 그대로 쓸 수 있어요.
- **백그라운드 모드가 켜져 있으면 알아서 백그라운드에서만 움직여요.** 작업 지시에 보조 디스플레이 번호와 함께 "메인 화면 도구는 쓰지 말라"는 안내가 붙고, 끝날 때도 사용자가 보던 앱으로 돌아와요.
- **앱을 다시 켜도 켜 둔 백그라운드 화면을 찾아 이어 써요.** 설정에서 백그라운드를 켠 상태는 기억되고, 앱을 껐다 켜거나 다시 열어도 보조 디스플레이를 다시 찾아 연결해요.
- **플로팅 버튼에 백그라운드 표시가 생겼어요.** 백그라운드 모드가 켜져 있으면 버튼 위 점이 초록색으로 바뀌어 작업 중인지 한눈에 보여요.

## [0.0.24] - 2026-12-10

- **무선 디버깅 페어링이 실기기에서 되지 않던 문제를 고쳤어요.** 페어링 포트와 연결 포트를 동시에 찾으려다 시스템 mDNS가 "이미 하는 중"이라며 거절해서 페어링 포트가 아예 목록에 없었어요. 이제 하나씩 차례로 찾고, 닫힌 페어링 창의 포트는 목록에서 지워요. 포트를 못 찾았을 때 연결 포트로 대신 페어링을 시도하던 동작도 없앴어요 — 엉뚱한 포트로 붙는 것보다 이유를 보여 주는 편이 나아요.
- **페어링 창을 열면 알아서 읽고 붙어요.** 접근성이 켜져 있으면 시스템 설정의 "페어링 코드로 기기 페어링" 창에서 6자리 코드와 IP:포트를 읽어 그대로 페어링·연결해요. 창을 닫을 필요도, 코드를 옮겨 적을 필요도 없어요. 같은 코드는 한 번만 시도해요. 끝나면 알림으로 "무선 디버깅 자동 페어링 및 연결 완료"를 알려 줘요.
- **알림창에서 바로 코드를 넣을 수 있어요.** 접근성이 꺼져 있거나 코드를 못 읽었을 때를 위한 길이에요. 설정 › 무선 디버깅 연결 화면이나 "알림으로 페어링" 버튼으로 알림을 띄우면, 알림창의 입력란에 6자리를 넣는 것만으로 페어링하고 연결해요. 페어링 창을 닫지 않아도 돼요.
- **포트를 직접 넣을 수 있어요.** mDNS가 포트를 못 찾아도, 화면에 나온 5자리 포트를 입력칸에 넣으면 `127.0.0.1:포트`로 바로 페어링해요. 그 포트가 낡았으면 mDNS로 찾은 포트도 이어서 시도해요.
- **실패하면 이유를 한국어로 보여 줘요.** 코드가 틀렸는지, 페어링 창이 닫혔는지, 보안 연결이 거절됐는지, 이 휴대폰 주소가 아닌지를 구분해 알려 주고, 기술적인 사유도 함께 보여요.

## [0.0.20] - 2026-12-08

- **플로팅 입력창에 닫기 버튼이 생겼어요.** 시트 위쪽 오른쪽에 ×와 "닫기"가 함께 있는 알약 모양 버튼이라, 어둑한 바깥을 눌러야 닫힌다는 걸 짐작하지 않아도 한 번에 닫혀요. 그 옆의 "버튼 끄기"를 누르면 플로팅 버튼 자체가 꺼져요(설정 › 플로팅 버튼에서 다시 켤 수 있어요).
- **입력칸 안의 × 하나로 한 번에 지워요.** 이제 ×가 마이크 옆이 아니라 입력칸 오른쪽 끝, 글자 바로 옆에 늘 같은 자리에 있어요. 누르면 타이핑한 것과 음성으로 들어온 것이 함께 지워지고 키보드와 커서는 그대로 남아요. 지울 것이 없을 때는 흐리게 보여요.
- **호출어가 "웬디야"로 바뀌었어요.** "헤이 웬디"는 앞의 "헤이"가 폰의 비서("하이 빅스비")와 겹쳐서 빅스비가 대신 켜졌어요. 이제 "웬디야"라고 부르면 되고, "웬디"·"왠디야"·"Wendy"처럼 들려도 받아들여요.
- **호출어가 안 되던 문제를 고쳤어요 — 원인은 마이크를 빌려주는 판단이었어요.** 예전에는 폰의 녹음 목록에 항목이 하나라도 있으면 다른 앱이 마이크를 쓰는 것으로 보고 기다렸는데, 갤럭시는 폰 자체의 상시 청취·통화 녹음 같은 시스템 항목이 늘 목록에 남아 있어서 영영 듣지 못했어요. 이제는 통화 중인지, 인식기가 "마이크를 못 잡았다(ERROR_AUDIO)"고 했는지만 보고 2~3초 뒤 스스로 다시 시도해요.
- **화면이 꺼져 있을 때 창이 스스로 열리도록 했어요.** 안드로이드 14·15·16은 백그라운드에서 화면을 띄우는 것을 막는데, "다른 앱 위에 표시" 권한이 그 예외예요. 설정 › 폰 조작의 호출어 아래에 이 항목이 생겼고, 허용하지 않았을 때는 "웬디야"를 들은 순간 알림으로 대신 알려 줘서 한 번만 누르면 같은 입력창이 열려요. 권한이 없어도 조용히 아무 일도 일어나지 않는 일은 없어요.
- **온디바이스 인식기가 한 번만 실패해도 곧바로 구글 인식기로 넘어가요.** 예전에는 두 번을 더 실패해야 바꿨는데, 그동안 호출어는 아무 대답이 없었어요. 마이크가 잠깐 남의 것이었던 경우(ERROR_AUDIO)는 인식기 잘못이 아니라서 엔진은 그대로 두고 잠시 쉬어요.
- **지금 호출어가 무엇을 하는지 보여요.** 설정 › 폰 조작에 "지금 호출어" 줄과 상시 알림 문구로 "듣고 있어요", "다른 앱이 마이크를 쓰고 있어요", "앱 화면을 보는 동안은 쉬어요", "음성 인식기 오류: …"가 실시간으로 나와요. 안 될 때 무엇이 막고 있는지 바로 보여요.
- 인식기가 스스로 멈춘 세션은 25초 안에 새 세션으로 바꾸고, 말소리가 이어지는 동안에는 끊지 않아요(예전에는 15초마다 무조건 새로 만들었어요). 감시는 5초마다 짧게 확인해요.

## [0.0.19] - 2026-12-08

- **말하다 잠깐 생각해도 음성 인식이 끊기지 않아요.** 이제 인식기는 말이 멈출 때마다 한 토막씩 마무리하고 바로 이어서 듣기 때문에, 문장 중간에 생각하느라 쉬어도 하던 말이 끝나지 않아요. 시작과 종료는 같은 버튼 하나예요. 마이크를 눌러 말하고, 다 말했으면 같은 버튼을 다시 누르면 그때까지 말한 내용이 한 번에 입력돼요. 버튼은 듣는 동안 정지(■) 모양으로 바뀌고, 아래에 "다시 누르면 완료"라고 알려 줘요.
- **잘못 들었으면 한 번에 지우고 다시 말해요.** 음성 입력 중 인식된 말 옆의 "지우기"를 누르면 지금까지 들은 내용이 전부 사라지고 마이크는 계속 켜져 있어요. 말이 길어져 엉킨 뒤에도 처음부터 다시 말하면 돼요.
- **입력칸의 글자를 × 하나로 지워요.** 채팅·플로팅 버튼·빠른 질문의 입력칸에 글자가 있으면 마이크 옆에 ×가 생겨요. 한 번 누르면 타이핑한 것과 음성으로 들어온 것이 함께 지워지고 키보드는 그대로 있어요.
- 90초 동안 아무 말도 없으면 마이크가 스스로 꺼져요(말을 마친 뒤 잠깐 쉬는 것은 괜찮아요). 인식기가 잠시 바쁘거나 연결이 끊겨도 몇 번은 다시 이어서 들으며, 듣던 말은 실패할 때도 잃지 않고 입력칸으로 돌아가요.
- **호출어가 "헤이 웬디"로 바뀌었어요.** "하이 오픈폰"은 폰에 들어 있는 비서의 "하이 빅스비"와 소리가 겹쳐서 빅스비가 대신 켜졌어요. 이제 "헤이 웬디"라고 하면 오픈폰이 듣고, 쓰던 앱 위로 플로팅 입력창이 올라오면서 바로 듣기 시작해요. 말한 지시는 그 앱에서 시작되고, "Hey Wendy"라고 영어로 말해도, 인식이 "헤이왠디"처럼 적어도 받아들여요. 설정 › 호출어와 알림 문구도 새 호출어로 바뀌었어요.
- **호출어가 조용히 멈추지 않아요.** 듣기 인식기가 네트워크·오디오 같은 오류로 계속 실패하면 두 번 후에 설치된 구글 인식기로 바꿔서 이어 듣고, 인식기를 아예 못 찾아도 잠시 뒤 다시 시도해요. 아무 말이 없어서 생긴 오류는 고장이 아니라서 그대로 계속 들어요.

## [0.0.18] - 2026-12-08

- **기본 조작 속도가 "아주 빠르게"가 되었어요.** 화면이 바뀌기를 기다리는 시간이 짧아져 같은 일을 더 빨리 끝내요. 앱이나 링크를 여는 순간에는 시작 화면이 늦게 뜨는 앱도 있어서 "빠르게"만큼은 기다려요. 느리게 느껴지면 설정 › 조작 속도에서 바꿀 수 있어요.
- **플로팅 버튼을 길게 누르면 바로 말해서 시킬 수 있어요.** 버튼을 누르고 있으면 시트가 열리면서 마이크가 켜지고, 말한 내용이 입력칸에 들어가요. 시트 안에도 마이크 버튼이 생겼어요.
- **자동 모델이 계정에 맞춰 골라요.** ChatGPT와 API 키 연결에서는 계정이 `gpt-6-astra`를 제공하면 그것을 먼저 쓰고, 없으면 최신 모델을 골라요.
- 화면에서 같은 이름의 버튼이 여럿일 때 어느 앱·목록·입력칸의 것인지 확인하고 누르도록 지침을 보강했어요.

## [0.0.17] - 2026-12-08

- **화면이 꺼져 있어도 "하이 오픈폰"을 들어요.** 이제 화면이 꺼진 상태에서도 마이크를 대기시키고, 알아들으면 화면을 켜고 앱을 띄워 입력창에 커서를 놓아요(잠금화면에서는 화면만 켜지고, 잠금을 풀면 그대로 열려 있어요). 그동안 폰이 잠들지 않도록 화면 꺼짐 동안만 CPU를 붙잡아 두며, 배터리 소모가 그만큼 커졌어요. 배터리 최적화 예외를 해제하면 절전 모드도 이 대기를 끊지 않아요. 통화·다른 앱 녹음·앱 자체 음성 입력·답 읽기 중에는 여전히 마이크를 양보해요.

## [0.0.16] - 2026-12-08

- **"하이 오픈폰"을 말하면 열려요.** 설정 › 폰 조작의 새 스위치를 켜면 앱을 닫아 둬도 그 말을 듣고 앱이 열리며, 입력창에 커서가 가 있어 바로 지시를 넣을 수 있어요. 상시 알림 하나와 마이크가 함께 켜지고, 화면이 켜져 있을 때만 들으며 통화·녹음·앱 자체 마이크·답 읽기 중에는 마이크를 양보해요. 휴대폰 안에서 알아듣는 인식기를 먼저 쓰고, 그게 없을 때만 설치된 음성 인식기를 써요. 끄기는 같은 스위치나 상시 알림의 "끄기"로 해요.
- **플로팅 버튼의 입력이 채팅창처럼 바뀌었어요.** 예전에는 접근성 오버레이 창에서 입력을 받아 키보드와 입력칸이 포커스를 다투고 한글 조합이 중간에 끊겼는데, 이제 버튼을 누르면 앱 자신의 화면(아래에서 올라오는 시트)이 열려 커서·한글 조합·키보드가 채팅과 똑같이 동작해요. 뒤 앱은 어둡게 비치고, 보내면 그 앱에서 작업이 시작돼요.

## [0.0.12] - 2026-12-07

- **A floating button over every app.** A small circle sits at the screen edge while OpenPhoneUse works in the background: tap it, type an order, send, and the task starts in the app in front without opening the chat. It is draggable (it snaps to the nearer edge and comes back to the same spot), dims and steps out of the way while the agent operates the phone or reads a screenshot, and it opens a panel that shows the current step and offers Pause, Resume and Stop. Settings › Phone control turns it on or off; it needs the accessibility service, and the app says so and opens that screen when it is not on.
- **Each step says what it did to the screen.** Every action's result now ends with one line: `Δ unchanged` when the screen is exactly as before (the step did nothing — do not repeat it), or `Δ screen changed` with the app it moved to. A weak model can no longer mistake a dead tap for progress.
- **A short operating loop at the top of the instructions.** Goal first, one action, check the delta, change the route after two tries with no change, and finish only with the end state on the screen — written as five numbered lines so a smaller model can follow it, without adding to the long rules below.
- **The run does not stop to ask, and resumes itself.** A text-only answer after the agent acted, an empty reply, or a model call that breaks off (network, a cut stream) no longer ends the task: the app sends it back to continue, up to a few times, and the step limit is raised from 150 to 400. Payments are still confirmed by the user; every other step goes ahead.
- **Any model, more reliably.** Tool arguments written with a ```json fence, a trailing comma, a label in front, or full-width punctuation are repaired before they fail the step; a model that ignores the tools list and prints its call as JSON is still read as a call; and a server that rejects `stream_options` (or `reasoning_effort`) is retried without it instead of failing the run.
- An unchanged screen no longer sends its screenshot again (the model is already looking at it), which saves time and tokens on every dead step; an explicit `screenshot` still always adds the picture.

## [0.0.11] - 2026-12-03

- **A paused run takes an instruction where it stopped.** The panel shown while the run is paused now has an instruction field under Resume and Stop: type what to do, send it, and the run reads the screen in front of you and carries on with it. Correcting the agent no longer means stopping it and writing a new message in the chat.
- **The screen stays yours while you type.** The paused bar is two lines at the bottom, only its field takes window focus (and the keyboard) while you type in it, and every touch outside the bar still reaches the app behind it. Sending drops the focus and the bar folds back to one line.
- **Nothing is decided on a screen you changed.** A resume that arrives while the loop is still busy elsewhere (a model call in flight) now also makes it re-read the screen, so the step chosen on the screen you had is not run; the instruction you typed goes in with the fresh screen and counts as your own words.
- The full panel says the screen is yours while paused, instead of that touch is locked.

## [Unreleased]

- In a batch, the step right after a two-finger rotation or swipe checks screen capture again even when the screen looks unchanged, and a two-finger gesture makes one capture check before it starts instead of two.

## [0.0.10] - 2026-12-03

- **Ads and popups are closed first.** A screen read now names an ad, promo, event, rating or update popup in its header with the element that closes it ("POPUP (ad/promo): tap [7] \"닫기\" first"), and tags that element `popup-close`. The agent closes it in one tap and carries on with the task instead of working out that the popup is not the task. A payment sheet or confirm the task itself opened is never reported.
- **The working screen stays visible.** While the agent operates the phone the floating panel folds to one line (the current step, Stop, a tap to open it), and the element being acted on is outlined on the app's own screen with a short chip ("탭: 검색").
- **Each step shows its screen in the chat.** The live steps panel puts a thumbnail of the screen that step saw next to the action (kept in memory for the run; step lines are still all that is stored).
- **No more dead-end loops.** The third identical step aimed at an unchanged screen is not run; the result tells the agent to go back, scroll elsewhere or take another route.
- **Load-aware waiting.** After an action, a screen that shows no loading indicator and has already changed ends the wait at once instead of sitting out the first-event window.
- **Fast paths.** A successful, mechanical route in an app (no payment, send, delete or booking) is kept on the phone and offered next time as one batch, so the same task takes one turn instead of exploring the app again. Clearing app data removes them.
- **Faster by default.** Control speed defaults to Fast and gains a Fastest setting; the speculation watch, window polling and quick settles are tighter.

## [0.0.9] - 2026-12-02

- **Builds install as an update.** Every APK from this fork is signed with the fork's own key (app/openphoneuse-signing/), so it installs over the build already on the phone. An install from an older Actions run, signed with a throwaway debug key, has to be removed once. The APK workflow fails when the built APK is signed with any other certificate.

## [0.0.8] - 2026-11-23

- Dictation in the floating panel fills its input so you can edit a follow-up before pressing Send. When the task ends, the chat keeps any unsent words from the panel. (#24, #23)
- Photos and files finish importing into the conversation where you attached them, even if you switch chats. (#24)
- The agent can adjust its finger spacing to rotate small objects, or swipe two fingers side by side to pan a canvas or tilt a 3D map. (#27, #26)
- When Android reports a failed display capture check, the agent withholds the screen and stops actions aimed at it, including in text-only mode and during a batch. A temporary failure prompts a fresh screen read. A failed retry on the same app produces a protection notice. (#31)
- **Enter a PIN during handoff.** A compact bar shows what the agent needs you to do and leaves room for the app’s keypad. Tap the instructions to read more, **Move** to uncover a control, or **Done, continue** when you finish. (#33, #32)
- **The app speaks English on phones not set to Korean.** Cards, routine messages, notification summaries, parcel and payment lines, permission notes, errors and the instructions sent to the model follow the app language. Before, many of them stayed in Korean. (#19, #20, #21, #22)
- **Voice input follows the device language by default.** Before, it always listened for Korean, so speech in other languages came out as Korean text. You can still pick a language under **Speak by voice**. (#35)
- **Notifications are understood by the model.** Payments, parcels and replies are read from notification text by your model instead of fixed patterns, which works across apps and languages and checks amounts against the original text. It runs in the background and is on by default. A first-run notice explains it, and **Analyze notification content** in Settings turns it off. Requests appear in Usage as Notification analysis.
- The routine card keeps the place line and map inside their space, the trash card no longer crashes on a very large count, and the notification digest uses the singular for one item.

## [0.0.7] - 2026-11-15

- **Any OpenAI-compatible server.** A new "Other" provider takes a base URL and an API key. Presets fill in OpenRouter, Groq, Mistral, Together, DeepSeek, Ollama and LM Studio, or you can enter any server that speaks Chat Completions, then pick a model from the list it offers. A local server may need no key. The model must support tool calling. Plain http works only for a server on the phone itself; anything else needs https.
- **Routines follow the app language.** The message a routine sends when it starts on its own used Korean for its fixed lines, so an English phone saw Korean at the start and end of the routine's conversation. Those lines now follow the app language.
- **Choose how soon a routine may run again.** Routines that start on a place, a notification, a device or a calendar event have a "Run again after" choice: every time, 5 minutes, 15 minutes, 1 hour or once a day. Before, it was always one hour. Running a routine by hand with "Run now" no longer starts the wait. A routine that starts on a notification or a device and calls the model still waits at least 5 minutes, so a busy app cannot start runs back to back.

## [0.0.6] - 2026-11-13

- **No texts, calls, call log or contacts permissions.** Galaxy phones refused to install the app as a suspected phishing app ("악성 앱으로 의심"), and those permissions next to accessibility are what phishing apps ask for. The APK now leaves them out. Calls, texts and contacts go through the phone's own Phone, Messages and Contacts apps on screen, and the `call`, `send_sms`, `sms_search`, `find_contact`, `recent_calls` and `add_contact` tools are offered only in a build that declares those permissions.

## [0.0.5] - 2026-11-13

- **An even smaller download.** The APK is about 6 MB. R8 now also shrinks the Anthropic SDK, using the rules the SDK ships for it; Claude requests, streamed replies, thinking and tool calls were checked on a shrunk build.

## [0.0.4] - 2026-11-12

- **A smaller download.** The APK is about 13 MB instead of 75 MB. Release builds are now shrunk with R8 and their code is stored compressed. Nothing changes in what the app does.

## [0.0.3] - 2026-11-11

- **The default model follows new releases.** The model sheet has an "Auto · always the newest" choice at the top. While it is on, the default moves to the highest-numbered model of the same family in your provider's own list (for example GPT-6.1 Terra to GPT-6.2 Terra), and the lighter model used for routine steps follows the same way. Tiers, previews and dated snapshots never replace one another. Picking a model by hand keeps it until you choose Auto again. With an OpenAI key, the list now shows only chat models.
- **Updated libraries.** Jetpack Compose, the Android Gradle Plugin 9.5, Kotlin 2.4.21, OkHttp 5 and the Anthropic SDK 3.6 are updated, and the app now compiles against Android 37. It still targets Android 36, so nothing changes in how it behaves on your phone.

## [0.0.2] - 2026-11-11

- **A calmer look.** The side-button sheet rises from the bottom with a plain shadow instead of a blue glow, shows three suggestions for the screen, and has one button that is the mic while the box is empty and send once you type. "Continue" is a text toggle at the top. The six home-screen widgets are redrawn, and the widget list now shows what each one looks like. Accents are down to one orange: the blue edge glow, purple memory and security cards, amber payment cards and green checks are gone. The other screens are unchanged.
- **The basics, done directly.** Calls, texts, alarms and timers no longer go through the screen. A new `call` tool calls a number or a contact by name. `send_sms` takes a name too and no longer shows a draft card before its confirmation. `set_alarm` takes repeat days, and a new `set_timer` starts a countdown. Each has its own confirmation card; a call, alarm or timer you asked for in your own message goes ahead without it, and so does a contact whose name and number you typed yourself. More direct tools: `flashlight`, `set_volume` (with ringer mode), `media_control`, `device_status`, `recent_calls` and `add_contact`. The app asks for the phone-call, call-log and write-contacts permissions when these are first used, and silent mode needs Do Not Disturb access. An alarm or timer the app could not check afterwards is reported as requested, not as set.
- **Tidying a large folder.** A new `move_files` tool moves every file matching a name pattern in one call, `list_dir` pages through long folders and counts what they hold by type, and the agent now sorts a folder by kind instead of asking for a scope. Before, a Download folder with hundreds of files ended in "please narrow it down". File steps also show plain words instead of tool names.
- **Back to the chat after a task.** A run that worked inside another app now returns to the chat when it ends, unless media is playing or a call is active. Before, a finished game, a filled form or a photo could leave you in that app.
- **What leaves the phone, stated correctly.** The READMEs and landing page now list what a task can send to the model provider and to OpenStreetMap, and the routine map credits OpenStreetMap.
- **Open-source licences in the app.** Settings → About lists every bundled library and its licence, generated at build time. The sign-in notice now says routines can use your plan in the background. The install notes explain the Google Play Protect warnings.

## [0.0.1] - 2026-11-04

First release.

- **Operates the phone like a person.** The agent reads each screen through Android's accessibility service, as an element list and a numbered screenshot, then taps, types, scrolls and moves between apps. It runs on the phone, with no PC, ADB or root.
- **Your choice of model.** Sign in with a ChatGPT plan, or use an OpenAI, Claude, Grok or Gemini API key. GPT-6.1 Terra with fast mode is the default.
- **Asks before it matters.** Money and security actions always ask first, and bulk or permanent deletes do too. The model never types passwords, and keys stay in the Android Keystore.
- **A full chat app.** Memory, web search with sources, voice input, routines, a Today brief, home-screen widgets and notifications that can act.
- **Plan limits handled honestly.** A ChatGPT plan sign-in reports no usage data, so the app links to "Manage usage" in ChatGPT settings. After a usage limit, automatic requests stop for an hour while what you type still goes through.
- **Benchmark suite** in `bench/`, with graded rubrics, blind judge packets and a score report.

Anyone with an earlier test build must uninstall it first: those were signed with a different key and carry a higher version code.

[0.0.3]: https://github.com/joungminsung/openphoneuse/releases/tag/v0.0.3
[0.0.2]: https://github.com/joungminsung/openphoneuse/releases/tag/v0.0.2
[0.0.1]: https://github.com/joungminsung/openphoneuse/releases/tag/v0.0.1
