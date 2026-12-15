package com.phoneuse.playbook

import com.phoneuse.i18n.tr

/**
 * The apps most people in Korea use every day, with the way into each one that saves the most steps: the package
 * name (so the app can be opened and recognised by package), a search or route deep link where the app publishes
 * one, and a short guide to its core flows (search, send, order, directions, booking).
 *
 * The guide is a hint, never a script: [note] says so, and the live screen still decides every step. It exists so
 * a fast worker model does not spend its first calls hunting for the search box in an app it has never seen, which
 * is where most of a task's time and tokens used to go.
 *
 * A package name can change with an app update (and the brief's list is the source of these): a wrong package only
 * means the app is opened by name instead, so [label] is kept for that. Deep links are only added where the app
 * publishes one; a link that fails costs one step and the model goes on from the screen it has.
 */
enum class KoreaAppGroup(val wire: String, private val en: String, private val ko: String) {
    MESSENGER("messenger", "Messenger", "메신저·소통"),
    SOCIAL("social", "SNS and community", "SNS·커뮤니티"),
    FOOD("food", "Delivery and dining", "배달·외식"),
    SHOPPING("shopping", "Shopping", "쇼핑·커머스"),
    MAPS("maps", "Maps, mobility and travel", "지도·모빌리티·여행"),
    FINANCE("finance", "Finance and payment", "금융·결제"),
    ;

    val label: String get() = tr(en, ko)

    companion object {
        fun fromWire(raw: String?): KoreaAppGroup? =
            entries.firstOrNull { it.wire == raw?.trim()?.lowercase() || it.name == raw?.trim()?.uppercase() }
    }
}

/**
 * One app of the registry. [flows] are the guide's lines, each one short step with the control as the app shows it;
 * [search] and [route] are URI templates whose `<words>`, `<lat>`, `<lng>` and `<name>` the model fills.
 */
data class KoreaApp(
    val packageName: String,
    /** The app's name as people write it in a request (also its launcher label). */
    val label: String,
    val englishLabel: String,
    val group: KoreaAppGroup,
    val flows: List<String>,
    val search: String? = null,
    val route: String? = null,
    /** The short names people actually use for it (카톡, 배민, 에타). */
    val aliases: List<String> = emptyList(),
) {
    /** The names a request may use for this app, lower case. */
    val names: List<String> get() = listOf(label, englishLabel.lowercase(), packageName) + aliases

    /** Whether [text] (lower case) names this app. */
    fun namedIn(text: String): Boolean = names.any { it.isNotBlank() && it in text }

    /** The guide as a [Playbook] the store can keep; its version says it came with the app. */
    fun playbook(): Playbook = Playbook(label, packageName, BUILTIN_VERSION, body())

    /** The body markdown: the app's place in the phone, then the flows. */
    fun body(): String = buildString {
        append(tr("Where it is used: ${group.label}.", "${group.label} 앱입니다.")).append('\n')
        append(tr("Core flows (a hint: check the live screen, and take another route when it differs).", "핵심 동선 (참고용: 실제 화면을 확인하고 다르면 다른 길로 가세요)."))
        append('\n')
        flows.forEachIndexed { i, line -> append(i + 1).append(". ").append(line).append('\n') }
        if (search != null) {
            append(tr("Search directly: ", "바로 검색: ")).append(search.replace("<words>", "{검색어}")).append('\n')
        }
    }.trimEnd()

    companion object {
        /** [Playbook.testedVersion] of a guide that came with the app rather than from a recording. */
        const val BUILTIN_VERSION = "builtin"
    }
}

/** The registry: look up an app by package or by the name a request uses. */
object KoreaApps {
    /** The 30 apps, in the order the brief lists them (group by group). */
    val apps: List<KoreaApp> = listOf(
        // ---- Messenger ----
        KoreaApp(
            "com.kakao.talk", "카카오톡", "KakaoTalk", KoreaAppGroup.MESSENGER,
            listOf(
                "아래 탭의 첫 번째 '친구'/'채팅'으로 목록이 바뀐다. 대화는 '채팅' 탭에 있다.",
                "검색은 화면 위쪽 돋보기: 이름이나 대화 내용으로 찾는다.",
                "새 대화는 오른쪽 위 말풍선+ 아이콘 → 이름 검색 → 대화방.",
                "보내기는 대화방 아래 입력창을 누르고 글을 쓴 뒤 오른쪽 전송 버튼. 읽음 표시가 뜨면 전송된 것이다.",
                "보내기 전에 방 제목과 인원수를 본다: 1:1인지 단톡인지(제목 옆 인원수)가 다르면 다른 방이다.",
                "문서·APK는 대화방 `+` → '파일'로 보낸다. 사진·동영상은 '앨범'.",
                "잘못 보냈으면 5분 안에 말풍선을 길게 눌러 '삭제' → '모두에게서 삭제'. 시간이 지나면 안 된다.",
                "선물하기·페이는 각 탭 안에 따로 있고, 결제 화면은 비밀번호를 사용자가 넣어야 한다.",
            ),
            aliases = listOf("카톡"),
        ),
        KoreaApp(
            "org.telegram.messenger", "텔레그램", "Telegram", KoreaAppGroup.MESSENGER,
            listOf(
                "왼쪽 위 메뉴(≡)로 채팅·연락처·설정이 열린다.",
                "새 메시지는 오른쪽 아래 연필 아이콘 → 사람 검색.",
                "보내기는 대화방 입력창에 쓰고 종이비행기 버튼.",
            ),
        ),
        KoreaApp(
            "jp.naver.line.android", "라인", "LINE", KoreaAppGroup.MESSENGER,
            listOf(
                "아래 탭: 홈·대화·뉴스·프로필.",
                "검색은 화면 위쪽 돋보기(친구·대화·그룹).",
                "보내기는 대화방 입력창에 쓰고 오른쪽 전송 버튼.",
            ),
        ),
        KoreaApp(
            "com.discord", "디스코드", "Discord", KoreaAppGroup.MESSENGER,
            listOf(
                "왼쪽 서버 목록에서 서버를 고르고, 채널 목록에서 채널을 고른다.",
                "보내기는 채널 아래 입력창에 쓰고 Enter/보내기.",
                "DM은 '친구' 탭에서 상대를 골라 메시지.",
            ),
        ),
        // ---- SNS and community ----
        KoreaApp(
            "com.instagram.android", "인스타그램", "Instagram", KoreaAppGroup.SOCIAL,
            listOf(
                "아래 탭: 홈·검색(돋보기)·릴스·프로필.",
                "검색 탭에서 계정 이름이나 해시태그를 입력하면 결과가 바로 나온다.",
                "저장은 게시물의 북마크 아이콘, 좋아요는 하트.",
            ),
            aliases = listOf("인스타"),
        ),
        KoreaApp(
            "com.google.android.youtube", "유튜브", "YouTube", KoreaAppGroup.SOCIAL,
            listOf(
                "검색은 오른쪽 위 돋보기 → 검색어 입력 → Enter. 결과 화면 위 필터로 영상/채널을 좁힌다.",
                "영상 화면에서 '저장'으로 재생목록에, 공유로 링크를 보낼 수 있다.",
            ),
            search = "https://www.youtube.com/results?search_query=<words>",
        ),
        KoreaApp(
            "com.everytime.v2", "에브리타임", "Everytime", KoreaAppGroup.SOCIAL,
            listOf(
                "아래 탭에서 시간표·강의·게시판으로 간다. 학교를 먼저 인증해야 열린다.",
                "게시판은 '게시판' 탭 → 게시판 고르기 → 글 목록.",
                "글을 쓰기 전에 어느 게시판인지, 익명인지 실명인지 확인한다.",
                "글쓰기는 게시판 오른쪽 위 글쓰기 아이콘. 요청에 없는 글·댓글·쪽지는 쓰지 않는다.",
            ),
            aliases = listOf("에타"),
        ),
        KoreaApp(
            "com.towneers.www", "당근", "Karrot", KoreaAppGroup.SOCIAL,
            listOf(
                "아래 탭: 홈(중고거래)·동네생활·채팅·나의 당근.",
                "검색은 홈 위쪽 돋보기. 동네를 먼저 확인한다.",
                "채팅은 '채팅' 탭, 판매글은 홈 오른쪽 아래 + 버튼.",
            ),
            search = "daangn://search?q=<words>",
        ),
        KoreaApp(
            "com.nhn.android.navercafe", "네이버 카페", "Naver Cafe", KoreaAppGroup.SOCIAL,
            listOf(
                "앱을 열면 내 카페 목록이 나온다: 카페를 고르면 카페 홈.",
                "게시판은 카페 홈의 게시판 목록에서, 검색은 카페 안 돋보기.",
                "글쓰기는 게시판 오른쪽 위 글쓰기.",
            ),
        ),
        KoreaApp(
            "com.instagram.barcelona", "스레드", "Threads", KoreaAppGroup.SOCIAL,
            listOf(
                "아래 탭: 피드·검색·글쓰기·활동·프로필.",
                "검색 탭에서 계정을 찾고, 팔로우는 프로필의 팔로우 버튼.",
                "글쓰기는 아래 가운데 연필 아이콘.",
            ),
        ),
        // ---- Delivery and dining ----
        KoreaApp(
            "com.sampleapp", "배달의민족", "Baemin", KoreaAppGroup.FOOD,
            listOf(
                "아래 '배달' 탭에서 주소를 먼저 확인한다(다른 주소면 위쪽 주소를 바꾼다).",
                "가게 검색은 위쪽 검색창, 메뉴는 가게 화면에서 담는다.",
                "장바구니에서 최소주문 금액과 배달팁을 확인하고 '주문하기'로 넘어간다. 결제는 결제수단을 고른 뒤 사용자가 비밀번호를 넣는다.",
                "'주문내역'에서 같은 가게 '재주문'이 가장 빠르다(옵션·주소까지 그대로).",
                "장바구니에서 '1회 주문'인지 '정기배달'인지, 기본으로 체크된 유료 옵션(수저·포장)을 확인한다.",
            ),
            search = "baemin://search?keyword=<words>",
            aliases = listOf("배민"),
        ),
        KoreaApp(
            "com.coupang.mobile.eats", "쿠팡이츠", "Coupang Eats", KoreaAppGroup.FOOD,
            listOf(
                "위쪽 주소 확인 → 검색창에 가게나 메뉴.",
                "메뉴 담기 → 장바구니에서 최소주문·배달팁 확인 → 주문하기.",
                "결제수단 선택 화면은 사용자가 확인한다.",
            ),
            search = "coupangeats://search?keyword=<words>",
        ),
        KoreaApp(
            "com.fineapp.yogiyo", "요기요", "Yogiyo", KoreaAppGroup.FOOD,
            listOf(
                "위쪽 주소 확인 → 검색창에 가게나 메뉴.",
                "메뉴 담기 → 장바구니에서 최소주문·배달팁 확인 → 주문하기.",
            ),
        ),
        KoreaApp(
            "com.starbucks.co", "스타벅스", "Starbucks", KoreaAppGroup.FOOD,
            listOf(
                "아래 'Order' 탭이 사이렌 오더: 매장 선택 → 메뉴 담기 → 장바구니 → 결제.",
                "매장 선택은 지도/목록에서 하고, '매장 재고'에서 품절을 확인한다.",
                "카드 충전·결제는 사용자가 직접 한다.",
            ),
        ),
        KoreaApp(
            "co.kr.catchtable.android.catchtable_app", "캐치테이블", "CatchTable", KoreaAppGroup.FOOD,
            listOf(
                "검색창에서 음식점 이름이나 지역으로 찾는다.",
                "예약은 날짜·시간·인원을 고르고 '예약하기'. 선결제 매장은 결제까지 간다.",
                "예약 내역은 아래 '예약' 탭에 있다.",
            ),
        ),
        // ---- Shopping ----
        KoreaApp(
            "com.coupang.mobile", "쿠팡", "Coupang", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 검색창 → 검색어 입력 → Enter.",
                "결과에서 정렬(낮은 가격/판매량)과 필터로 좁히고, 광고 상품은 'AD' 표시로 구별한다.",
                "상품 상세에서 옵션(사이즈·수량)을 고르고 '장바구니' → 장바구니에서 확인.",
                "'주문목록'에서 지난 주문 '재주문'이 빠르고 옵션도 맞다.",
                "'1회 구매'와 '정기배송'을 확인한다(정기배송은 해지 전까지 계속 결제된다).",
                "결제 화면에서 기본으로 체크된 유료 옵션(포장·보험·설치)을 확인해 해제한다.",
                "'배송완료'면 주문 상세의 배송(보관) 사진으로 실제 둔 곳을 확인한다.",
                "'구매하기'는 결제 화면으로 넘어가므로 사용자가 요청했을 때만 누른다.",
            ),
            search = "https://www.coupang.com/np/search?q=<words>",
        ),
        KoreaApp(
            "com.nhn.android.search", "네이버", "Naver", KoreaAppGroup.SHOPPING,
            listOf(
                "검색창에 검색어를 넣으면 통합검색. 아래 '쇼핑' 탭이 상품 검색이다.",
                "쇼핑 결과는 정렬(최저가·리뷰)과 필터(가격·배송)로 좁힌다.",
                "스마트스토어 상품은 상세에서 옵션과 배송비를 확인하고 장바구니.",
            ),
            search = "https://search.naver.com/search.naver?query=<words>",
        ),
        KoreaApp(
            "com.nhn.android.shopping", "네이버플러스스토어", "Naver Plus Store", KoreaAppGroup.SHOPPING,
            listOf(
                "검색창에 상품명을 넣거나 카테고리로 들어간다.",
                "정렬(낮은 가격·리뷰 많은 순)과 필터로 후보를 좁힌다.",
                "상세에서 옵션·배송비를 확인하고 장바구니.",
            ),
            search = "https://msearch.shopping.naver.com/search/all?query=<words>",
        ),
        KoreaApp(
            "com.musinsa.store", "무신사", "Musinsa", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 돋보기 → 상품명/브랜드.",
                "결과에서 카테고리·가격·정렬 필터로 좁힌다.",
                "상세에서 사이즈와 실측을 확인하고 옵션을 고른 뒤 장바구니.",
                "후기 작성은 조건이 있다: 사진 1장 이상·글자 수(보통 20자 이상)를 채우고 등록한다.",
            ),
            search = "https://www.musinsa.com/search/musinsa/integration?q=<words>",
        ),
        KoreaApp(
            "com.oliveyoung", "올리브영", "Olive Young", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 검색창 → 상품명/브랜드.",
                "결과에서 정렬·필터(가격·브랜드)로 좁히고 '매장 재고'로 오프라인 재고를 확인한다.",
                "상세에서 옵션을 고르고 장바구니.",
            ),
            search = "https://www.oliveyoung.co.kr/store/search/getSearchMain.do?query=<words>",
        ),
        KoreaApp(
            "com.croquis.zigzag", "지그재그", "Zigzag", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 검색창 → 상품명/브랜드. 결과에서 필터(가격·브랜드·혜택)로 좁힌다.",
                "상세에서 옵션·배송비를 확인하고 장바구니 → 결제.",
            ),
            search = "https://zigzag.kr/search?keyword=<words>",
        ),
        KoreaApp(
            "com.dbs.kurly.m2", "컬리", "Kurly", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 검색창 → 상품명. 새벽배송 마감 시간과 배송 지역을 상품 상세에서 확인한다.",
                "장바구니 → 결제. 금액·쿠폰은 결제 화면에서 한 번 더 확인.",
            ),
            search = "https://www.kurly.com/search?sword=<words>",
        ),
        KoreaApp(
            "com.ebay.kr.gmarket", "G마켓", "Gmarket", KoreaAppGroup.SHOPPING,
            listOf(
                "검색은 위쪽 검색창. 결과에서 정렬(낮은 가격·판매량)과 필터로 좁힌다.",
                "상세에서 옵션·배송비를 확인하고 장바구니.",
            ),
            search = "https://browse.gmarket.co.kr/search?keyword=<words>",
        ),
        // ---- Maps, mobility and travel ----
        KoreaApp(
            "com.nhn.android.nmap", "네이버 지도", "Naver Map", KoreaAppGroup.MAPS,
            listOf(
                "검색창에 장소를 넣으면 지도에 표시된다. 아래 카드에서 영업시간·리뷰를 본다.",
                "길찾기는 '길찾기' → 출발·도착 → 대중교통/자동차/도보 탭. 대중교통은 실시간 도착을 보여준다.",
                "미래 시간 길찾기는 '지금 출발'을 눌러 출발·도착 시각을 따로 정한다.",
                "대중교통 결과는 출구 번호와 정류장 방면(5자리 정류장 번호)까지 확인해 알려준다.",
                "지도는 두 손가락으로 확대/축소, 한 손가락 두 번 탭으로 확대.",
            ),
            search = "nmap://search?query=<words>",
            route = "nmap://route/public?dlat=<lat>&dlng=<lng>&dname=<name>",
        ),
        KoreaApp(
            "net.daum.android.map", "카카오맵", "KakaoMap", KoreaAppGroup.MAPS,
            listOf(
                "검색창에 장소 → 결과 목록/지도. 카드에서 영업시간·리뷰.",
                "길찾기는 아래 '길찾기' → 출발·도착 → 대중교통/자동차/도보.",
                "미래 일정은 '지금 출발'을 '출발 시각'으로 바꿔 정하고, 대중교통은 출구·정류장 방면까지 본다.",
            ),
            search = "kakaomap://search?q=<words>",
            route = "kakaomap://route?ep=<lat>,<lng>&by=PUBLIC",
        ),
        KoreaApp(
            "com.kakao.taxi", "카카오T", "Kakao T", KoreaAppGroup.MAPS,
            listOf(
                "아래 탭에서 택시·대리·주차를 고른다.",
                "택시는 출발지와 도착지를 넣고 차종을 고른 뒤 '호출하기'. 호출은 결제가 아니지만 취소 수수료가 붙을 수 있으니 사용자 확인을 받는다.",
                "출발 핀은 도로변 정문·역 출구로 옮긴다(건물 안·골목이면 기사가 못 찾는다).",
                "대리는 출발지·도착지와 차량을 넣고 예약.",
            ),
        ),
        KoreaApp(
            "com.skt.tmap.ku", "티맵", "TMAP", KoreaAppGroup.MAPS,
            listOf(
                "첫 화면에서 목적지를 검색하고 결과에서 목적지를 고른다.",
                "경로는 자동차 기준으로 나오고 '안내 시작'으로 주행 안내.",
                "대중교통은 아래 '대중교통' 탭에서 확인한다.",
            ),
            search = "tmap://search?name=<words>",
            route = "tmap://route?goalname=<name>&goalx=<lng>&goaly=<lat>",
        ),
        KoreaApp(
            "com.korail.talk", "코레일톡", "Korail Talk", KoreaAppGroup.MAPS,
            listOf(
                "아래 '승차권 예매' → 출발·도착역, 날짜, 인원을 고르고 조회.",
                "'출발↔도착' 방향을 확인한다(바꿔 예매하면 다른 표다). 좌석은 진행 방향(순방향)인지 본다.",
                "결제 제한 시간(보통 10분)이 줄어드니 결제 화면에서 남은 시간을 확인한다.",
                "열차 목록에서 열차를 고르고 좌석(일반실/특실)을 고른 뒤 다음.",
                "결제 화면은 카드 선택 뒤 사용자가 비밀번호를 넣는다. 예매 내역은 '예매' 탭.",
            ),
            aliases = listOf("코레일"),
        ),
        KoreaApp(
            "kr.co.srail.app", "SRT", "SRT", KoreaAppGroup.MAPS,
            listOf(
                "첫 화면에서 출발·도착역, 날짜, 인원을 고르고 조회.",
                "출발·도착 방향과 순방향 좌석, 결제 제한 시간을 확인한다.",
                "열차를 고르고 좌석을 선택한 뒤 결제로 넘어간다.",
                "예매 확인은 '예매내역'.",
            ),
        ),
        KoreaApp(
            "com.cultsstory.yanolja.nativeapp", "야놀자", "Yanolja", KoreaAppGroup.MAPS,
            listOf(
                "검색에서 지역·숙소 이름을 넣고 날짜·인원을 고른다.",
                "숙소 상세에서 객실과 가격을 비교하고 '예약하기'.",
                "결제는 사용자가 확인한다. 예약 내역은 아래 '내 예약'.",
            ),
        ),
        // ---- Finance and payment ----
        KoreaApp(
            "viva.republica.toss", "토스", "Toss", KoreaAppGroup.FINANCE,
            listOf(
                "아래 탭: 홈·혜택·토스페이·자산(버전에 따라 이름이 다르다).",
                "송금은 홈의 '송금' → 받는 사람(연락처/계좌) → 금액 → 비밀번호. 비밀번호는 사용자가 넣는다.",
                "잔액·거래내역은 '자산' 탭의 계좌를 눌러 본다.",
            ),
        ),
        KoreaApp(
            "com.kakaopay.app", "카카오페이", "KakaoPay", KoreaAppGroup.FINANCE,
            listOf(
                "아래 탭: 홈·결제·자산.",
                "송금은 홈의 '송금' → 카카오톡 친구나 계좌 → 금액 → 비밀번호(사용자 입력).",
                "결제 코드는 '결제' 탭의 바코드/QR.",
            ),
        ),
    )

    init {
        // The registry is a promise of coverage: 30 apps, each package once. A typo here would silently drop an app.
        require(apps.size == COUNT) { "the registry must hold $COUNT apps, not ${apps.size}" }
        require(apps.map { it.packageName }.toSet().size == apps.size) { "a package is listed twice" }
        require(apps.all { it.packageName.contains('.') && it.label.isNotBlank() && it.flows.isNotEmpty() }) {
            "every app needs a package, a label and a flow"
        }
    }

    /** How many apps the registry covers. */
    const val COUNT = 32

    /** The app with [packageName], or null when it is not one of the registry's. */
    fun byPackage(packageName: String?): KoreaApp? =
        apps.firstOrNull { it.packageName == packageName?.trim() }

    /** The app whose name [text] (any case) uses first, longest name first so 네이버지도 beats 네이버. */
    fun byName(text: String): KoreaApp? {
        val lower = text.lowercase()
        return apps.sortedByDescending { app -> app.names.filter { it != app.packageName }.maxOf { it.length } }.firstOrNull { it.namedIn(lower) }
    }

    /** The guide note for the app [packageName]: null when it is not one of the registry's. */
    fun note(packageName: String?): String? = byPackage(packageName)?.let { note(it) }

    /** The guide note for [app]: the [Playbook.note] wording, built from the built-in flows. */
    fun note(app: KoreaApp): String? {
        val body = app.body().ifBlank { return null }
        return buildString {
            append(
                tr(
                    "[Korea app · ${app.packageName}] One of the 30 Korean apps this phone already knows " +
                        "(${app.englishLabel}, ${app.group.label}). A guide for where things are, not a script: check " +
                        "the live screen and take another route when it differs.",
                    "[한국 앱 · ${app.packageName}] 이 폰이 미리 알고 있는 한국 앱 30선 중 하나예요" +
                        "(${app.label}, ${app.group.label}). 화면 구조를 알려 주는 길잡이일 뿐, 스크립트가 아니에요: " +
                        "실제 화면을 확인하고 다르면 다른 길로 가세요.",
                ),
            )
            append('\n').append(body)
        }
    }

    /** [search] of the app [packageName] with [words] filled in, or null when the request has no words or no link. */
    fun searchUri(packageName: String, words: String): String? {
        val template = byPackage(packageName)?.search ?: return null
        val query = words.trim()
        if (query.isEmpty()) return null
        return template.replace("<words>", encode(query))
    }

    /** [route] of the app [packageName] with the place filled in, or null when it publishes none. */
    fun routeUri(packageName: String, lat: Double, lng: Double, name: String): String? {
        val template = byPackage(packageName)?.route ?: return null
        return template
            .replace("<lat>", trimNumber(lat))
            .replace("<lng>", trimNumber(lng))
            .replace("<name>", encode(name.trim()))
    }

    /** Percent-encoding for a query filled into a template (a space is %20, not +, which deep links differ on). */
    fun encode(value: String): String = buildString {
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = (byte.toInt() and 0xFF).toChar()
            val plain = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~'
            if (plain) append(c) else append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }

    /** A coordinate without a trailing ".0", which deep links take better. */
    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
