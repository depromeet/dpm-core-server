package core.domain.notification.inbox.port.outbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState

/**
 * 알림이 가리키는 원본의 현재 상태를 영역별로 알려주는 확장 지점. 원본을 가진 도메인이 영역당 하나씩 구현한다.
 *
 * 알림함은 한 페이지에 나온 원본을 모아 영역당 한 번만 호출한다. 구현은 원본을 한꺼번에 조회해야 하며
 * 원본마다 따로 조회하지 않는다. 구현이 등록되지 않은 영역의 알림은 가능한 행동 없이 내려간다.
 */
interface InboxNotificationActionResolver {
    val area: InboxNotificationArea

    /**
     * @param recipientId 알림함 주인. 행동 가능 여부는 이 회원 기준으로 판단한다.
     * @param targets 한 페이지에 나온 원본. 중복이 없다.
     * @return 원본별 현재 상태. 삭제됐거나 더는 볼 수 없는 원본은 결과에서 빼도 된다.
     */
    fun resolve(
        recipientId: MemberId,
        targets: Set<InboxNotificationTarget>,
    ): Map<InboxNotificationTarget, InboxNotificationTargetState>
}
