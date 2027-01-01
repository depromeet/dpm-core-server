package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "예정된 커피챗 약속 목록의 한 페이지. 약속 시작 시각이 이른 순이다")
data class CoffeeChatUpcomingAppointmentsResponse(
    @field:Schema(description = "예정된 약속 수. 아직 시작하지 않은 확정 약속 전체의 수이며 페이지와 무관하다", example = "2")
    val totalCount: Long,
    @field:Schema(description = "이 페이지의 약속. 대상이 없으면 빈 배열")
    val appointments: List<CoffeeChatUpcomingAppointmentResponse>,
    @field:Schema(description = "다음 페이지가 있는지 여부", example = "false")
    val hasNext: Boolean,
    @field:Schema(
        description = "다음 페이지(더 늦게 시작하는 약속)를 요청할 때 cursor 로 그대로 보내는 값. 다음 페이지가 없으면 null",
        example = "MTc5ODUwMjQwMDAwMDAwMDoxNTI",
        nullable = true,
    )
    val nextCursor: String?,
)

/**
 * 예정된 약속 한 건. 확정된 약속의 당사자에게만 나가는 목록이라 오픈채팅 링크를 함께 준다.
 */
@Schema(description = "예정된 커피챗 약속 한 건")
data class CoffeeChatUpcomingAppointmentResponse(
    @field:Schema(description = "신청 ID. 상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다", example = "31")
    val requestId: Long,
    @field:Schema(description = "약속 시작 시각(UTC, ISO-8601)")
    val confirmedStartAt: Instant,
    @field:Schema(description = "처음 신청한 방향. SENT: 내가 보낸 신청, RECEIVED: 내가 받은 신청")
    val direction: CoffeeChatRequestDirection,
    @field:Schema(description = "상대 회원. 이름과 파트는 응답 시점의 프로필이다")
    val counterpart: CoffeeChatRequestMemberResponse,
    @field:Schema(description = "만날 장소")
    val place: CoffeeChatRequestPlaceResponse,
    @field:Schema(description = "카카오톡 오픈채팅 링크. 일정이 확정된 두 당사자에게만 내려간다")
    val openChatUrl: String,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            counterpart: CoffeeChatCounterpart,
        ): CoffeeChatUpcomingAppointmentResponse =
            CoffeeChatUpcomingAppointmentResponse(
                requestId = request.requireId().value,
                confirmedStartAt = checkNotNull(request.confirmedStartAt) { "confirmed appointment has no start time" },
                direction = request.directionFor(viewerId),
                counterpart = counterpart.toResponse(),
                place = request.place.toResponse(),
                openChatUrl =
                    checkNotNull(request.openChatUrlFor(viewerId)) {
                        "open chat url is not available for this appointment"
                    }.value,
            )
    }
}
