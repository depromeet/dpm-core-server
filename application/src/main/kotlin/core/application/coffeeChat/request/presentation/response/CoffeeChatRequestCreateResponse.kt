package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfile
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/**
 * 신청 완료 화면에 필요한 값. 오픈채팅 링크는 일정이 확정된 뒤에만 보여 주는 값이라 여기에 필드 자체를 두지 않는다.
 */
@Schema(description = "커피챗 신청 결과. 오픈채팅 링크는 포함하지 않는다")
data class CoffeeChatRequestCreateResponse(
    @field:Schema(description = "신청 ID", example = "31")
    val requestId: Long,
    @field:Schema(
        description =
            "신청 상태. 새로 만든 신청은 PENDING 이다. 같은 요청 키로 다시 보낸 경우에는 그 신청의 지금 상태가 나간다" +
                "(응답 기한이 지난 대기 신청은 EXPIRED). 값이 늘어날 수 있다",
    )
    val status: CoffeeChatRequestStatus,
    @field:Schema(description = "신청 시각(UTC, ISO-8601)")
    val requestedAt: Instant,
    @field:Schema(description = "상대가 응답해야 하는 기한(UTC, ISO-8601). 신청 시각에서 7일 뒤다")
    val responseDueAt: Instant,
    @field:Schema(description = "신청을 받은 회원. 이름과 파트는 응답 시점의 프로필이다(재전송 응답에서도 처음 신청 때 값이 아니다)")
    val receiver: CoffeeChatRequestMemberResponse,
    @field:Schema(description = "첫 번째 후보 일시(UTC, ISO-8601). 신청자가 보낸 순서 그대로다")
    val firstProposedAt: Instant,
    @field:Schema(description = "두 번째 후보 일시(UTC, ISO-8601)")
    val secondProposedAt: Instant,
    @field:Schema(description = "만날 장소")
    val place: CoffeeChatRequestPlaceResponse,
    @field:Schema(description = "신청자가 남긴 이야기")
    val story: String,
) {
    companion object {
        /**
         * 처음 신청할 때의 값으로 만든다. 일정과 응답 기한은 최초 회차 기준이다.
         * 상태와 상대의 이름·파트([receiver])만 지금 값이다. 신청에는 상대의 이름·파트를 따로 남기지 않는다.
         */
        fun of(
            request: CoffeeChatRequest,
            receiver: MemberProfile,
            now: Instant,
        ): CoffeeChatRequestCreateResponse =
            CoffeeChatRequestCreateResponse(
                requestId = request.requireId().value,
                status = request.statusAt(now),
                requestedAt = request.requestedAt,
                responseDueAt = request.firstRound.responseDueAt,
                receiver =
                    CoffeeChatRequestMemberResponse(
                        memberId = receiver.memberId,
                        name = receiver.name,
                        part = receiver.part,
                    ),
                firstProposedAt = request.firstRound.firstProposedAt,
                secondProposedAt = request.firstRound.secondProposedAt,
                place =
                    CoffeeChatRequestPlaceResponse(
                        name = request.place.name,
                        address = request.place.address,
                        naverMapUrl = request.place.mapUrl,
                    ),
                story = request.story,
            )
    }
}

@Schema(description = "커피챗 신청의 상대 회원")
data class CoffeeChatRequestMemberResponse(
    @field:Schema(description = "회원 ID", example = "42")
    val memberId: Long,
    @field:Schema(description = "이름")
    val name: String,
    @field:Schema(description = "파트. 미배정이면 null", nullable = true)
    val part: MemberPart?,
)

@Schema(description = "커피챗 장소")
data class CoffeeChatRequestPlaceResponse(
    @field:Schema(description = "장소 이름")
    val name: String,
    @field:Schema(description = "장소 주소. 주소가 없는 장소는 빈 문자열이다")
    val address: String,
    @field:Schema(description = "장소 링크(http 또는 https). 신청자가 보낸 값 그대로다")
    val naverMapUrl: String,
)
