package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.request.port.inbound.CoffeeChatRequestHistoryQueryUseCase
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 신청 이력에 따른 신청 제한 판정. 명함 화면의 신청 가능 여부와 신청 생성의 최종 검증이 이 구현 하나를 쓴다.
 *
 * - 지금 활성 기수에 보낸 신청만 본다. 자격과 수신 설정이 기수 단위라 이전 기수의 대기·거절·만료 신청은
 *   새 기수의 한도와 재신청 제한에 들어가지 않는다.
 * - 판정 규칙은 [CoffeeChatRequestHistoryPolicy] 에 있다. 여기서는 읽은 이력과 현재 시각을 넘기기만 한다.
 * - 새 트랜잭션을 열지 않고 호출자의 트랜잭션에 참여한다. 신청 생성에서는 회원 행을 잠근 READ_COMMITTED 트랜잭션 안에서
 *   불리므로, 같은 신청자의 앞선 요청이 커밋한 신청을 반드시 보고 판정한다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatRequestHistoryQueryService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val clock: Clock,
) : CoffeeChatRequestHistoryQueryUseCase {
    override fun judgeByHistory(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility =
        CoffeeChatRequestHistoryPolicy.judge(
            sentRequests =
                coffeeChatRequestPersistencePort.findSentHistory(
                    requesterId = requesterId,
                    cohortId = cohortQueryUseCase.getActiveCohortId(),
                    targetId = targetId,
                ),
            targetId = targetId,
            now = clock.instant(),
        )
}
