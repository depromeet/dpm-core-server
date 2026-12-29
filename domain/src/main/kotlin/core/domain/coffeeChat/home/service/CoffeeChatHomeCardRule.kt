package core.domain.coffeeChat.home.service

import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType

/**
 * 커피챗 홈 상단 카드의 유형을 정하는 규칙. 홈 요약은 이 한 곳의 판정만 쓴다.
 *
 * 우선순위(앞의 조건이 맞으면 뒤는 보지 않는다)
 * 1. 다가오는 확정 약속이 한 건이라도 있다 → [CoffeeChatHomeCardType.UPCOMING_APPOINTMENT]
 * 2. 내가 응답할 받은 신청이 한 건이라도 있다 → [CoffeeChatHomeCardType.RESPONSE_NEEDED]
 * 3. 커피챗이 닫혀 있다 → [CoffeeChatHomeCardType.OPEN_GUIDE]
 * 4. 그 밖(열려 있고 응답할 신청도 없다) → [CoffeeChatHomeCardType.REQUEST_GUIDE]
 *
 * 내가 보내고 응답을 기다리는 신청은 카드 유형에 영향을 주지 않는다.
 * 무엇이 "다가오는 확정 약속"이고 "응답할 신청"인지는 이 규칙이 정하지 않는다. 호출자가 내 커피챗 목록과 같은 기준
 * ([core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule], 지금 회차의 응답자·응답 기한)으로 센 건수를 넘긴다.
 */
object CoffeeChatHomeCardRule {
    /**
     * 홈에 싣는 다가오는 확정 약속의 최대 건수. 가까운 순으로 이만큼만 싣고, 전체 예정 건수는 따로 준다.
     * 내 커피챗의 예정 목록은 이 값으로 자르지 않는다.
     */
    const val MAX_UPCOMING_APPOINTMENTS = 5

    /**
     * @param upcomingAppointmentCount 다가오는 확정 약속의 전체 건수(홈에 싣는 건수가 아니다)
     * @param respondableRequestCount 내가 응답할 받은 신청의 건수
     * @param isOpen 현재 기수에서 커피챗을 열어 두었는지
     */
    fun cardType(
        upcomingAppointmentCount: Long,
        respondableRequestCount: Long,
        isOpen: Boolean,
    ): CoffeeChatHomeCardType =
        when {
            upcomingAppointmentCount > 0 -> CoffeeChatHomeCardType.UPCOMING_APPOINTMENT
            respondableRequestCount > 0 -> CoffeeChatHomeCardType.RESPONSE_NEEDED
            !isOpen -> CoffeeChatHomeCardType.OPEN_GUIDE
            else -> CoffeeChatHomeCardType.REQUEST_GUIDE
        }
}
