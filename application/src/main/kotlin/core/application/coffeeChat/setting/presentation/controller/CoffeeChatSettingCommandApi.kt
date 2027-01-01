package core.application.coffeeChat.setting.presentation.controller

import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimesReplaceRequest
import core.application.coffeeChat.setting.presentation.request.CoffeeChatOpenUpdateRequest
import core.application.coffeeChat.setting.presentation.response.CoffeeChatAvailableTimesReplaceResponse
import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Setting Command", description = "본인 커피챗 설정 변경 API")
interface CoffeeChatSettingCommandApi {
    @Operation(
        summary = "본인 커피챗 열어두기 변경",
        description =
            "현재 기수의 커피챗 열어두기 값을 바로 저장한다. " +
                "현재 기수 활동 회원만 쓸 수 있다. 이전 기수에만 소속된 회원, 가입 승인 대기, 역할 미배정, " +
                "활동 정지·종료 회원은 403 또는 404(MEMBER-404-04) 를 받는다. " +
                "인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)은 인증 단계에서 401 이다. " +
                "계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리한다. " +
                "설정은 기수마다 따로이며 새 기수에서는 닫힘·빈 목록에서 시작한다. " +
                "활성 기수가 없으면 이전 기수의 설정으로 넘어가지 않고 404(COHORT-404-1) 를 반환한다. " +
                "가능한 시간이 한 줄도 없으면 열 수 없고 409(COFFEE_CHAT_SETTING-409-01) 를 반환한다. " +
                "본인 명함을 등록해야 열 수 있다. 명함 없이 isOpen true 를 보내면 409(COFFEE_CHAT_SETTING-409-02) 를 반환하고 " +
                "아무것도 바꾸지 않는다. 명함이 비공개면 409(COFFEE_CHAT_SETTING-409-03) 이다. " +
                "닫기(isOpen false)는 명함이 없거나 비공개여도 된다. " +
                "닫으면 새 탐색·신청 대상에서 빠지며, 이미 진행 중인 신청과 확정된 일정은 그대로 유지된다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "변경 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description = "isOpen 누락 또는 JSON boolean 이 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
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
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_SETTING-409-01 가능한 시간이 없어 열 수 없음 / " +
                        "COFFEE_CHAT_SETTING-409-02 명함을 등록하지 않아 열 수 없음 / " +
                        "COFFEE_CHAT_SETTING-409-03 명함이 비공개라 열 수 없음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun changeOpen(
        memberId: MemberId,
        request: CoffeeChatOpenUpdateRequest,
    ): CustomResponse<CoffeeChatSettingResponse>

    @Operation(
        summary = "본인 커피챗 가능한 시간 전체 교체",
        description =
            "요청 바디의 availableTimes 목록으로 현재 기수의 가능한 시간을 완전히 덮어쓴다. " +
                "현재 기수 활동 회원만 쓸 수 있다. 이전 기수에만 소속된 회원, 가입 승인 대기, 역할 미배정, " +
                "활동 정지·종료 회원은 403 또는 404(MEMBER-404-04) 를 받는다. " +
                "인증 가능한 회원으로 해석할 수 없는 토큰(탈퇴·삭제된 계정 등)은 인증 단계에서 401 이다. " +
                "계정 병합으로 다른 회원에 연결된 토큰은 그 회원으로 처리한다. " +
                "설정은 기수마다 따로이며 새 기수에서는 닫힘·빈 목록에서 시작한다. " +
                "활성 기수가 없으면 이전 기수의 설정으로 넘어가지 않고 404(COHORT-404-1) 를 반환한다. " +
                "시각은 KST 기준 HH:mm 이며 30분 단위만 받는다. 구간은 시작 시각을 포함하고 끝 시각을 포함하지 않으므로 " +
                "14:00 에 끝나는 줄과 14:00 에 시작하는 줄은 겹치지 않는다. " +
                "끝 시각에 한해 24:00 을 쓸 수 있다(23:30 ~ 24:00 가능). " +
                "24:00 에 시작하는 줄과 자정을 넘는 구간(예: 22:00 ~ 02:00)은 400 이다. " +
                "같은 요일에서 시간이 겹치는 줄이 있으면 400 을 반환한다. " +
                "isOpen 을 true 로 함께 보내면 가능한 시간 저장과 열기를 한 번에 처리한다. " +
                "빈 목록을 보내면 가능한 시간을 전부 지우고 커피챗도 함께 닫는다. " +
                "isOpen 을 생략하거나 null 로 보냈는데 열려 있던 커피챗이 이렇게 닫히면 응답의 autoClosed 가 true 다. " +
                "isOpen 을 false 로 함께 보내 닫았다면 autoClosed 는 false 다. " +
                "빈 목록과 isOpen true 를 함께 보내면 409(COFFEE_CHAT_SETTING-409-01) 를 반환하고 아무것도 저장하지 않는다. " +
                "가능한 시간 저장은 명함을 등록하지 않아도 할 수 있다. 다만 isOpen true 를 함께 보내려면 본인 명함이 있어야 하고, " +
                "없으면 409(COFFEE_CHAT_SETTING-409-02), 비공개면 409(COFFEE_CHAT_SETTING-409-03) 를 반환하며 " +
                "가능한 시간도 저장하지 않는다. " +
                "isOpen 을 생략하거나 false 로 보내는 요청과 빈 목록(자동 닫힘 포함)은 명함이 없거나 비공개여도 된다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "교체 성공", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "시각 형식 오류, 24:00 시작, 30분 단위 아님, 요일 없음·중복, 끝 시각이 시작 시각보다 늦지 않음, " +
                        "같은 요일 시간 겹침, 메모 255자 초과, isOpen 이 JSON boolean 이 아님",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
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
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_SETTING-409-01 가능한 시간 없이 열기를 요청함 / " +
                        "COFFEE_CHAT_SETTING-409-02 명함을 등록하지 않고 열기를 요청함(가능한 시간도 저장하지 않음) / " +
                        "COFFEE_CHAT_SETTING-409-03 명함이 비공개인데 열기를 요청함(가능한 시간도 저장하지 않음)",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun replaceAvailableTimes(
        memberId: MemberId,
        request: CoffeeChatAvailableTimesReplaceRequest,
    ): CustomResponse<CoffeeChatAvailableTimesReplaceResponse>
}
