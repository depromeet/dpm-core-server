package core.application.coffeeChat.request.presentation.controller

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestCreateRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestCreateResponse
import core.application.common.exception.CustomResponse
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag

@Tag(name = "Coffee Chat Request Command", description = "커피챗 신청 API")
interface CoffeeChatRequestCommandApi {
    @Operation(
        summary = "커피챗 신청",
        description =
            "로그인한 회원이 다른 회원에게 커피챗을 신청한다. 이야기, 후보 일시 두 개, 장소, 오픈채팅 링크를 함께 보낸다. " +
                "새 신청은 PENDING 상태로 만들어지고 상대의 응답 기한은 신청 시각에서 7일 뒤다. " +
                "신청하면 상대와 신청자의 알림함에 알림이 한 건씩 생긴다. 상대에게는 OS 푸시도 함께 보낸다. " +
                "서버는 제출 시점에 신청 가능 여부를 다시 판정한다. 디퍼 명함 상세의 requestEligibility 와 같은 판정이다: " +
                "본인, 신청자의 명함 등록, 상대의 현재 기수 활동 자격과 명함 등록, 상대의 수신 열림, " +
                "같은 상대에게 보낸 대기 신청, 거절·만료 뒤 7일 재신청 제한, 보낸 대기 신청 3건 한도. " +
                "신청자와 상대 모두 명함을 등록해야 한다. 신청자 명함이 없으면 409(COFFEE_CHAT_REQUEST-409-15), " +
                "상대 명함이 없으면 상대가 열어 두었더라도 404(COFFEE_CHAT_REQUEST-404-01) 다. " +
                "후보 일시 중 하나라도 신청자나 상대의 확정된 커피챗과 시작 시각이 같으면 409(COFFEE_CHAT_REQUEST-409-16) 다. " +
                "어느 후보가 누구의 약속과 겹쳤는지는 구분해 주지 않는다. " +
                "requestEligibility 는 후보 일시를 모르므로 이 충돌을 반영하지 않는다(신청 가능이어도 409-16 이 날 수 있다). " +
                "대기·거절·철회·만료된 신청의 후보 일시와는 겹쳐도 된다. " +
                "새 신청은 실제 활성 기수에서만 만든다. 활성 기수가 없으면 이전 기수로 넘어가지 않고 404(COHORT-404-1) 를 반환한다. " +
                "대기 한도·중복·재신청 제한은 기수와 무관하게 내가 보낸 신청 전체로 따진다" +
                "(이전 기수에 보낸 신청도 응답 기한이 남았거나 거절·만료된 지 7일이 안 됐으면 포함). " +
                "응답 기한이 지난 대기 신청은 만료된 것으로 본다. " +
                "신청자가 철회한 신청은 대기 한도와 재신청 제한에 들어가지 않는다. " +
                "후보 일시는 현재보다 뒤여야 하고, KST 기준 30분 단위여야 하며, " +
                "상대가 그 KST 요일에 등록한 가능한 시간의 시작과 끝 사이에 있어야 한다" +
                "(24:00 에 끝나는 시간대라도 다음 날 00:00 은 다음 날 요일의 시간대로만 판단한다). " +
                "장소는 장소 검색 API 결과 한 건의 name, address, naverMapUrl 을 그대로 보내면 된다. " +
                "오픈채팅 링크는 일정이 확정된 뒤 두 당사자에게만 보이며 이 응답에는 들어가지 않는다. " +
                "requestKey(UUID)를 보내면 같은 키·같은 내용의 재전송은 새로 만들지 않고 처음 만든 신청을 200 으로 돌려준다. " +
                "이때 status 는 그 신청의 지금 상태, receiver 의 이름·파트는 지금의 프로필이고 " +
                "나머지는 처음 신청한 값이다. " +
                "재전송은 그 사이 명함·열림·활성 기수 조건이 달라졌어도 같은 신청을 돌려준다. " +
                "같은 키인데 내용이 다르면(상대가 다르거나 없는 회원인 경우 포함) 409 다. " +
                "요청 키가 달라도 대기 한도와 중복 제한은 그대로 적용된다.",
    )
    @ApiResponses(
        value = [
            ApiResponse(
                responseCode = "200",
                description = "같은 요청 키·같은 내용의 재전송. 새로 만들지 않고 기존 신청을 반환",
                useReturnTypeSchema = true,
            ),
            ApiResponse(responseCode = "201", description = "신청 생성", useReturnTypeSchema = true),
            ApiResponse(
                responseCode = "400",
                description =
                    "GLOBAL-400-01 필수값 누락·타입 오류, " +
                        "COFFEE_CHAT_REQUEST-400-01 이야기 0자·공백·300자 초과·저장할 수 없는 글자(짝 없는 서로게이트), " +
                        "COFFEE_CHAT_REQUEST-400-02 일시 형식 오류(오프셋 없음 포함), " +
                        "COFFEE_CHAT_REQUEST-400-03 30분 단위 아님, " +
                        "COFFEE_CHAT_REQUEST-400-04 두 일시가 같음, " +
                        "COFFEE_CHAT_REQUEST-400-05 현재보다 뒤가 아닌 일시, " +
                        "COFFEE_CHAT_REQUEST-400-06 장소 이름(1 ~ 100자)·주소(0 ~ 255자) 오류, " +
                        "COFFEE_CHAT_REQUEST-400-07 장소 링크가 http·https 주소가 아니거나 오픈채팅 주소임" +
                        "(포트를 적었다면 1 ~ 65535 여야 하며 host: 처럼 비어 있는 포트도 거절), " +
                        "COFFEE_CHAT_REQUEST-400-08 오픈채팅 링크 형식 오류, " +
                        "COFFEE_CHAT_REQUEST-400-09 요청 키가 UUID 가 아님, " +
                        "COFFEE_CHAT_REQUEST-400-10 본인에게 신청",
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
                description =
                    "MEMBER-404-04 신청자가 현재 기수 활동 회원이 아님, " +
                        "COFFEE_CHAT_REQUEST-404-01 상대가 현재 기수 활동 회원이 아니거나(없는 회원 포함) " +
                        "명함을 등록하지 않았거나 비공개로 둠, " +
                        "COHORT-404-1 활성 기수가 없음. " +
                        "같은 요청 키로 만든 신청이 이미 있으면 이 오류보다 200 또는 409-06 이 먼저다",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
            ApiResponse(
                responseCode = "409",
                description =
                    "COFFEE_CHAT_REQUEST-409-01 상대가 커피챗을 열어 두지 않음, " +
                        "COFFEE_CHAT_REQUEST-409-02 보낸 대기 신청이 이미 3건, " +
                        "COFFEE_CHAT_REQUEST-409-03 같은 상대에게 보낸 신청이 대기 중, " +
                        "COFFEE_CHAT_REQUEST-409-04 거절·만료 뒤 7일이 지나지 않음" +
                        "(재신청 가능 시각은 디퍼 명함 상세의 requestEligibility.reapplyAvailableAt), " +
                        "COFFEE_CHAT_REQUEST-409-05 상대의 가능한 시간 밖의 일시, " +
                        "COFFEE_CHAT_REQUEST-409-06 같은 요청 키로 다른 내용의 신청이 이미 있음" +
                        "(이번 요청의 상대가 없는 회원이어도 이 오류), " +
                        "COFFEE_CHAT_REQUEST-409-15 신청자가 명함을 등록하지 않음, " +
                        "COFFEE_CHAT_REQUEST-409-16 후보 일시에 신청자 또는 상대의 확정된 커피챗이 있음",
                content = [Content(schema = Schema(ref = "#/components/schemas/CustomResponseVoid"))],
            ),
        ],
    )
    fun create(
        memberId: MemberId,
        request: CoffeeChatRequestCreateRequest,
    ): CustomResponse<CoffeeChatRequestCreateResponse>
}
