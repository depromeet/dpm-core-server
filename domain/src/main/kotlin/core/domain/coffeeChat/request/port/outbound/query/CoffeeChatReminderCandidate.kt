package core.domain.coffeeChat.request.port.outbound.query

import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 주기 작업이 처리할 후보 신청. 잠금 없이 읽은 값이라 처리 여부는 두 회원 행을 잠근 뒤 신청을 다시 읽어 판정한다.
 * 신청자와 받은 회원은 신청이 만들어진 뒤 바뀌지 않으므로 잠글 회원을 정하는 데 그대로 쓴다.
 */
data class CoffeeChatReminderCandidate(
    val requestId: CoffeeChatRequestId,
    val requesterId: MemberId,
    val receiverId: MemberId,
)

/**
 * 약속이 다가온 확정 신청. 전날·당일 리마인드 가운데 지금 보낼 것이 있는지 잠그기 전에 가려내는 데 쓴다.
 *
 * @property confirmedAt 확정한 시각(확정 상태의 상태 변경 시각)
 */
data class CoffeeChatMeetingReminderCandidate(
    val party: CoffeeChatReminderCandidate,
    val roundNo: Int,
    val confirmedStartAt: Instant,
    val confirmedAt: Instant,
)

/** 처리 기록 한 건. [processedAt] 은 그 안내·리마인드를 기록한 시각이다(콕 찌르기는 찌른 시각). */
data class CoffeeChatReminderRecord(
    val requestId: CoffeeChatRequestId,
    val roundNo: Int,
    val kind: CoffeeChatReminderKind,
    val processedAt: Instant,
)
