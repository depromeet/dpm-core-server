package core.application.rollingPaper.presentation.response

import core.domain.member.enums.MemberPart
import io.swagger.v3.oas.annotations.media.Schema

/**
 * 롤링페이퍼 사람(보낸/받는) 표시 정보. 받은·보낸 목록과 디퍼 페이지가 공용으로 쓴다.
 * - 디퍼: 이름·memberId·기수·팀·파트 (보는 사람도 디퍼면 memberId 로 디퍼 프로필 페이지 이동 가능)
 * - 비디퍼 회원(PENDING·OB·정지·종료·MASTER)·외부인: 이름만, memberId=null, isDeeper=false
 * - 알 수 없음(탈퇴·삭제): name=null, unknown=true
 */
@Schema(description = "롤링페이퍼 사람 표시 정보(디퍼면 프로필 이동 가능, 비디퍼는 이름만, 탈퇴·삭제는 unknown)")
data class RollingPaperParticipantResponse(
    @field:Schema(description = "표시 이름. unknown(탈퇴·삭제·참여자 없음)이면 null")
    val name: String?,
    @field:Schema(description = "디퍼일 때만 값. 보는 사람도 디퍼면 이 값으로 디퍼 프로필 페이지로 이동할 수 있다(비디퍼·외부인은 접근 불가, 403)")
    val memberId: Long?,
    @field:Schema(description = "현재 기수 디퍼 여부")
    val isDeeper: Boolean,
    @field:Schema(description = "탈퇴·삭제·영구삭제로 알 수 없는 사용자")
    val unknown: Boolean,
    @field:Schema(description = "기수(디퍼만). 현재 활성 기수 번호")
    val cohort: Int?,
    @field:Schema(description = "팀 번호(디퍼만, 미배정이면 null)")
    val teamNumber: Int?,
    @field:Schema(description = "파트(디퍼만)", allowableValues = ["WEB", "SERVER", "DESIGN", "IOS", "ANDROID"])
    val part: MemberPart?,
) {
    companion object {
        fun unknown(): RollingPaperParticipantResponse =
            RollingPaperParticipantResponse(
                name = null,
                memberId = null,
                isDeeper = false,
                unknown = true,
                cohort = null,
                teamNumber = null,
                part = null,
            )
    }
}
