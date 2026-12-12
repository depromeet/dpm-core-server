package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 내 롤링페이퍼 요약(홈 새 롤페 뱃지, 로그인 후 디퍼/비디퍼 홈 분기).
 */
@Schema(description = "내 롤링페이퍼 요약")
data class MyRollingPaperResponse(
    @field:Schema(description = "현재 기수 디퍼 여부(디퍼/비디퍼 홈 분기)")
    val isDeeper: Boolean,
    @field:Schema(description = "외부인(디프만 비회원) 여부. true 면 롤페 웹 탈퇴(DELETE /v1/rolling-papers/me) 가능, false(회원)면 탈퇴 버튼 숨김")
    val isExternal: Boolean,
    @field:Schema(description = "내 이름(초대장 카톡 공유 카드 제목 등 FE 사용)")
    val name: String,
    @field:Schema(description = "받은 롤페 수(현재 기수·삭제 제외)")
    val receivedCount: Int,
    @field:Schema(description = "보낸 롤페 수(현재 기수·삭제 제외)")
    val sentCount: Int,
    @field:Schema(description = "안 읽은 받은 롤페 수(홈 뱃지·받은 탭 새 표시)")
    val newCount: Int,
)
