package core.domain.coffeeChat.stats.vo

/**
 * 커피챗 지표의 비율 표현. 0 ~ 100 의 정수 퍼센트이고 소수 첫째 자리에서 반올림한다(세션 피드백 통계와 같은 방식).
 * 분모가 0 이면 값이 없다(null). 0% 로 채우지 않는다. 분자와 분모를 응답에 함께 주므로 다른 자릿수가 필요하면 그 값으로 계산한다.
 */
object CoffeeChatStatRate {
    fun percentOf(
        count: Long,
        total: Long,
    ): Int? {
        require(count in 0..total) { "count must be between 0 and total" }
        if (total == 0L) return null
        return ((count * 200 + total) / (total * 2)).toInt()
    }
}
