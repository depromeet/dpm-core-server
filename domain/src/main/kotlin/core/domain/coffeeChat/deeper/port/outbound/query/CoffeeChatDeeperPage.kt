package core.domain.coffeeChat.deeper.port.outbound.query

/**
 * 열어둔 디퍼 목록의 한 페이지.
 *
 * [totalCount] 는 페이지와 무관하게 같은 조건(전체 또는 고른 파트)에 맞는 전체 인원 수다.
 * 범위를 벗어난 페이지를 요청하면 [deepers] 는 비고 [totalCount] 는 그대로 온다.
 */
data class CoffeeChatDeeperPage(
    val totalCount: Long,
    val deepers: List<CoffeeChatDeeper>,
)
