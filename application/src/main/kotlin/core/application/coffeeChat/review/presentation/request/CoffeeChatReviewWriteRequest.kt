package core.application.coffeeChat.review.presentation.request

import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

/**
 * 후기 작성·노쇼 접수 요청. 내용 규칙은 도메인
 * ([core.domain.coffeeChat.review.vo.CoffeeChatReviewContent])이 확인한다.
 * 로그에 만남 여부·키워드·한 줄 후기가 남지 않도록 [toString] 은 아무 값도 내보내지 않는다.
 */
@Schema(description = "커피챗 후기 작성·노쇼 접수 요청")
class CoffeeChatReviewWriteRequest(
    @field:NotNull(message = "type 은 필수입니다")
    @field:Schema(
        description = "MET: 약속대로 만났다, NO_SHOW: 상대가 오지 않았다(접수만 한다)",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val type: CoffeeChatReviewType?,
    @field:ArraySchema(
        arraySchema =
            Schema(
                description =
                    "상대에게 남기는 긍정 키워드. type 이 MET 이면 1개 이상 필수이고 같은 값을 두 번 보낼 수 없다. " +
                        "type 이 NO_SHOW 이면 보내지 않는다(null 또는 빈 배열). 하나라도 보내면 400 이다. " +
                        "NEW_PERSPECTIVE: 새로운 관점, WELL_PREPARED: 준비, COMFORTABLE: 편안함, " +
                        "CLEAR_EXPLANATION: 설명, INDUSTRY_INSIGHT: 현업 이야기",
                nullable = true,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
            ),
        schema = Schema(implementation = CoffeeChatReviewKeyword::class),
    )
    val keywords: List<CoffeeChatReviewKeyword?>? = null,
    @field:Schema(
        description =
            "한 줄 후기. type 이 MET 일 때만 선택으로 보낸다. 보낸다면 1 ~ 300자이고 공백만으로는 보낼 수 없다. " +
                "글자 수는 유니코드 코드포인트로 세고 앞뒤 공백을 다듬지 않고 그대로 저장한다. " +
                "남기지 않으려면 null 로 보내거나 필드를 뺀다(빈 문자열은 400). " +
                "type 이 NO_SHOW 일 때 이 값을 보내면(빈 문자열 포함) 400 이다",
        example = "포트폴리오 구성에 대한 이야기가 큰 도움이 됐어요.",
        nullable = true,
        requiredMode = Schema.RequiredMode.NOT_REQUIRED,
    )
    val comment: String? = null,
) {
    override fun toString(): String = "CoffeeChatReviewWriteRequest(***)"
}
