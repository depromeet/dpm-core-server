package core.application.coffeeChat.review.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.review.application.exception.CoffeeChatReviewException
import core.application.coffeeChat.review.application.exception.CoffeeChatReviewExceptionCode
import core.application.coffeeChat.review.presentation.response.CoffeeChatReviewStatusResponse
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReviewBoard
import core.domain.coffeeChat.review.port.outbound.CoffeeChatReviewPersistencePort
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 약속 한 건의 후기 작성 상태 조회.
 *
 * - 신청한 회원과 받은 회원만 볼 수 있다. 그 밖의 회원에게는 없는 신청과 같은 COFFEE_CHAT_REQUEST-404-02 로 답한다.
 * - 일정이 확정된 신청만 대상이다. 확정이 아니면 COFFEE_CHAT_REVIEW-409-01 이다.
 * - 내 후기의 상태(작성 전·작성 완료·기한 지남)와 내가 쓴 내용만 준다([CoffeeChatReviewBoard]).
 *   작성 기간과 상태 판정은 작성 요청과 같은 도메인 규칙([CoffeeChatReviewPeriod])을 쓴다.
 * - 상대가 썼는지, 언제 썼는지, 노쇼를 접수했는지는 주지 않는다. 상대가 무엇을 했든 응답이 같다.
 *
 * 읽기 전용 트랜잭션 하나에서 실행한다. 기본 격리 수준(REPEATABLE READ)의 한 스냅샷에서 신청과 후기를 읽는다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatReviewQueryService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatReviewPersistencePort: CoffeeChatReviewPersistencePort,
    private val clock: Clock,
) {
    fun getStatus(
        viewerId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatReviewStatusResponse {
        val request =
            coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(viewerId) }
                ?: throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)
        val confirmedStartAt =
            request.confirmedStartAt?.takeIf { request.status == CoffeeChatRequestStatus.CONFIRMED }
                ?: throw CoffeeChatReviewException(CoffeeChatReviewExceptionCode.REQUEST_NOT_CONFIRMED)
        val board =
            CoffeeChatReviewBoard(
                viewerId = viewerId,
                period = CoffeeChatReviewPeriod.of(confirmedStartAt),
                reviews = coffeeChatReviewPersistencePort.findAllByRequestId(requestId),
            )
        return CoffeeChatReviewStatusResponse.of(requestId, board, clock.instant())
    }
}
