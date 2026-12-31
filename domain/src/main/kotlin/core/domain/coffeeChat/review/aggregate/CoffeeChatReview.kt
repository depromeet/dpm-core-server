package core.domain.coffeeChat.review.aggregate

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.coffeeChat.review.vo.CoffeeChatReviewId
import core.domain.member.vo.MemberId
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 확정된 약속 한 건에 참여자 한 명이 상대에 대해 남긴 후기(또는 노쇼 접수) 한 건.
 *
 * - 약속([requestId])과 작성자([writerId])마다 한 건뿐이다. 한 번 쓰면 고치거나 지우지 않는다.
 * - 후기의 대상은 그 약속의 상대다. 신청의 두 당사자는 바뀌지 않으므로 대상을 따로 들고 있지 않는다.
 * - 내용([content])을 누구에게 보여 줄지는 [core.domain.coffeeChat.review.service.CoffeeChatReviewVisibilityRule] 이 정한다.
 * - [writerIsTestAccount] 는 작성할 때 작성자가 QA 계정이었는지다. 통계에서 QA 계정의 후기를 빼는 데만 쓰고 응답에는 넣지 않는다.
 *   탈퇴하면 가입 이메일이 익명 주소로 바뀌어 나중에는 알 수 없으므로 작성할 때 남긴다.
 *
 * 로그에 내용이 남지 않도록 [toString] 은 식별에 필요한 값만 내보낸다.
 */
class CoffeeChatReview private constructor(
    val id: CoffeeChatReviewId?,
    val requestId: CoffeeChatRequestId,
    val writerId: MemberId,
    val writerIsTestAccount: Boolean,
    val content: CoffeeChatReviewContent,
    val writtenAt: Instant,
) {
    fun withId(id: CoffeeChatReviewId): CoffeeChatReview =
        CoffeeChatReview(id, requestId, writerId, writerIsTestAccount, content, writtenAt)

    override fun toString(): String =
        "CoffeeChatReview(id=$id, requestId=$requestId, writerId=$writerId, writtenAt=$writtenAt)"

    companion object {
        /**
         * 새 후기. 작성 시각은 DB 정밀도(마이크로초)에 맞춰 자른다. 저장한 값과 다시 읽은 값이 같아야 하기 때문이다.
         * 작성자가 그 약속의 당사자인지, 작성 기간인지는 호출한 서비스가 먼저 확인한다.
         */
        fun write(
            requestId: CoffeeChatRequestId,
            writerId: MemberId,
            writerIsTestAccount: Boolean,
            content: CoffeeChatReviewContent,
            now: Instant,
        ): CoffeeChatReview =
            CoffeeChatReview(
                id = null,
                requestId = requestId,
                writerId = writerId,
                writerIsTestAccount = writerIsTestAccount,
                content = content,
                writtenAt = now.truncatedTo(ChronoUnit.MICROS),
            )

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(
            id: CoffeeChatReviewId,
            requestId: CoffeeChatRequestId,
            writerId: MemberId,
            writerIsTestAccount: Boolean,
            content: CoffeeChatReviewContent,
            writtenAt: Instant,
        ): CoffeeChatReview = CoffeeChatReview(id, requestId, writerId, writerIsTestAccount, content, writtenAt)
    }
}
