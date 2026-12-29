package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.request.port.inbound.CoffeeChatRequestHistoryQueryUseCase
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * 신청 이력에 따른 신청 제한 판정. 명함 화면의 신청 가능 여부와 신청 생성의 최종 검증이 이 구현 하나를 쓴다.
 *
 * - 기수로 나누지 않고 회원 기준으로 본다. 이전 기수에 보낸 신청이라도 응답 기한이 남은 대기 신청은 대기 한도에 들어가고,
 *   거절·만료된 지 7일이 지나지 않았으면 재신청 제한이 걸린다. 현재 기수는 신청 자격과 수신 설정 판정
 *   ([CoffeeChatRequestEligibilityChecker])에만 쓴다.
 * - 판정 시각은 한 번만 읽는다. 저장소 조회 조건과 [CoffeeChatRequestHistoryPolicy] 가 같은 시각을 쓴다.
 *   DB 의 시각 컬럼이 마이크로초까지라 그 아래는 버린다. 응답 기한과 거절 시각도 마이크로초 단위라 판정 결과는 달라지지 않는다.
 * - 판정 규칙은 [CoffeeChatRequestHistoryPolicy] 에 있다. 저장소는 판정에 쓰일 수 있는 행만 골라 읽을 뿐이고,
 *   읽은 행을 다시 같은 규칙으로 판정한다.
 * - 새 트랜잭션을 열지 않고 호출자의 트랜잭션에 참여한다. 신청 생성에서는 회원 행을 잠근 READ_COMMITTED 트랜잭션 안에서
 *   불리므로, 같은 신청자의 앞선 요청이 커밋한 신청을 반드시 보고 판정한다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatRequestHistoryQueryService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val clock: Clock,
) : CoffeeChatRequestHistoryQueryUseCase {
    override fun judgeByHistory(
        requesterId: MemberId,
        targetId: MemberId,
    ): CoffeeChatRequestEligibility {
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        return CoffeeChatRequestHistoryPolicy.judge(
            sentRequests =
                coffeeChatRequestPersistencePort.findSentHistory(
                    requesterId = requesterId,
                    targetId = targetId,
                    now = now,
                    reapplyWait = CoffeeChatRequestHistoryPolicy.REAPPLY_WAIT,
                ),
            targetId = targetId,
            now = now,
        )
    }
}
