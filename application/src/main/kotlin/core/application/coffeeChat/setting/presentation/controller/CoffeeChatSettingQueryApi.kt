package core.application.coffeeChat.setting.presentation.controller

import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Setting Query", description = "본인 커피챗 설정 조회 API")
interface CoffeeChatSettingQueryApi {
    @Operation(
        summary = "본인 커피챗 설정 조회",
        description =
            "로그인한 멤버가 현재 기수에서 쓰는 커피챗 열어두기 값과 가능한 시간 줄 목록을 반환한다. " +
                "현재 기수 활동 회원만 쓸 수 있다. 이전 기수에만 소속된 회원, 가입 승인 대기, 역할 미배정, " +
                "활동 정지·종료 회원은 403 또는 404(MEMBER-404-04) 를 받는다. " +
                "인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)은 인증 단계에서 401 이다. " +
                "계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리한다. " +
                "설정은 기수마다 따로이며 새 기수에서는 닫힘·빈 목록에서 시작한다. " +
                "활성 기수가 없으면 이전 기수의 설정으로 넘어가지 않고 404(COHORT-404-1) 를 반환한다. " +
                "이번 기수에 설정을 저장한 적이 없으면 isOpen 은 false, availableTimes 는 빈 목록이다. " +
                "가능한 시간은 저장한 순서대로 반환되고, 한 줄은 요일 여러 개와 시작·끝 시각(KST, HH:mm), 선택 메모로 이루어진다. " +
                "하루의 끝에 끝나는 줄의 끝 시각은 24:00 이다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "조회 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "401",
                description =
                    "인증 필요. 인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)도 여기에 해당. " +
                        "계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "403",
                description = "회원 조회 권한(read:member) 없음. 현재 기수 역할이 없는 토큰",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "404",
                description = "MEMBER-404-04 현재 기수 활동 회원이 아님. COHORT-404-1 활성 기수가 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun getMySetting(memberId: MemberId): CustomResponse<CoffeeChatSettingResponse>
}
