package core.application.rollingPaper.presentation.request

import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

@Schema(description = "롤페와 함께 초대장 보내기 — 만들기 요청")
data class RollingPaperGiftCreateRequest(
    @field:Schema(description = "보낸 사람이 입력한 받는 사람 이름(1~10자, 앞뒤 공백 제거 후 판정, 줄바꿈·공백만은 불가)")
    val recipientName: String,
    @field:Schema(description = "내용(최대 200자, 공백만은 불가)")
    val content: String,
    @field:Schema(description = "편지지")
    val stationery: RollingPaperStationery,
    @field:Schema(description = "공개 범위(PUBLIC=페이지를 볼 수 있는 누구나, PRIVATE=받는 사람과 보낸 사람만)")
    val visibility: RollingPaperVisibility,
    // VARCHAR(36) 에 맞춰 UUID 형식을 저장 전에 검증한다. 빈 값·형식 오류·초과 길이를 400 으로 거른다.
    @field:NotBlank(message = "requestKey 는 필수입니다")
    @field:Pattern(regexp = UUID_PATTERN, message = "requestKey 는 UUID 형식이어야 합니다")
    @field:Schema(description = "작성 화면마다 발급하는 UUID. 같은 값 재요청이면 같은 giftId·token 을 201 로 반환")
    val requestKey: String,
) {
    companion object {
        private const val UUID_PATTERN =
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
    }
}
