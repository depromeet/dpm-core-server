package core.domain.notification.inbox.vo

/**
 * 수신자 기준으로 본 원본의 현재 상태.
 *
 * @property availableActions 수신자가 지금 할 수 있는 행동 이름. 없으면 빈 목록.
 * @property status 이미 처리된 원본의 결과처럼 화면에 보여줄 현재 상태 이름. 보여줄 것이 없으면 null.
 */
data class InboxNotificationTargetState(
    val availableActions: List<String>,
    val status: String? = null,
) {
    companion object {
        val NONE = InboxNotificationTargetState(availableActions = emptyList(), status = null)
    }
}
