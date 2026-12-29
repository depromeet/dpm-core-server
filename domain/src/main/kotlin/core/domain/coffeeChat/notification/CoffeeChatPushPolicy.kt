package core.domain.coffeeChat.notification

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 알림 가운데 OS 푸시도 함께 보내는 유형의 유효 시각과, 발송 직전에 신청 상태를 다시 보는 기준.
 *
 * 푸시를 보내는 유형: 신청 도착, 확정, 거절, 만료, 자동 응답 리마인드, 만남 리마인드(전날·당일).
 * 신청 완료, 최초 열람, 24시간 무응답 안내, 철회, 직접 콕 찌르기는 알림함에만 남긴다.
 *
 * 유효 시각은 "이 시각부터는 받아도 의미가 없다"는 값이며 신청에 저장된 값에서 계산한다. 기획에서 정한 값이 아니라
 * 기술적 기본값이다. 발송이 늦어질 때(재시도, 장애 복구) 언제까지 보낼지만 정한다.
 */
object CoffeeChatPushPolicy {
    /** 거절·만료처럼 결과를 알리는 푸시를 그 결과가 난 시각부터 얼마 동안 보낼지. */
    val RESULT_VALID_FOR: Duration = Duration.ofHours(24)

    /** 신청 도착: 응답 기한까지. 기한이 지나면 응답할 수 없다. */
    fun receivedValidUntil(request: CoffeeChatRequest): Instant = request.responseDueAt

    /** 확정: 약속 시작 시각까지. */
    fun confirmedValidUntil(request: CoffeeChatRequest): Instant =
        requireNotNull(request.confirmedStartAt) { "confirmed request must have a start time" }

    /** 거절: 거절한 시각부터 [RESULT_VALID_FOR]. */
    fun rejectedValidUntil(request: CoffeeChatRequest): Instant = request.statusChangedAt.plus(RESULT_VALID_FOR)

    /** 만료: 응답 기한부터 [RESULT_VALID_FOR]. 만료 처리가 그보다 늦었으면 알림함에만 남고 푸시는 나가지 않는다. */
    fun expiredValidUntil(request: CoffeeChatRequest): Instant = request.responseDueAt.plus(RESULT_VALID_FOR)

    /** 자동 응답 리마인드: 응답 기한까지. */
    fun responseReminderValidUntil(request: CoffeeChatRequest): Instant = request.responseDueAt

    /** 만남 리마인드: [CoffeeChatReminderPolicy.meetingReminderValidUntil] 과 같다. */
    fun meetingReminderValidUntil(
        kind: CoffeeChatReminderKind,
        request: CoffeeChatRequest,
    ): Instant = CoffeeChatReminderPolicy.meetingReminderValidUntil(kind, confirmedValidUntil(request))

    /**
     * 유형 코드가 [type] 인 알림의 푸시를 [now] 에 [recipientId] 에게 보내도 되는지. 신청이 그 알림을 만든 상태 그대로일 때만 보낸다.
     *
     * - 신청 도착: 아직 응답을 기다리는 신청이고 받는 회원이 받은 회원일 때(철회·만료·응답된 신청은 보내지 않는다)
     * - 자동 응답 리마인드: 아직 응답을 기다리는 신청이고 받는 회원이 지금 회차의 응답자일 때
     * - 확정, 만남 리마인드: 지금도 확정 상태일 때
     * - 거절: 거절 상태일 때 / 만료: 만료 상태일 때
     * - 받는 회원이 당사자가 아니면 보내지 않는다.
     * - 그 밖의 유형은 여기서 막지 않는다. 시각이 지났는지는 발송 작업의 유효 시각이 따로 막는다.
     */
    fun canSend(
        type: String,
        request: CoffeeChatRequest,
        recipientId: MemberId,
        now: Instant,
    ): Boolean {
        if (!request.isParty(recipientId)) return false
        return when (type) {
            CoffeeChatNotificationType.REQUEST_RECEIVED.code ->
                request.statusAt(now) == CoffeeChatRequestStatus.PENDING && recipientId == request.receiverId
            CoffeeChatNotificationType.REQUEST_RESPONSE_REMINDER.code ->
                request.statusAt(now) == CoffeeChatRequestStatus.PENDING && request.isCurrentResponder(recipientId)
            CoffeeChatNotificationType.REQUEST_CONFIRMED.code,
            CoffeeChatNotificationType.MEETING_EVE_REMINDER.code,
            CoffeeChatNotificationType.MEETING_DAY_REMINDER.code,
            -> request.status == CoffeeChatRequestStatus.CONFIRMED
            CoffeeChatNotificationType.REQUEST_REJECTED.code -> request.status == CoffeeChatRequestStatus.REJECTED
            CoffeeChatNotificationType.REQUEST_EXPIRED.code -> request.status == CoffeeChatRequestStatus.EXPIRED
            else -> true
        }
    }
}
