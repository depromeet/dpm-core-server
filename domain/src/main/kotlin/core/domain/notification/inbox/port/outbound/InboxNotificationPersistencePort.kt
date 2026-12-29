package core.domain.notification.inbox.port.outbound

import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.vo.InboxNotificationCursor
import core.domain.notification.inbox.vo.InboxNotificationId
import java.time.Instant

interface InboxNotificationPersistencePort {
    /**
     * 수신자마다 한 행을 넣는다. (수신자, 영역, 중복 방지 키)가 같은 행이 이미 있으면 그 행을 건드리지 않고 넘어간다.
     * 중복은 예외가 아니다. 그 밖의 저장 오류는 그대로 던진다.
     *
     * 넣기 전에 수신자 회원 행을 회원 ID 오름차순으로 공유 잠금하고, 회원 행이 남아 있는 수신자에게만 넣는다.
     * 이미 영구 삭제된 수신자는 예외 없이 건너뛴다. 탈퇴·소프트 삭제 여부는 보지 않는다.
     * 잠금은 호출한 트랜잭션이 끝날 때까지 유지된다.
     *
     * 잠금과 저장이 한 트랜잭션에 있어야 하므로 진행 중인 트랜잭션 안에서만 호출한다. 구현은 트랜잭션이 없으면 실패해야 한다.
     */
    fun insertIfAbsent(
        recipientIds: List<MemberId>,
        draft: InboxNotificationDraft,
        createdAt: Instant,
    )

    /**
     * 발생 시각 내림차순, 같은 시각이면 ID 내림차순으로 [limit] 건까지 읽는다.
     *
     * @param category null 이면 분류를 가리지 않는다.
     * @param visibleFrom 이 시각 이후(같은 시각 포함)에 발생한 알림만 읽는다.
     * @param cursor null 이면 처음부터, 아니면 이 위치보다 앞선(더 오래된) 알림부터 읽는다.
     */
    fun findPage(
        recipientId: MemberId,
        area: InboxNotificationArea,
        category: InboxNotificationCategory?,
        visibleFrom: Instant,
        cursor: InboxNotificationCursor?,
        limit: Int,
    ): List<InboxNotification>

    /** 읽지 않은 알림이 남아 있는 영역. [visibleFrom] 기준은 [findPage] 와 같다. */
    fun findUnreadAreas(
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Set<InboxNotificationArea>

    /**
     * 수신자 본인의 아직 읽지 않은 알림에만 읽은 시각을 남긴다. 이미 읽은 알림의 시각은 바꾸지 않는다.
     *
     * @return 이번 호출로 읽음 처리됐으면 true
     */
    fun markAsRead(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
        readAt: Instant,
    ): Boolean

    /** 수신자 본인의 알림이면서 보관 기간 안에 있는지 확인한다. 행을 잠그지 않는 일반 조회다. */
    fun existsVisible(
        id: InboxNotificationId,
        recipientId: MemberId,
        visibleFrom: Instant,
    ): Boolean
}
