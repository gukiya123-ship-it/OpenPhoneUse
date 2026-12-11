# Changelog

All notable changes to OpenPhoneUse are listed here, newest first. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/). The Android package id is `com.phoneuse`.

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
