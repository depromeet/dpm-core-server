package core.domain.notification.inbox.port.inbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft

/**
 * 알림함 공통 기록 창구. 알림을 만들 조건과 수신자는 각 도메인이 정하고, 저장은 여기서만 한다.
 *
 * 반드시 원본 상태를 바꾸는 트랜잭션 안에서 호출한다. 트랜잭션 밖에서 부르면 예외가 난다.
 * 원본 변경이 롤백되면 알림도 함께 사라진다.
 * 수신자에게 같은 영역·같은 중복 방지 키의 알림이 이미 있으면 새로 만들지 않고 기존 알림을 그대로 둔다.
 * 이때 예외를 던지지 않으므로 호출한 트랜잭션은 그대로 커밋할 수 있다.
 *
 * 수신자가 누구인지는 호출한 쪽이 정한다. 여기서는 회원 행이 남아 있는지만 확인하고,
 * 이미 영구 삭제된 수신자는 예외 없이 건너뛴다. 탈퇴·활동 상태는 보지 않는다.
 *
 * 잠금 순서: 기록할 때 수신자 회원 행을 공유 잠금하며, 이 잠금은 호출한 트랜잭션이 끝날 때까지 남는다.
 * 같은 트랜잭션에서 회원 행을 배타 잠금(FOR UPDATE)해야 한다면 알림을 기록하기 전에 먼저 잠근다.
 * 기록한 뒤에 배타 잠금으로 올리면 회원 삭제와 서로 기다리다 교착이 날 수 있다.
 * 한 트랜잭션에서 여러 번 기록할 때는 수신자 ID 오름차순, 같은 수신자 안에서는 키 순서로 호출 순서를 고정한다.
 */
interface InboxNotificationCommandUseCase {
    fun record(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
    )

    /** 수신자마다 한 건씩 만든다. 같은 회원이 여러 번 들어 있어도 한 건만 만든다. */
    fun recordAll(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
    )
}
