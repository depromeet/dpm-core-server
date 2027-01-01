package core.domain.coffeeChat.request.enums

/**
 * 한 당사자가 본 신청의 방향. 처음 신청한 쪽을 기준으로 하며 회차가 바뀌어도 달라지지 않는다.
 * 지금 누가 응답할 차례인지는 방향이 아니라 회차의 응답자로 따로 본다.
 */
enum class CoffeeChatRequestDirection {
    /** 내가 보낸 신청. */
    SENT,

    /** 내가 받은 신청. */
    RECEIVED,
}
