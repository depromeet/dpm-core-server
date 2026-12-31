package core.domain.coffeeChat.request.port.inbound

import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.member.vo.MemberId

/**
 * 신청 이력 때문에 생기는 신청 제한을 묻는 창구. 구현은 application 의 CoffeeChatRequestHistoryQueryService 이고
 * 판정 규칙은 [core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy] 에 있다.
 *
 * 구현이 맡는 판정(기획 확정). 기수로 나누지 않고 신청자가 보낸 신청 전체를 따진다. 이전 기수에 보낸 신청도 들어간다.
 * - 같은 상대에게 보낸 신청이 대기 중이면 다시 보낼 수 없다.
 * - 같은 상대에게 보낸 신청이 거절되거나 만료된 뒤 7일 안에는 다시 보낼 수 없다. 이때 재신청 가능 시각을 함께 준다.
 * - 신청자가 보낸 대기 중 신청이 3건이면 더 보낼 수 없다.
 * 사유는 [core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason] 에 있다.
 *
 * 기획 답변을 기다리는 항목이라 여기서 정하지 않은 것: 서로 동시에 신청하는 교차 신청 허용 여부,
 * 확정된 약속을 취소한 뒤의 재신청 제한.
 *
 * 호출 계약
 * - 신청 가능 여부 판정 컴포넌트(application 의 CoffeeChatRequestEligibilityChecker)만 이 창구를 부른다.
 *   본인 여부, 신청자·상대의 현재 기수 활동 자격, 상대의 수신 열림은 판정 컴포넌트가 먼저 확인한 뒤에 부른다.
 * - 호출자의 트랜잭션 안에서 실행된다. 신청 생성은 신청자와 상대의 회원 행을 잠근 뒤에 판정하므로,
 *   구현은 별도 트랜잭션을 열지 말고 그 잠금 뒤의 최신 커밋을 읽어야 한다(판정 컴포넌트의 호출 계약 참고).
 */
interface CoffeeChatRequestHistoryQueryUseCase {
    /**
     * [requesterId] 가 [targetId] 에게 지금 신청하는 것을 막는 이력상의 제한.
     * 제한이 없으면 [CoffeeChatRequestEligibility.requestable] 을 돌려준다.
     */
    fun judgeByHistory(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility
}
