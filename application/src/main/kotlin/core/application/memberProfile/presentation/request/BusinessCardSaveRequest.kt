package core.application.memberProfile.presentation.request

import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(
    description =
        "내 명함 저장 요청. 요청 바디로 명함 내용을 완전히 덮어쓴다. " +
            "소속 구분·소속명·소개는 보내지 않으면 비워진다. interests 는 필수라 생략하면 400 이고, 관심사를 비우려면 빈 배열([])을 보낸다. " +
            "이름·파트·기수·팀은 회원 활동 정보에서 가져오므로 요청에 넣어도 반영되지 않는다.",
)
data class BusinessCardSaveRequest(
    @field:Schema(
        description = "소속 구분(EMPLOYED: 재직, ENROLLED: 재학). 없으면 null. 소속명 없이 구분만 보내도 된다",
        nullable = true,
        example = "EMPLOYED",
    )
    val affiliationType: BusinessCardAffiliationType? = null,
    @field:Schema(
        description =
            "소속명(회사명 또는 학교명). 없으면 null. 앞뒤 공백은 제거하고 공백만 있으면 없는 것으로 저장한다. " +
                "소속 구분 없이 소속명만 보내도 된다",
        nullable = true,
        example = "디프만",
    )
    val affiliationName: String? = null,
    @field:Schema(
        description = "소개. 최대 300자. 없으면 null. 앞뒤 공백은 제거하고 공백만 있으면 없는 것으로 저장한다",
        nullable = true,
        example = "서버 개발을 좋아하는 19기 디퍼입니다.",
    )
    val introduction: String? = null,
    @field:NotNull(message = "interests 는 필수입니다")
    @field:ArraySchema(
        arraySchema = Schema(description = "관심사 목록(필수). 보낸 순서대로 저장하고 기존 목록은 전부 교체한다. 빈 배열이면 모두 삭제. 공백·중복 금지"),
        schema = Schema(type = "string", example = "사이드 프로젝트"),
    )
    val interests: List<String?>?,
)
