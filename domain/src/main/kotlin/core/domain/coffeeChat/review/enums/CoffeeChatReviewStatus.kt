package core.domain.coffeeChat.review.enums

import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import java.time.Instant

/** 약속 한 건에서 참여자 한 명의 후기 작성 상태. 작성한 본인에게만 보여 주고 상대에게는 알려 주지 않는다. */
enum class CoffeeChatReviewStatus {
    /** 아직 쓰지 않았고 작성 기한이 지나지 않았다. 작성 기간이 시작되기 전도 여기에 든다. */
    NOT_WRITTEN,

    /** 후기를 썼다(노쇼 접수 포함). 한 번 쓰면 기한이 지나도 이 상태다. */
    WRITTEN,

    /** 쓰지 않은 채 작성 기한이 지났다. */
    EXPIRED,
    ;

    companion object {
        /** 후기를 썼는지([written])와 작성 기간, 판정 시각으로 상태를 정한다. 작성 여부가 기한보다 먼저다. */
        fun of(
            written: Boolean,
            period: CoffeeChatReviewPeriod,
            now: Instant,
        ): CoffeeChatReviewStatus =
            when {
                written -> WRITTEN
                period.hasClosedAt(now) -> EXPIRED
                else -> NOT_WRITTEN
            }
    }
}
