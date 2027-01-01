package core.application.coffeeChat.home.presentation.controller

import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletResponse

@Tag(name = "Coffee Chat Home Query", description = "커피챗 홈 요약 조회 API")
interface CoffeeChatHomeQueryApi {
    @Operation(
        summary = "커피챗 홈 요약 조회",
        description =
            "홈 상단 카드 유형과 카드에 필요한 값을 한 번에 반환한다. 한 응답의 값은 모두 같은 판정 시각으로 계산한다. " +
                "cardType 은 서버가 다음 순서로 정한다: ① 다가오는 확정 약속이 있으면 UPCOMING_APPOINTMENT, " +
                "② 없고 내가 응답할 받은 신청이 있으면 RESPONSE_NEEDED, ③ 둘 다 없고 커피챗이 닫혀 있으면 OPEN_GUIDE, " +
                "④ 둘 다 없고 열려 있으면 REQUEST_GUIDE. 내가 보내고 응답을 기다리는 신청은 카드 유형에 영향을 주지 않는다. " +
                "upcomingAppointments 는 약속 시작 시각이 이른 순(같은 시각이면 신청 ID 가 작은 순)으로 최대 5건이고, " +
                "upcomingAppointmentCount 는 그와 별개인 전체 예정 건수다. 전체 목록은 " +
                "GET /v1/coffee-chats/me/requests/upcoming 으로 조회하며 같은 시각이면 totalCount 가 이 값과 같다. " +
                "약속 시작 시각이 된 순간 그 약속은 홈에서 빠진다. dDay 는 한국 시간 날짜 기준이며 약속이 오늘이면 0 이다. " +
                "상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 확정 약속은 남는다. " +
                "상대 회원이 영구 삭제되면 그 회원과의 신청이 함께 지워져 홈에서도 빠진다. " +
                "respondableRequestCount 는 응답 기한이 지나지 않은 대기 신청 중 지금 응답할 회원이 나인 것의 수이고, " +
                "정확히 한 건일 때만 respondableRequestId 에 그 신청 ID 가 온다. " +
                "isOpen 은 현재 기수의 내 설정이며 저장한 적이 없거나 활성 기수가 없으면 false 다. " +
                "hasUnreadNotification 은 알림함의 어느 탭이든 읽지 않은 알림이 있으면 true 다. " +
                "banners 는 GET /v1/coffee-chats/banners 와 같은 규칙의 노출 중인 배너(최대 3개)다. " +
                "banners 의 imageUrl 은 만료 시각이 있는 읽기 URL 이라 응답을 캐시하지 않는다. " +
                "이 조회는 읽기만 하며 신청 열람이나 알림 읽음을 기록하지 않는다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description =
                    "GLOBAL-401-01 로그인하지 않음(토큰 없음) / " +
                        "JWT-401-1 Authorization 헤더로 보낸 토큰이 만료됐거나 유효하지 않음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description =
                    "GLOBAL-403-01 read:member 권한 없음(현재 기수 역할 없음) / " +
                        "JWT-403-1 롤링페이퍼 외부인 토큰으로 호출(회원 전용 API)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "COHORT-404-1 기수 정보가 하나도 없어 약속 상대의 팀을 읽을 기수를 정할 수 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getHome(
        @Parameter(hidden = true) memberId: MemberId,
        response: HttpServletResponse,
    ): CustomResponse<CoffeeChatHomeResponse>
}
