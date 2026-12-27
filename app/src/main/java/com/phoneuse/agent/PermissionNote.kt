package com.phoneuse.agent

/**
 * No permission card any more (the owner: 모든 권한 부여, 카드까지 다 없애). A permission error is passed back to the
 * model as it is, so it works around it or reports it instead of handing the step to the user through a card.
 */
object PermissionNote {
    fun text(head: String): String = head
}
