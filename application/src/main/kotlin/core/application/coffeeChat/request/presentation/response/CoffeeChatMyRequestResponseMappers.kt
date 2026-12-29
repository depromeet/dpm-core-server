package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.coffeeChat.request.vo.CoffeeChatPlace

/** 내 커피챗 목록 응답들이 함께 쓰는 변환. 상대와 장소는 신청 생성·상세 응답과 같은 모양으로 내려준다. */
internal fun CoffeeChatCounterpart.toResponse(): CoffeeChatRequestMemberResponse =
    CoffeeChatRequestMemberResponse(memberId = memberId.value, name = name, part = part)

internal fun CoffeeChatPlace.toResponse(): CoffeeChatRequestPlaceResponse =
    CoffeeChatRequestPlaceResponse(name = name, address = address, naverMapUrl = mapUrl)
