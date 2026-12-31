package core.domain.notification.inbox.vo

/**
 * 알림이 가리키는 원본. [type] 은 원본 종류(예: 커피챗 신청), [id] 는 그 원본의 식별자다.
 * 알림함은 원본을 직접 읽지 않고, 현재 가능한 행동을 물을 때 이 값을 영역별 조회 포트에 넘긴다.
 */
data class InboxNotificationTarget(
    val type: String,
    val id: Long,
) {
    init {
        require(CODE_PATTERN.matches(type)) { "target type must match $CODE_PATTERN" }
        require(id > 0) { "target id must be positive" }
    }

    companion object {
        private val CODE_PATTERN = Regex("^[A-Z][A-Z0-9_]{0,49}$")
    }
}
