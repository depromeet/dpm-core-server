package core.application.rollingPaper.presentation.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 내 롤링페이퍼 요약(02 '내 롤링페이퍼 {n}', 홈 새 롤페 빨간 뱃지, 로그인 후 디퍼/비디퍼 홈 분기).
 */
@Schema(description = "내 롤링페이퍼 요약")
data class MyRollingPaperResponse(
    @field:Schema(description = "현재 기수 디퍼 여부(디퍼/비디퍼 홈 분기, 03 멤버 검색 노출 여부)")
    val isDeeper: Boolean,
    @field:Schema(description = "내 이름(초대장 카톡 공유 카드 제목 등 FE 사용)")
    val name: String,
    @field:Schema(description = "받은 롤페 수(현재 기수·숨김 제외). B3 '받은 롤페 {n}'")
    val receivedCount: Int,
    @field:Schema(description = "보낸 롤페 수(현재 기수·숨김 제외). B3 '보낸 롤페 {n}'")
    val sentCount: Int,
    @field:Schema(description = "안 읽은 받은 롤페 수(홈 빨간 뱃지, 받은 탭 새 표시). read_at IS NULL")
    val newCount: Int,
)
