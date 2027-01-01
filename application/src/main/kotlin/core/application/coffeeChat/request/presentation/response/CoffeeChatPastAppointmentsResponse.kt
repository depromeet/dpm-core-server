package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "지난 커피챗 약속(만남 기록) 목록의 한 페이지. 약속 시작 시각이 늦은 순이다")
data class CoffeeChatPastAppointmentsResponse(
    @field:Schema(
        description =
            "만난 횟수. 약속 시작 시각이 지난 확정 약속 전체의 수이며 month 와 무관하다. " +
                "거절·만료·철회된 신청과 아직 시작하지 않은 약속은 세지 않는다",
        example = "5",
    )
    val metCount: Long,
    @field:Schema(
        description = "조회 조건에 맞는 약속 수. month 를 주면 그 달의 수이고, 주지 않으면 metCount 와 같다. 페이지와 무관하다",
        example = "2",
    )
    val totalCount: Long,
    @field:Schema(description = "이 페이지의 약속. 대상이 없으면 빈 배열")
    val appointments: List<CoffeeChatPastAppointmentResponse>,
    @field:Schema(description = "다음 페이지가 있는지 여부", example = "false")
    val hasNext: Boolean,
    @field:Schema(
        description = "다음 페이지를 요청할 때 cursor 로 그대로 보내는 값. 다음 페이지가 없으면 null",
        example = "MTc5ODUwMjQwMDAwMDAwMDoxNTI",
        nullable = true,
    )
    val nextCursor: String?,
)

@Schema(description = "지난 커피챗 약속 한 건")
data class CoffeeChatPastAppointmentResponse(
    @field:Schema(description = "신청 ID. 상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다", example = "31")
    val requestId: Long,
    @field:Schema(description = "약속 시작 시각(UTC, ISO-8601). 월별로 묶을 때는 한국 시간(KST)으로 바꿔서 본다")
    val confirmedStartAt: Instant,
    @field:Schema(description = "처음 신청한 방향. SENT: 내가 보낸 신청, RECEIVED: 내가 받은 신청")
    val direction: CoffeeChatRequestDirection,
    @field:Schema(description = "상대 회원. 이름과 파트는 응답 시점의 프로필이다")
    val counterpart: CoffeeChatRequestMemberResponse,
    @field:Schema(description = "만난 장소")
    val place: CoffeeChatRequestPlaceResponse,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            counterpart: CoffeeChatCounterpart,
        ): CoffeeChatPastAppointmentResponse =
            CoffeeChatPastAppointmentResponse(
                requestId = request.requireId().value,
                confirmedStartAt = checkNotNull(request.confirmedStartAt) { "confirmed appointment has no start time" },
                direction = request.directionFor(viewerId),
                counterpart = counterpart.toResponse(),
                place = request.place.toResponse(),
            )
    }
}
