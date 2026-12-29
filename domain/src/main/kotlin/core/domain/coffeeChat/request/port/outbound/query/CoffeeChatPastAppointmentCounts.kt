package core.domain.coffeeChat.request.port.outbound.query

/**
 * 지난 약속(만남 기록)의 건수.
 *
 * @property met 기간과 무관한 전체 건수. 만난 횟수다
 * @property inPeriod 조회한 기간 안의 건수. 기간을 주지 않았으면 [met] 과 같다
 */
data class CoffeeChatPastAppointmentCounts(
    val met: Long,
    val inPeriod: Long,
)
