package core.application.coffeeChat.home.presentation.response

import com.fasterxml.jackson.annotation.JsonProperty
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerResponse
import core.application.coffeeChat.home.application.service.CoffeeChatHomeSnapshot
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestPlaceResponse
import core.application.coffeeChat.request.presentation.response.toResponse
import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import core.domain.coffeeChat.home.enums.CoffeeChatHomeCardType
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatTeamCounterpart
import core.domain.coffeeChat.request.service.CoffeeChatAppointmentDDayRule
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "커피챗 홈 요약. 한 응답의 값은 모두 같은 판정 시각으로 계산한다")
data class CoffeeChatHomeResponse(
    @field:Schema(
        description =
            "상단 카드 유형. 서버가 아래 순서로 정한다. " +
                "UPCOMING_APPOINTMENT: 다가오는 확정 약속이 있음, " +
                "RESPONSE_NEEDED: 확정 약속은 없고 내가 응답할 받은 신청이 있음, " +
                "OPEN_GUIDE: 둘 다 없고 커피챗이 닫혀 있음(열어두기 안내), " +
                "REQUEST_GUIDE: 둘 다 없고 커피챗이 열려 있음(먼저 신청하기 안내). 값이 늘어날 수 있다",
    )
    val cardType: CoffeeChatHomeCardType,
    @field:Schema(
        description =
            "다가오는 확정 약속의 전체 건수. upcomingAppointments 에 담긴 수(최대 5)와 별개이며 " +
                "GET /v1/coffee-chats/me/requests/upcoming 의 totalCount 와 같은 기준이다",
        example = "7",
    )
    val upcomingAppointmentCount: Long,
    @field:Schema(description = "다가오는 확정 약속. 약속 시작 시각이 이른 순으로 최대 5건이며 없으면 빈 배열")
    val upcomingAppointments: List<CoffeeChatHomeAppointmentResponse>,
    @field:Schema(
        description = "내가 응답할 받은 신청 수. 응답 기한이 지나지 않은 대기 신청 중 지금 응답할 회원이 나인 것이다",
        example = "1",
    )
    val respondableRequestCount: Long,
    @field:Schema(
        description =
            "응답할 받은 신청이 정확히 한 건일 때 바로 열 신청 ID. 한 건도 없거나 두 건 이상이면 null. " +
                "상세는 GET /v1/coffee-chats/requests/{requestId} 로 조회한다",
        example = "31",
        nullable = true,
    )
    val respondableRequestId: Long?,
    // is 로 시작하는 Boolean 은 필드에 붙인 문서 설명이 OpenAPI 스키마에 실리지 않아 getter 에 붙인다.
    @get:Schema(description = "현재 기수에서 커피챗을 열어 두었는지. 이번 기수에 설정을 저장한 적이 없으면 false", example = "true")
    val isOpen: Boolean,
    @field:Schema(
        description =
            "알림함에 읽지 않은 알림이 있는지. 탭을 가리지 않으며 GET /v1/notifications/inbox/unread 의 hasUnread 와 같은 기준이다",
        example = "false",
    )
    val hasUnreadNotification: Boolean,
    @field:Schema(
        description =
            "노출 중인 이벤트 배너. GET /v1/coffee-chats/banners 와 같은 규칙으로 표시 순서대로 최대 3개이며 없으면 빈 배열",
    )
    val banners: List<CoffeeChatBannerResponse>,
) {
    companion object {
        fun of(
            cardType: CoffeeChatHomeCardType,
            snapshot: CoffeeChatHomeSnapshot,
            banners: List<VisibleCoffeeChatBanner>,
            viewerId: MemberId,
            now: Instant,
        ): CoffeeChatHomeResponse =
            CoffeeChatHomeResponse(
                cardType = cardType,
                upcomingAppointmentCount = snapshot.upcomingAppointmentCount,
                upcomingAppointments =
                    snapshot.upcomingAppointments.map { CoffeeChatHomeAppointmentResponse.of(it, viewerId, now) },
                respondableRequestCount = snapshot.respondableRequests.count,
                respondableRequestId = snapshot.respondableRequests.soleRequestId?.value,
                isOpen = snapshot.isOpen,
                hasUnreadNotification = snapshot.hasUnreadNotification,
                banners = banners.map(CoffeeChatBannerResponse::from),
            )
    }
}

/**
 * 홈에 싣는 다가오는 확정 약속 한 건. 확정된 약속의 당사자에게만 나가므로 오픈채팅 링크를 함께 준다.
 */
@Schema(description = "다가오는 확정 약속 한 건")
data class CoffeeChatHomeAppointmentResponse(
    @field:Schema(
        description =
            "신청 ID. 상세(GET /v1/coffee-chats/requests/{requestId})와 토크 메뉴로 들어갈 때 쓴다",
        example = "31",
    )
    val requestId: Long,
    @field:Schema(description = "약속 시작 시각(UTC, ISO-8601)")
    val confirmedStartAt: Instant,
    // 게터 이름(getDDay)에서 JSON 이름을 유추하면 dday 가 될 수 있어 이름을 고정한다.
    @get:JsonProperty("dDay")
    @field:Schema(
        description = "D-day. 한국 시간 날짜 기준으로 오늘부터 약속일까지 남은 일수이며 약속이 오늘이면 0 이다",
        example = "3",
    )
    val dDay: Int,
    @field:Schema(description = "상대 회원. 이름·파트·팀은 응답 시점의 값이다")
    val counterpart: CoffeeChatHomeCounterpartResponse,
    @field:Schema(description = "만날 장소")
    val place: CoffeeChatRequestPlaceResponse,
    @field:Schema(description = "카카오톡 오픈채팅 링크. 일정이 확정된 두 당사자에게만 내려간다")
    val openChatUrl: String,
) {
    companion object {
        fun of(
            appointment: CoffeeChatHomeSnapshot.Appointment,
            viewerId: MemberId,
            now: Instant,
        ): CoffeeChatHomeAppointmentResponse {
            val request = appointment.request
            val startAt = checkNotNull(request.confirmedStartAt) { "confirmed appointment has no start time" }
            return CoffeeChatHomeAppointmentResponse(
                requestId = request.requireId().value,
                confirmedStartAt = startAt,
                dDay = CoffeeChatAppointmentDDayRule.dDay(startAt, now),
                counterpart = CoffeeChatHomeCounterpartResponse.from(appointment.counterpart),
                place = request.place.toResponse(),
                openChatUrl =
                    checkNotNull(request.openChatUrlFor(viewerId)) {
                        "open chat url is not available for this appointment"
                    }.value,
            )
        }
    }
}

@Schema(description = "약속 상대 회원")
data class CoffeeChatHomeCounterpartResponse(
    @field:Schema(description = "상대 회원 ID", example = "152")
    val memberId: Long,
    @field:Schema(description = "실명", example = "홍길동")
    val name: String,
    // 열거값은 MemberPart 에서 생성된다. allowableValues 를 함께 적으면 문서에 값이 두 번씩 나온다.
    @field:Schema(description = "파트. 없으면 null(미배정)", nullable = true)
    val part: MemberPart?,
    @field:Schema(
        description =
            "현재 기수 팀 번호. 팀 미배정이거나 상대가 현재 기수 활동 회원이 아니면 null. " +
                "활성 기수가 없는 동안은 번호가 가장 큰 기수를 기준으로 한다",
        example = "3",
        nullable = true,
    )
    val teamNumber: Int?,
) {
    companion object {
        fun from(counterpart: CoffeeChatTeamCounterpart): CoffeeChatHomeCounterpartResponse =
            CoffeeChatHomeCounterpartResponse(
                memberId = counterpart.counterpart.memberId.value,
                name = counterpart.counterpart.name,
                part = counterpart.counterpart.part,
                teamNumber = counterpart.teamNumber,
            )
    }
}
