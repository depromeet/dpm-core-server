package core.domain.coffeeChat.stats.service

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedRequestTally
import core.domain.coffeeChat.stats.vo.CoffeeChatResponseStats
import java.time.Duration

/**
 * 받은 신청 가운데 무엇을 응답 통계에 세는지 정하는 규칙. 분모와 분자의 기준은 이 객체 한 곳에만 둔다.
 *
 * 확정된 기준이다: 응답률 = (수락 + 거절) ÷ (수락 + 거절 + 만료). 기준이 바뀌면 [outcomeOf] 만 고친다.
 *
 * - 응답: 받은 회원이 수락했거나 거절한 신청. 수락과 거절을 구분하지 않는다(수락률이 아니다).
 *   수락·거절은 응답 기한 전에만 저장되므로(저장소의 조건부 갱신) 응답한 신청은 모두 기한 안에 응답한 신청이다.
 * - 무응답: 응답 없이 응답 기한이 지난 신청. 만료로 저장된 신청과, 저장된 상태는 아직 대기지만 기한이 지난 신청이다.
 *   만료 전환이 늦게 돌아도 값이 달라지지 않도록 저장된 상태가 아니라 기한으로 판정한다
 *   ([core.domain.coffeeChat.request.aggregate.CoffeeChatRequest.statusAt] 과 같은 기준).
 * - 세지 않음: 아직 기한이 남은 대기 신청(결과가 정해지지 않았다)과, 응답 전에 신청자가 거둔 신청
 *   (받은 회원이 응답할 기회가 끝까지 주어지지 않았다).
 *
 * 분모는 응답과 무응답의 합이고 분자는 응답이다. 평균 응답 시간은 응답한 신청만으로 낸다.
 *
 * 응답 시각은 신청의 상태가 수락·거절로 바뀐 시각이다. 지금은 수락·거절이 마지막 상태라 이 값이 응답 시각으로 남는다.
 * 확정된 약속의 취소나 되제안처럼 응답 뒤에 상태가 다시 바뀌는 기능이 생기면 응답 시각을 따로 남겨야 한다.
 */
object CoffeeChatResponseStatsRule {
    /** 받은 신청 한 묶음이 응답 통계에서 차지하는 자리. */
    enum class Outcome {
        /** 기한 안에 응답했다. 분모와 분자에 모두 든다. */
        RESPONDED,

        /** 응답 없이 기한이 지났다. 분모에만 든다. */
        UNANSWERED,

        /** 분모에서 뺀다. */
        NOT_COUNTED,
    }

    /**
     * 저장된 상태가 [status] 이고 판정 시각에 응답 기한이 지났는지가 [responseDuePassed] 인 신청의 자리.
     * 상태가 새로 생기면 여기서 자리를 정해야 컴파일된다.
     */
    fun outcomeOf(
        status: CoffeeChatRequestStatus,
        responseDuePassed: Boolean,
    ): Outcome =
        when (status) {
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.REJECTED,
            -> Outcome.RESPONDED
            CoffeeChatRequestStatus.EXPIRED -> Outcome.UNANSWERED
            CoffeeChatRequestStatus.PENDING -> if (responseDuePassed) Outcome.UNANSWERED else Outcome.NOT_COUNTED
            CoffeeChatRequestStatus.WITHDRAWN -> Outcome.NOT_COUNTED
        }

    /** 받은 신청의 묶음별 집계 [tallies] 로 응답 통계를 낸다. 셀 신청이 없으면 건수는 0 이고 비율과 평균은 없다. */
    fun summarize(tallies: List<CoffeeChatReceivedRequestTally>): CoffeeChatResponseStats {
        val byOutcome = tallies.groupBy { outcomeOf(it.status, it.responseDuePassed) }
        val responded = byOutcome[Outcome.RESPONDED].orEmpty()
        val respondedCount = responded.sumOf { it.count }
        val unansweredCount = byOutcome[Outcome.UNANSWERED].orEmpty().sumOf { it.count }
        return CoffeeChatResponseStats(
            settledCount = respondedCount + unansweredCount,
            respondedInTimeCount = respondedCount,
            totalResponseTime = responded.fold(Duration.ZERO) { total, tally -> total.plus(tally.timeToStatusChange) },
        )
    }
}
