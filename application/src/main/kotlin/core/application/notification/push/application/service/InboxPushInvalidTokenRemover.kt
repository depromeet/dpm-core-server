package core.application.notification.push.application.service

import core.domain.member.vo.MemberId
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.domain.notification.vo.NotificationTokenId

/**
 * 공급자가 등록되지 않은 기기(DeviceNotRegistered)라고 답한 토큰을 지운다.
 *
 * 응답은 요청을 보낸 시점의 토큰에 대한 것이고, 영수증은 그보다 한참 뒤에 온다. 그사이 사용자가 로그아웃했다가
 * 같은 토큰으로 다시 로그인했다면 지금의 등록은 그 뒤에 새로 만든 것이므로 지우지 않는다.
 * 토큰을 지웠다가 다시 등록하면 등록 행이 새로 생겨 ID 가 달라지므로, 요청할 때 남겨 둔 등록 행 ID 로만 지운다.
 * 등록 행의 토큰 값은 만든 뒤에 바뀌지 않으므로 행 ID 가 같으면 요청에 쓴 그 토큰이다.
 *
 * 조회한 뒤 지우지 않고 조건을 붙인 삭제 한 문장으로 처리한다. 나눠서 하면 조회와 삭제 사이에 같은 토큰이
 * 다시 등록됐을 때 새 등록을 지울 수 있다.
 *
 * 지우는 범위는 그 회원의 그 등록 한 행이다. 이 회원의 다른 기기와 같은 토큰을 쓰는 다른 회원의 행은 건드리지 않는다.
 * 호출하는 쪽의 트랜잭션 안에서 실행한다.
 */
internal class InboxPushInvalidTokenRemover(
    private val notificationPersistencePort: NotificationPersistencePort,
) {
    /** @return 지웠으면 true. 등록이 이미 없거나 요청 뒤에 새로 등록된 것이면 false */
    fun remove(
        recipientId: MemberId,
        tokenRegistrationId: Long,
    ): Boolean =
        notificationPersistencePort.deleteByIdAndMemberId(NotificationTokenId(tokenRegistrationId), recipientId) > 0
}
