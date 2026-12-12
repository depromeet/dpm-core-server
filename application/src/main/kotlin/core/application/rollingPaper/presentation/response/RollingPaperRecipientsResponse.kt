package core.application.rollingPaper.presentation.response

import core.domain.member.enums.MemberPart
import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description =
        "롤링페이퍼를 보낼 수 있는 디퍼 목록. 본인·QA 계정 제외. " +
            "정렬: 팀 번호 오름차순 → 같은 팀 안에서 이름 가나다순(팀 미배정은 맨 뒤). 검색·팀/파트 다중 필터는 FE",
)
data class RollingPaperRecipientsResponse(
    @field:Schema(description = "로그인한 회원의 현재 기수 팀 번호. 팀이 없으면 null('내 팀만 보기' 필터용)")
    val myTeamNumber: Int?,
    val recipients: List<RollingPaperRecipientInfo>,
    @field:Schema(description = "현재 기수 팀 필터. 빈 팀 포함. number로 필터링하고 displayName으로 표시. 미배정은 별도 null 옵션")
    val teams: List<TeamOption>,
) {
    data class TeamOption(
        val number: Int,
        val displayName: String,
    )
}

data class RollingPaperRecipientInfo(
    val memberId: Long,
    @field:Schema(description = "실명")
    val name: String,
    @field:Schema(description = "팀 번호. 없으면 null(FE가 ‘미배정’으로 표시·필터)")
    val teamNumber: Int?,
    @field:Schema(
        description = "파트. 없으면 null(FE가 ‘미배정’)",
        allowableValues = ["WEB", "SERVER", "DESIGN", "IOS", "ANDROID"],
    )
    val part: MemberPart?,
    @field:Schema(description = "내가 이 사람에게 한 장이라도 쓴 적 있으면 true(삭제된 글 제외). FE가 ‘작성함’으로 표시")
    val alreadyWritten: Boolean,
)
