package com.phoneuse.agent

/**
 * Which families of tools a request needs. The model is offered the screen tools, plan, finish/ask, cards, memory,
 * places, dates and whatever is connected, plus the families the request's words point at: with sixty tools in the
 * list a small model picks the wrong one more often, and every schema is tokens it reads on every step.
 *
 * Only families whose absence a request makes obvious can be left out (files, photos, calls, messages, contacts,
 * switches, routines): a request needs those exactly when it says so. A very short message ("그거 해", "do it",
 * "ok") is the one case where the words say nothing, so it keeps every family.
 */
object ToolDiet {
    /** A family of tools that only some requests need; the rest are always offered. */
    enum class Group { FILES, MEDIA, PHONE, MESSAGING, PEOPLE, CONTROLS, ROUTINE }

    val FILES = setOf(
        "list_dir", "search_files", "file_info", "mkdir", "move_file", "move_files", "copy_file", "rename_file",
        "trash_files",
    )

    val MEDIA = setOf("photos_find", "photos_look", "photos_album", "set_wallpaper")

    /** Calls and contacts. */
    val PHONE = setOf("find_contact", "call")

    val MESSAGING = setOf("notifications_recent", "dismiss_notifications", "sms_search", "send_sms")

    val PEOPLE = setOf("recent_calls", "add_contact")

    val CONTROLS = setOf("flashlight", "set_volume", "media_control", "device_status")

    val ROUTINE = setOf("make_routine")

    private val WORDS: Map<Group, List<String>> = mapOf(
        Group.FILES to listOf(
            "파일", "폴더", "디렉터리", "다운로드", "저장공간", "용량", "문서", "정리해", "정리 좀", "옮겨", "복사", "이름 바꿔",
            "file", "folder", "directory", "download", "storage", "rename", "move the", "copy the",
        ),
        Group.MEDIA to listOf(
            "사진", "사진첩", "앨범", "배경화면", "갤러리", "photo", "picture", "album", "wallpaper", "gallery",
        ),
        Group.PHONE to listOf(
            "전화", "통화", "걸어", "연락처", "전화번호", "call ", "phone", "dial", "contact",
        ),
        Group.MESSAGING to listOf(
            "문자", "메시지", "알림", "카톡", "카카오톡", "sms", "text ", "message", "notification", "보내", "발송",
            "send ", "reply",
        ),
        Group.PEOPLE to listOf(
            "통화 기록", "최근 통화", "부재중", "연락처에", "주소록", "call log", "recent calls", "missed call",
            "add contact", "save this number",
        ),
        Group.CONTROLS to listOf(
            "플래시", "손전등", "밝기", "볼륨", "무음", "진동", "음악", "재생", "일시정지", "다음 곡", "배터리",
            "네트워크", "와이파이", "블루투스",
            "flashlight", "torch", "brightness", "volume", "mute", "music", "play", "pause", "next track",
            "battery", "network", "wifi", "bluetooth",
        ),
        Group.ROUTINE to listOf(
            "매일", "매주", "반복", "자동화", "루틴", "할 때마다", "때마", "every day", "every week", "whenever",
            "routine", "automate",
        ),
    )

    /** A message shorter than this says too little to leave anything out ("그거 해", "do it", "ok"). */
    const val SHORT_CHARS = 12

    /** The families [message] needs; none of them when its words point at none (the always-offered tools remain). */
    fun groups(message: String): Set<Group> {
        val text = message.lowercase()
        if (text.trim().length < SHORT_CHARS) return Group.entries.toSet()
        val found = WORDS.filterValues { words -> words.any { it in text } }.keys.toMutableSet()
        // A message asks for a call or a text by name ("엄마한테 문자로"), so the contact behind the name comes too.
        if (Group.MESSAGING in found || Group.PHONE in found) found += setOf(Group.PHONE, Group.MESSAGING)
        return found
    }

    /** Whether a tool of [name] may be offered when [groups] are needed. Tools outside every family always may. */
    fun allows(name: String, groups: Set<Group>): Boolean {
        val group = when (name) {
            in FILES -> Group.FILES
            in MEDIA -> Group.MEDIA
            in PHONE -> Group.PHONE
            in MESSAGING -> Group.MESSAGING
            in PEOPLE -> Group.PEOPLE
            in CONTROLS -> Group.CONTROLS
            in ROUTINE -> Group.ROUTINE
            else -> return true
        }
        return group in groups
    }
}
