package core.application.coffeeChat.review.presentation.response

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReviewBoard
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/**
 * 약속 한 건의 후기 작성 상태. 조회한 회원 본인의 것만 담는다.
 *
 * 상대에 대한 필드는 없다. 상대가 후기를 썼는지, 언제 썼는지, 노쇼를 접수했는지는 이 응답으로 알 수 없다.
 * 상대가 만남 후기를 썼든 노쇼를 접수했든 아무것도 쓰지 않았든 응답이 같다. 후기 작성의 응답도 이 형태를 쓴다.
 */
@Schema(description = "약속 한 건의 후기 작성 상태(조회한 회원 기준)")
data class CoffeeChatReviewStatusResponse(
    @field:Schema(description = "신청 ID", example = "31")
    val requestId: Long,
    @field:Schema(
        description = "후기를 쓸 수 있게 되는 시각(UTC, ISO-8601). 약속 일시의 KST 날짜 다음 날 00:00 KST 다. 이 시각부터 쓸 수 있다",
        example = "2027-01-04T15:00:00Z",
    )
    val writableFrom: Instant,
    @field:Schema(
        description =
            "후기 작성 기한(UTC, ISO-8601). writableFrom 에서 KST 달력으로 이틀 뒤 00:00 KST 다. " +
                "이 시각부터는 쓸 수 없다(이 시각 직전까지 쓸 수 있다)",
        example = "2027-01-06T15:00:00Z",
    )
    val writableUntil: Instant,
    @field:Schema(
        description =
            "지금 내가 후기를 쓸 수 있는지. 아직 쓰지 않았고 서버 시각이 writableFrom 이상 writableUntil 미만일 때 true 다. " +
                "작성 요청에서 서버가 다시 판정한다",
    )
    val writable: Boolean,
    @field:Schema(description = "내가 상대에 대해 쓴 후기")
    val myReview: CoffeeChatMyReviewResponse,
) {
    companion object {
        fun of(
            requestId: CoffeeChatRequestId,
            board: CoffeeChatReviewBoard,
            now: Instant,
        ): CoffeeChatReviewStatusResponse {
            val mine = board.mine
            val myContent = mine?.let(board::visibleContentOf)
            return CoffeeChatReviewStatusResponse(
                requestId = requestId.value,
                writableFrom = board.period.opensAt,
                writableUntil = board.period.closesAt,
                writable = board.canWriteAt(now),
                myReview =
                    CoffeeChatMyReviewResponse(
                        status = board.myStatusAt(now),
                        type = myContent?.type,
                        keywords = myContent?.keywords.orEmpty(),
                        comment = myContent?.comment,
                        writtenAt = mine?.writtenAt,
                    ),
            )
        }
    }
}

@Schema(description = "내가 쓴 후기. 쓰지 않았으면 status 만 의미가 있다")
data class CoffeeChatMyReviewResponse(
    @field:Schema(
        description =
            "NOT_WRITTEN: 아직 쓰지 않음(작성 기간 전 포함), WRITTEN: 작성 완료(노쇼 접수 포함), " +
                "EXPIRED: 쓰지 않은 채 작성 기한이 지남",
    )
    val status: CoffeeChatReviewStatus,
    @field:Schema(description = "내가 고른 종류. MET: 만남, NO_SHOW: 노쇼 접수. 쓰지 않았으면 null", nullable = true)
    val type: CoffeeChatReviewType?,
    @field:Schema(description = "내가 고른 키워드. 쓰지 않았거나 노쇼 접수이면 빈 리스트다")
    val keywords: List<CoffeeChatReviewKeyword>,
    @field:Schema(description = "내가 쓴 한 줄 후기. 남기지 않았으면 null", nullable = true)
    val comment: String?,
    @field:Schema(description = "작성 시각(UTC, ISO-8601). 쓰지 않았으면 null", nullable = true)
    val writtenAt: Instant?,
) {
    // 로그에 내용이 남지 않게 한다.
    override fun toString(): String = "CoffeeChatMyReviewResponse(status=$status, writtenAt=$writtenAt)"
}
