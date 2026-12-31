package core.domain.notification.push.vo

import java.time.Instant

/**
 * 알림을 기록하면서 OS 푸시도 함께 요청할 때 넘기는 값. 어떤 알림에 푸시를 보낼지는 호출하는 도메인이 정한다.
 *
 * @property validUntil 이 시각부터는 보내지 않는다. 재시도도 이 시각 전에만 한다.
 *   약속 시작 시각처럼 지나면 알림의 의미가 없어지는 시각을 원본에서 계산해 넘긴다.
 * @property sendAt 예약 발송 시각. null 이면 커밋 직후 바로 보낸다.
 *   예약 발송은 복구 주기가 처리하므로 실제 발송은 이 시각보다 주기만큼 늦을 수 있다.
 */
class InboxPushOptions private constructor(
    val validUntil: Instant,
    val sendAt: Instant?,
) {
    companion object {
        /** 커밋 직후 바로 보낸다. */
        fun immediate(validUntil: Instant): InboxPushOptions = InboxPushOptions(validUntil = validUntil, sendAt = null)

        /** [sendAt] 이후에 보낸다. [validUntil] 은 [sendAt] 보다 뒤여야 한다. */
        fun scheduled(
            sendAt: Instant,
            validUntil: Instant,
        ): InboxPushOptions {
            require(validUntil.isAfter(sendAt)) { "validUntil must be after sendAt" }
            return InboxPushOptions(validUntil = validUntil, sendAt = sendAt)
        }
    }
}
