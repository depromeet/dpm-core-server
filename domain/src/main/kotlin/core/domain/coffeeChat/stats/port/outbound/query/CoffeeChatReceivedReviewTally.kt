package core.domain.coffeeChat.stats.port.outbound.query

/**
 * 한 회원이 받은 후기 가운데 집계 조건에 맞는 것의 수. 작성자가 적으면 이 수만으로도 누가 썼는지 짐작할 수 있으므로
 * [core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule.isDisclosed] 를 통과했을 때만 응답에 싣는다.
 *
 * @property reviewCount 집계 대상 후기 수. 같은 작성자가 여러 약속에서 쓴 후기는 후기 건수대로 센다
 * @property writerCount 그 후기를 쓴 서로 다른 작성자 수
 * @property commentCount 집계 대상 후기 가운데 한 줄 후기가 있는 것의 수
 * @property commentWriterCount 한 줄 후기를 남긴 서로 다른 작성자 수
 */
data class CoffeeChatReceivedReviewTally(
    val reviewCount: Long,
    val writerCount: Long,
    val commentCount: Long,
    val commentWriterCount: Long,
) {
    companion object {
        val EMPTY = CoffeeChatReceivedReviewTally(0, 0, 0, 0)
    }
}
