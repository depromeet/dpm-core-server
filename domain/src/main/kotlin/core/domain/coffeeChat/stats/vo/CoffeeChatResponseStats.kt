package core.domain.coffeeChat.stats.vo

import java.time.Duration

/**
 * 한 회원이 받은 커피챗 신청에 얼마나, 얼마나 빨리 응답했는지. 수락률이 아니다. 수락과 거절을 모두 응답으로 센다.
 * 어떤 신청을 세는지는 [core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule] 이 정한다.
 *
 * @property settledCount 결과가 정해진 받은 신청 수(분모). 응답한 신청과 응답 없이 기한이 지난 신청이다
 * @property respondedInTimeCount 그 가운데 응답 기한 안에 응답(수락·거절)한 신청 수(분자)
 * @property totalResponseTime 기한 안에 응답한 신청마다 신청 시각부터 응답 시각까지 걸린 시간을 더한 값
 */
data class CoffeeChatResponseStats(
    val settledCount: Long,
    val respondedInTimeCount: Long,
    val totalResponseTime: Duration,
) {
    init {
        require(respondedInTimeCount in 0..settledCount) { "responded count must be between 0 and settled count" }
        require(!totalResponseTime.isNegative) { "total response time must not be negative" }
    }

    /** 기한 내 응답률(정수 퍼센트). 결과가 정해진 받은 신청이 없으면 null 이다. */
    val responseRatePercent: Int? get() = CoffeeChatStatRate.percentOf(respondedInTimeCount, settledCount)

    /** 평균 응답 시간. 기한 안에 응답한 신청이 없으면 null 이다. */
    val averageResponseTime: Duration?
        get() = if (respondedInTimeCount == 0L) null else totalResponseTime.dividedBy(respondedInTimeCount)

    /** 평균 응답 시간을 초로 나타낸 값. 초 미만은 반올림한다. 기한 안에 응답한 신청이 없으면 null 이다. */
    val averageResponseSeconds: Long? get() = averageResponseTime?.plusMillis(HALF_SECOND_MILLIS)?.seconds

    companion object {
        private const val HALF_SECOND_MILLIS = 500L

        val EMPTY = CoffeeChatResponseStats(0, 0, Duration.ZERO)
    }
}
