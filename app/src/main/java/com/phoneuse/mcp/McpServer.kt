package com.phoneuse.mcp

import com.phoneuse.i18n.tr
import kotlinx.serialization.Serializable

/**
 * A connected MCP server. [name] is the short name in tool names (`mcp__<name>__<tool>`). [token] is a pasted
 * bearer token; [oauth] the client and tokens from an OAuth login. Both are only ever stored encrypted.
 * [preset] marks a server added from a board preset ("notion").
 */
@Serializable
data class McpServer(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val preset: String? = null,
    val token: String? = null,
    val oauth: McpOAuthState? = null,
) {
    override fun toString() = "McpServer(id=$id, name=$name, url=$url, enabled=$enabled, auth=${if (token != null || oauth != null) "<set>" else "none"})"
}

/** The board's account presets that are MCP servers. */
enum class McpPreset(val key: String, val title: String, private val subtitleEn: String, private val subtitleKo: String, val url: String?) {
    NOTION("notion", "Notion", "Find notes · Add to-dos", "메모 찾기 · 할 일 추가", "https://mcp.notion.com/mcp"),
    GITHUB("github", "GitHub", "Repos · Issues · Pull requests", "저장소 · 이슈 · PR", "https://api.githubcopilot.com/mcp/"),
    SLACK("slack", "Slack", "Channels · Messages", "채널 · 메시지", "https://mcp.slack.com/mcp"),
    LINEAR("linear", "Linear", "Issues · Projects", "이슈 · 프로젝트", "https://mcp.linear.app/mcp"),
    FIGMA("figma", "Figma", "Designs · Components", "디자인 · 컴포넌트", "https://mcp.figma.com/mcp"),
    // The ones a Korean phone actually opens, each with an official remote OAuth server: one tap here signs in.
    CANVA("canva", "Canva", "Slides · Design", "발표자료 · 디자인 생성", "https://mcp.canva.com/mcp"),
    DROPBOX("dropbox", "Dropbox", "Cloud files · Documents", "클라우드 파일 · 문서", "https://mcp.dropbox.com/mcp"),
    TODOIST("todoist", "Todoist", "To-dos · Plans", "할 일 · 일정 관리", "https://ai.todoist.net/mcp"),
    MIRO("miro", "Miro", "Boards · Sticky notes", "협업 보드 · 정리", "https://mcp.miro.com/"),
    PAYPAL("paypal", "PayPal", "Overseas payments · History", "해외 결제 · 내역 조회", "https://mcp.paypal.com/mcp"),
    ATLASSIAN("atlassian", "Atlassian", "Jira · Confluence", "Jira · Confluence", "https://mcp.atlassian.com/v2/mcp"),
    OUTLOOK("outlook", "Outlook", "Work mail · Calendar", "회사 메일 · 일정", null),
    SPOTIFY("spotify", "Spotify", "Playback · Playlists", "재생 · 플레이리스트", null),
    ;

    val subtitle: String get() = tr(subtitleEn, subtitleKo)
}
