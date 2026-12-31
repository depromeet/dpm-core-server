package core.application.coffeeChat.request.presentation.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive

@Schema(description = "커피챗 신청 요청")
data class CoffeeChatRequestCreateRequest(
    @field:NotNull(message = "receiverMemberId 는 필수입니다")
    @field:Positive(message = "receiverMemberId 는 1 이상이어야 합니다")
    @field:Schema(description = "신청을 받을 회원 ID", example = "42", requiredMode = Schema.RequiredMode.REQUIRED)
    val receiverMemberId: Long?,
    @field:NotNull(message = "story 는 필수입니다")
    @field:Schema(
        description =
            "상대에게 전할 이야기. 1 ~ 300자이며 공백만으로는 보낼 수 없다. " +
                "글자 수는 유니코드 코드포인트로 센다(이모지 한 개는 대개 한 글자). 앞뒤 공백을 다듬지 않고 그대로 저장한다. " +
                "짝이 없는 서로게이트가 있으면 400 이다",
        example = "서버 개발 커리어에 대해 이야기 나누고 싶어요.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val story: String?,
    @field:NotNull(message = "firstProposedAt 은 필수입니다")
    @field:Schema(
        description =
            "첫 번째 후보 일시(커피챗 시작 시각). UTC 오프셋을 포함한 ISO-8601 문자열이다(예: +09:00 또는 Z). " +
                "오프셋이 없는 값은 400 이다. 현재보다 뒤여야 하고 KST 기준 정각 또는 30분이어야 하며(초 이하 0), " +
                "상대가 그 KST 요일에 등록한 가능한 시간의 시작과 끝 사이에 있어야 한다",
        example = "2027-01-04T19:00:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val firstProposedAt: String?,
    @field:NotNull(message = "secondProposedAt 은 필수입니다")
    @field:Schema(
        description = "두 번째 후보 일시. 규칙은 firstProposedAt 과 같고 두 값은 서로 달라야 한다",
        example = "2027-01-04T20:00:00+09:00",
        type = "string",
        format = "date-time",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val secondProposedAt: String?,
    @field:Valid
    @field:NotNull(message = "place 는 필수입니다")
    @field:Schema(description = "만날 장소", requiredMode = Schema.RequiredMode.REQUIRED)
    val place: CoffeeChatRequestPlaceRequest?,
    @field:NotNull(message = "openChatUrl 은 필수입니다")
    @field:Schema(
        description =
            "카카오톡 오픈채팅 링크. https://open.kakao.com/ 으로 시작하는 주소만 받는다(255자 이하). " +
                "다른 호스트·하위 도메인·http·포트·사용자 정보(@)·대문자 호스트·공백이 있으면 400 이다. " +
                "일정이 확정된 뒤 두 당사자에게만 보이며, 이 API 의 응답에는 들어가지 않는다",
        example = "https://open.kakao.com/o/sAbCdEfg",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val openChatUrl: String?,
    @field:Schema(
        description =
            "같은 신청을 다시 보내도 한 건만 만들기 위한 요청 키(UUID). 생략할 수 있다. " +
                "같은 키와 같은 내용으로 다시 보내면 새로 만들지 않고 처음 만든 신청을 200 으로 돌려준다" +
                "(status 는 지금 상태, receiver 의 이름·파트는 지금의 프로필). " +
                "같은 키인데 내용이 다르면 409(COFFEE_CHAT_REQUEST-409-06) 다. 대소문자는 구분하지 않는다",
        example = "3f2a7c1e-9b4d-4e8a-a1c2-5d6e7f8091ab",
        nullable = true,
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val requestKey: String? = null,
)

@Schema(description = "만날 장소. 장소 검색 API 결과 한 건의 값을 그대로 보낸다")
data class CoffeeChatRequestPlaceRequest(
    @field:NotNull(message = "place.name 은 필수입니다")
    @field:Schema(description = "장소 이름. 1 ~ 100자", example = "커피빈 강남역점", requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String?,
    @field:NotNull(message = "place.address 는 필수입니다")
    @field:Schema(
        description = "장소 주소. 0 ~ 255자. 장소 검색 결과에 주소가 없으면 빈 문자열을 그대로 보낸다",
        example = "서울 강남구 강남대로 396",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val address: String?,
    @field:NotNull(message = "place.naverMapUrl 은 필수입니다")
    @field:Schema(
        description =
            "장소 링크. 장소 검색 결과의 naverMapUrl 을 그대로 보낸다. http 또는 https 주소이고 1000자 이하다. " +
                "호스트가 없거나, 사용자 정보(@)·공백·제어 문자가 있거나, 포트를 적었는데 1 ~ 65535 의 숫자가 아니거나, " +
                "호스트가 open.kakao.com 이면 400 이다. " +
                "한글 등 ASCII 가 아닌 문자는 받는다",
        example = "https://map.naver.com/p/search/%EC%BB%A4%ED%94%BC%EB%B9%88",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val naverMapUrl: String?,
)
