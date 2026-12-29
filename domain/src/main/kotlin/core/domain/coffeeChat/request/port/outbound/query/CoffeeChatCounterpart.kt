package core.domain.coffeeChat.request.port.outbound.query

import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId

/**
 * 목록에 보여 줄 상대 회원의 표시 정보. 회원 행의 지금 값이다.
 * 상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 회원 행이 남아 있으면 읽힌다.
 *
 * @property part 파트. 미배정이거나 알 수 없는 값이면 null
 */
data class CoffeeChatCounterpart(
    val memberId: MemberId,
    val name: String,
    val part: MemberPart?,
)
