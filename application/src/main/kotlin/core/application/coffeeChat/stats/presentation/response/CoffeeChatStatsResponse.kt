package core.application.coffeeChat.stats.presentation.response

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.vo.CoffeeChatResponseStats
import core.domain.coffeeChat.stats.vo.CoffeeChatReviewKeywordCount
import io.swagger.v3.oas.annotations.media.Schema

/**
 * 명함에 붙이는 커피챗 지표. 집계 값만 담는다.
 *
 * 개별 후기, 한 줄 후기 본문, 작성자, 개별 약속, 노쇼 건수나 여부를 담는 필드는 없다.
 * 비율은 정수 퍼센트와 함께 분자·분모를 준다. 분모가 0 이면 비율은 null 이다(0% 가 아니다).
 * 받은 후기의 집계(reviewKeywords, summarySource)는 서로 다른 작성자가 모자라면 건수를 0 이 아니라 null 로 준다.
 * 후기가 없는지, 있지만 공개하지 않는지는 구분되지 않는다.
 */
@Schema(description = "명함에 붙이는 커피챗 지표. 조회 시점에 집계한 값이다")
data class CoffeeChatStatsResponse(
    @field:Schema(description = "받은 신청의 응답 통계")
    val response: CoffeeChatResponseStatsResponse,
    @field:Schema(description = "받은 후기의 키워드 집계. 서로 다른 작성자가 3명 미만이면 건수는 null, 키워드는 빈 리스트다")
    val reviewKeywords: CoffeeChatReviewKeywordStatsResponse,
    @field:Schema(description = "받은 후기 한 줄 요약. 아직 만들지 않아 항상 null 이다", nullable = true)
    val summary: String?,
    @field:Schema(description = "한 줄 요약의 재료가 되는 한 줄 후기의 수. 키워드 집계가 공개되지 않으면 이 값도 null 이다")
    val summarySource: CoffeeChatSummarySourceResponse,
) {
    companion object {
        /** 받은 후기의 집계를 공개하지 않는 응답. 받은 후기가 없을 때와 작성자가 모자랄 때가 같다. */
        fun withoutReviews(responseStats: CoffeeChatResponseStats): CoffeeChatStatsResponse =
            CoffeeChatStatsResponse(
                response = CoffeeChatResponseStatsResponse.of(responseStats),
                reviewKeywords =
                    CoffeeChatReviewKeywordStatsResponse(
                        reviewCount = null,
                        writerCount = null,
                        keywords = emptyList(),
                    ),
                summary = null,
                summarySource = CoffeeChatSummarySourceResponse(commentCount = null, writerCount = null),
            )

        fun of(
            responseStats: CoffeeChatResponseStats,
            reviews: CoffeeChatReceivedReviewTally,
            keywords: List<CoffeeChatReviewKeywordCount>,
        ): CoffeeChatStatsResponse =
            CoffeeChatStatsResponse(
                response = CoffeeChatResponseStatsResponse.of(responseStats),
                reviewKeywords =
                    CoffeeChatReviewKeywordStatsResponse(
                        reviewCount = reviews.reviewCount,
                        writerCount = reviews.writerCount,
                        keywords =
                            keywords.map {
                                CoffeeChatReviewKeywordCountResponse(
                                    keyword = it.keyword,
                                    count = it.count,
                                    rate = it.ratePercent,
                                )
                            },
                    ),
                // 요약의 생성 방식과 노출 기준이 정해지지 않았다. 키워드나 임의 문구로 채우지 않는다.
                summary = null,
                summarySource =
                    CoffeeChatSummarySourceResponse(
                        commentCount = reviews.commentCount,
                        writerCount = reviews.commentWriterCount,
                    ),
            )
    }
}

@Schema(
    description =
        "받은 신청의 응답 통계. 수락률이 아니라 응답률이다(수락과 거절을 모두 응답으로 센다). " +
            "이 회원이 보낸 신청은 세지 않는다",
)
data class CoffeeChatResponseStatsResponse(
    @field:Schema(
        description =
            "결과가 정해진 받은 신청 수(응답률의 분모). 응답한 신청과 응답 없이 응답 기한이 지난 신청의 합이다. " +
                "아직 기한이 남은 대기 신청과 응답 전에 신청자가 철회한 신청은 세지 않는다",
        example = "8",
    )
    val settledRequestCount: Long,
    @field:Schema(description = "그 가운데 응답 기한 안에 응답(수락 또는 거절)한 신청 수(응답률의 분자)", example = "6")
    val respondedInTimeCount: Long,
    @field:Schema(
        description =
            "기한 내 응답률(0 ~ 100 정수, 소수 첫째 자리에서 반올림). respondedInTimeCount ÷ settledRequestCount 다. " +
                "settledRequestCount 가 0 이면 null 이다",
        nullable = true,
        example = "75",
    )
    val responseRate: Int?,
    @field:Schema(
        description =
            "평균 응답 시간(초, 초 미만 반올림). 기한 안에 응답한 신청의 (응답 시각 - 신청 시각) 평균이다. " +
                "respondedInTimeCount 가 0 이면 null 이다",
        nullable = true,
        example = "5400",
    )
    val averageResponseSeconds: Long?,
) {
    companion object {
        fun of(stats: CoffeeChatResponseStats): CoffeeChatResponseStatsResponse =
            CoffeeChatResponseStatsResponse(
                settledRequestCount = stats.settledCount,
                respondedInTimeCount = stats.respondedInTimeCount,
                responseRate = stats.responseRatePercent,
                averageResponseSeconds = stats.averageResponseSeconds,
            )
    }
}

@Schema(
    description =
        "받은 후기의 키워드 집계. 이 회원이 상대였던 약속에서 다른 참여자가 쓴 만남 후기만 세고, " +
            "그 약속의 후기 작성 기간이 끝난 뒤부터 센다. 이 회원이 쓴 후기는 세지 않는다. " +
            "서로 다른 작성자가 3명 이상일 때만 공개한다. 모자라면 0명·1명·2명 모두 같은 값이다",
)
data class CoffeeChatReviewKeywordStatsResponse(
    @field:Schema(
        description =
            "집계 대상 후기 수(키워드 비율의 분모). 같은 작성자가 여러 약속에서 쓴 후기는 건수대로 센다. " +
                "공개하지 않으면 null 이다",
        nullable = true,
        example = "5",
    )
    val reviewCount: Long?,
    @field:Schema(
        description = "집계 대상 후기를 쓴 서로 다른 작성자 수. 공개하면 3 이상이고, 공개하지 않으면 null 이다",
        nullable = true,
        example = "4",
    )
    val writerCount: Long?,
    @field:Schema(
        description =
            "키워드별 선택 건수. 건수가 많은 순이고 같으면 키워드 선언 순서다. 공개하면 키워드 전부를 주고" +
                "(아무도 고르지 않은 키워드는 count 0), 공개하지 않으면 빈 리스트다",
    )
    val keywords: List<CoffeeChatReviewKeywordCountResponse>,
)

@Schema(description = "키워드 하나의 선택 건수")
data class CoffeeChatReviewKeywordCountResponse(
    // 열거값은 CoffeeChatReviewKeyword 에서 생성된다. allowableValues 를 함께 적으면 문서에 값이 두 번씩 나온다.
    @field:Schema(description = "키워드 코드값. 화면 문구는 클라이언트가 정한다")
    val keyword: CoffeeChatReviewKeyword,
    @field:Schema(description = "이 키워드를 고른 후기 수", example = "4")
    val count: Long,
    @field:Schema(description = "선택 비율(0 ~ 100 정수, 소수 첫째 자리에서 반올림). count ÷ reviewCount 다", example = "80")
    val rate: Int,
)

@Schema(description = "한 줄 요약의 재료가 되는 한 줄 후기의 수. 키워드 집계의 모수(reviewCount, writerCount)와 다른 값이다")
data class CoffeeChatSummarySourceResponse(
    @field:Schema(
        description = "집계 대상 후기 가운데 한 줄 후기가 있는 것의 수. 키워드 집계를 공개하지 않으면 null 이다",
        nullable = true,
        example = "3",
    )
    val commentCount: Long?,
    @field:Schema(
        description = "한 줄 후기를 남긴 서로 다른 작성자 수. 키워드 집계를 공개하지 않으면 null 이다",
        nullable = true,
        example = "2",
    )
    val writerCount: Long?,
)
