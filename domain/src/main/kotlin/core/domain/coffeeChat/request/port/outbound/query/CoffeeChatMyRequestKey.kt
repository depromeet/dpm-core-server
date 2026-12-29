package core.domain.coffeeChat.request.port.outbound.query

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import java.time.Instant

/**
 * 내 커피챗 목록에서 신청 한 건의 위치. 목록마다 정렬에 쓰는 시각([sortAt])이 다르다.
 * - 예정된 약속, 만남 기록: 확정된 약속의 시작 시각
 * - 신청함: 신청 시각
 * - 성사되지 않은 신청: 끝난 시각
 *
 * 같은 시각이면 신청 ID 로 순서를 정한다. 다음 페이지는 마지막 항목의 이 값보다 뒤에 놓이는 항목부터 읽는다.
 */
data class CoffeeChatMyRequestKey(
    val sortAt: Instant,
    val id: CoffeeChatRequestId,
)
