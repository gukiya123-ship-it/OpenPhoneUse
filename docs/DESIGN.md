# Daisy Bloom — 디자인 시스템 (v0.0.83)

"진짜 출시되는 앱" 기준으로 앱 전체(채팅·설정·마이·둘러보기·보관함·기억·루틴·예약·알림·커넥터·금고·사용량·오버레이·위젯)를 다시 입힌
디자인 시스템. 앱 아이콘·데이지 마크(`DaisyMark`·`DaisyLogo`·`ic_launcher*`)는 바꾸지 않았다.

## 원칙

- **따뜻한 크림 바탕 + 흰 카드.** 차가운 회색 대신 살짝 크림빛이 도는 바탕 위에 카드를 띄운다.
- **깊은 틸 잉크가 결정한다.** 전송·확인·토글 on·선택 칩처럼 되돌릴 수 있는 "한 번의 행동"만 잉크색으로 채우고,
  나머지는 조용한 파스텔로 나눈다.
- **데이지 아쿠아는 빛.** 꽃잎의 아쿠아(`#2FD8CC`)는 상태 점·진행 표시·작업 중 도는 꽃잎·포커스 링에만 쓴다.
- **8dp 그리드, 넉넉한 여백.** 페이지 좌우 18dp, 카드 안 18dp, 카드 간 14dp, 행 최소 58dp, 카드 24dp 라운드.
- **한 가지 말투.** 색·둥근 모서리·그림자·타이포를 모두 `ui/theme`의 토큰에서만 꺼내 쓴다.

## 색 (라이트 / 다크)

| 역할 | 토큰 | 라이트 | 다크 |
|---|---|---|---|
| 바탕 | `bg` | `#FAF8F4` | `#100F0D` |
| 카드 | `surface` / `elevated` | `#FFFFFF` / `#FFFFFF` | `#1A1916` / `#211F1B` |
| 헤어라인 | `line` / `lineSoft` | `#EFE9E0` / `#F4F0E8` | `#2D2925` / `#23201D` |
| 본문 | `text` / `text2` / `textSub` | `#13201F` / `#3B4847` / `#66736F` | `#F6F2EC` / `#D3CDC5` / `#9C958C` |
| 주 행동 | `primary` / `onPrimary` | `#0E3B3A` / `#FFFFFF` | `#4FE3D6` / `#06211F` |
| 브랜드 아쿠아 | `accent` / `accentText` / `accentSoft` / `accentBorder` | `#2FD8CC` / `#04726D` / `#E3F8F6` / `#BEEFEA` | `#43EBD9` / `#7BF1E7` / `#0E2C2A` / `#1C4C49` |
| 내 말풍선·기억 | `bubble` / `bubbleBorder` · `lavender*` | `#EEEBFF` / `#DBD5FF` · `#6656D9` | `#2B2650` / `#413A73` · `#C4B9FF` |
| 돈·오늘 | `peach*` · `money*` | `#A9582F` / `#FFF0E4` / `#FFD9BF` | `#FFC49B` / `#2E2118` / `#4B3625` |
| 완료·연결 | `sage*` · `success` | `#3C7854` / `#E8F3EA` / `#C9E5D2` · `#2F7D57` | `#9BD8AE` / `#15271B` / `#26412F` · `#7ADFA0` |
| 중지·위험 | `pink*` · `danger*` | `#C2476B` / `#FFEAF0` / `#FFD2DE` · `#BF3B50` | `#FF9FB8` / `#2F1822` / `#4C2533` · `#FF8E9B` |
| 작업 중 | `liveBg` / `liveBorder` / `liveText` · `agentDot` | 아쿠아 소프트 계열 | 아쿠아 다크 계열 |

## 글꼴

- **Pretendard** 4굵기(Regular 400 · Medium 500 · SemiBold 600 · Bold 700)를 `res/font/`에 번들 (SIL OFL 1.1,
  `licenses/pretendard-OFL.txt`). `PlexSans`·`PlexMono` 이름은 그대로 유지해 화면 코드의 import를 건드리지 않았다.
- 숫자·시간·토큰 수는 `MonoStyle`(Pretendard tabular figures, `tnum`, Medium).
- 계층: 페이지 제목 24~26 Bold · 섹션 13.5 Bold(textSub) · 카드 제목 15~16.5 SemiBold · 본문 15.5/23.5 · 캡션 13/18.5 · 칩·버튼 14~15 Medium.

## 형태와 컴포넌트

- `DaisyCard` 24dp 라운드, 1dp 헤어라인, 14dp 소프트 섀도 (다크에선 헤어라인만).
- `DaisyTopBar`(메뉴 42dp 원형 버튼 · 중앙 `DaisyLogoPill` · 오른쪽 버튼) / `DaisySubBar`(뒤로 · 17sp 제목).
- `DaisyLogoPill`: 아쿠아 원 안 데이지 + 이름, 누를 수 있으면 아래 화살표, 작업 중이면 꽃잎이 돈다.
- `DaisyRow`(아이콘 타일 38dp, 13dp 라운드, 톤 accent/lavender/peach/sage/pink) · `DaisyToggleRow` · `DaisyBadge` · `DaisyChip`(선택=잉크) · `DaisyEmpty` · `RoundGlassButton`.
- `PuButton`(50dp, 16dp 라운드; PRIMARY 잉크, OUTLINE 헤어라인, DANGER 소프트 핑크) · `SendCircle`(44dp 잉크/아쿠아) · `StopCircle`(소프트 핑크) · `PuSwitch`(50×30) · `PuRadio`(21dp) · `Segmented`(15dp 트랙 + 흰 알약).
- `DaisyBottomBar`: 떠 있는 캡슐 독(30dp 라운드, 64dp 높이, 18dp 섀도), 열린 탭은 아쿠아 소프트 알약.
- 말풍선: 내 말풍선 라벤더 22dp(아래 오른쪽 8dp), 데이지 답변 흰 카드 24dp(위 왼쪽 8dp).
- 입력창(Composer): 28dp 필, 1.5dp 포커스 테두리(입력 중·작업 중 아쿠아), 첨부 40dp 원형, 지우기·마이크 40dp, 전송/중지 44dp. `ComposerMetrics` 값은 그대로(테스트 고정).
- 오버레이: `PillHud` 28dp 알약(아쿠아 원 안 도는 데이지, 파스텔 원형 버튼 34dp), 도크 카드 30dp 라운드, 주문 시트 상단 30dp.
- 위젯: Glance 색을 같은 팔레트로 맞춤.

## 파일 지도

- 토큰: `app/src/main/java/com/phoneuse/ui/theme/Theme.kt`
- 컴포넌트: `ui/theme/DaisyStyle.kt`, `ui/theme/Controls.kt`, `ui/theme/Daisy.kt`(로고·마크, 색 변경 외 그대로)
- 내비게이션: `ui/DaisyBottomBar.kt`
- 홈·채팅: `ui/chat/HomeContent.kt`, `ChatScreen.kt`, `Composer.kt`, `MessageList.kt`, `TodayTiles.kt`, `DrawerContent.kt`, `AttachSheet.kt`, `ModelSheet.kt`
- 화면: `ui/settings/*`, `ui/mine/*`, `ui/explore/*`, `ui/archive/*`, `ui/memory/*`, `ui/routines/*`, `ui/schedule/*`, `ui/digest/*`, `ui/connectors/*`, `ui/usage/*`, `ui/voice/*`
- 오버레이: `overlay/PillHud.kt`, `BubblePanel.kt`, `OverlayUi.kt`
