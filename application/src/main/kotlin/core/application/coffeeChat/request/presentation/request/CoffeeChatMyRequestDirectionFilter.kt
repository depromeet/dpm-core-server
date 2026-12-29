package core.application.coffeeChat.request.presentation.request

import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection

/** 신청함 목록의 방향 필터. ALL 은 방향을 가리지 않는다. */
enum class CoffeeChatMyRequestDirectionFilter(
    val direction: CoffeeChatRequestDirection?,
) {
    ALL(null),
    RECEIVED(CoffeeChatRequestDirection.RECEIVED),
    SENT(CoffeeChatRequestDirection.SENT),
}
