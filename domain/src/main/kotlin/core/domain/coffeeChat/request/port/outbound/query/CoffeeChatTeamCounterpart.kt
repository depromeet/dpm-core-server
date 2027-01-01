package core.domain.coffeeChat.request.port.outbound.query

/**
 * 상대 회원의 표시 정보([CoffeeChatCounterpart])에 한 기수의 팀 번호를 더한 값.
 *
 * @property teamNumber 조회한 기수에서 상대가 속한 팀의 번호. 그 기수에 배정된 팀이 없으면 null
 *   (팀 미배정, 그 기수의 활동 회원이 아님). 디퍼 목록의 팀 번호와 같은 값이다
 */
data class CoffeeChatTeamCounterpart(
    val counterpart: CoffeeChatCounterpart,
    val teamNumber: Int?,
)
