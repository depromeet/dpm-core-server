package core.application.attendance.presentation.request

import core.domain.image.vo.ImageId
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "결석 사유서 제출 요청")
data class AbsenceReportCreateRequest(
    @Schema(
        description =
            "결석 사유. 정해진 선택지 문자열 중 하나(코딩 테스트·취업 활동, 회사 출장·워크숍, 가족 결혼, 가족 장례, 본인 상견례). " +
                "규정 도입 전 자유 입력 사유서는 원문을 그대로 보낼 때만 유지된다",
        example = "회사 출장·워크숍",
        maxLength = 50,
    )
    val contents: String,
    @ArraySchema(
        arraySchema =
            Schema(
                description = ABSENCE_REASON_IMAGE_IDS_DESCRIPTION,
                nullable = true,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
            ),
        schema = Schema(type = "integer", format = "int64", example = "12"),
    )
    val imageIds: List<Long?>? = null,
) {
    fun toImageIds(): List<ImageId>? = imageIds?.let(::toAbsenceReasonImageIds)
}
