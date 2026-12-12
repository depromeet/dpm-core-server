package core.application.rollingPaper.presentation.request

import core.domain.rollingPaper.enums.RollingPaperReportReason
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "롤링페이퍼 신고 요청")
data class RollingPaperReportRequest(
    @field:Schema(
        description =
            "신고 사유. " +
                "ABUSE=욕설·비하 표현 / SEXUAL=성적인 내용 / SPAM=스팸·광고 / PRIVACY=개인정보 노출 / " +
                "ETC=기타(직접 입력, 최대 100자)",
        example = "ABUSE",
    )
    val reason: RollingPaperReportReason,
    @field:Schema(
        description = "직접 입력 사유. 사유가 ETC(기타)일 때만 필수(공백 불가, 최대 100자). 그 외에는 무시한다.",
        example = "욕설이 담겨 있어요",
    )
    val detail: String? = null,
)
