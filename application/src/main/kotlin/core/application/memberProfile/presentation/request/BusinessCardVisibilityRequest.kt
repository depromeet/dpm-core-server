package core.application.memberProfile.presentation.request

import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotNull

@Schema(description = "내 명함 공개 여부 변경 요청")
data class BusinessCardVisibilityRequest(
    // is 로 시작하는 Boolean 은 OpenAPI 스키마에서 public 으로 바뀌어 실제 요청과 어긋나므로 이름을 고정한다.
    @get:JsonProperty("isPublic")
    @field:NotNull(message = "isPublic 은 필수입니다")
    @field:Schema(description = "공개하려면 true, 비공개로 두려면 false", example = "true")
    val isPublic: Boolean?,
)
