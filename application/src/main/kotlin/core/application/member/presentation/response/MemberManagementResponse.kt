package core.application.member.presentation.response

import core.domain.attendance.enums.AttendanceGraduationStatus
import core.domain.member.enums.LoginMethod
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.enums.MemberStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

data class MemberManagementResponse(
    val cohortId: Long,
    @field:Schema(description = "검색·필터와 무관한 조회 기수 현황")
    val summary: Summary,
    @field:Schema(description = "검색·필터 적용 후 목록 전체 수")
    val totalElements: Int,
    val page: Int,
    val size: Int,
    @field:Schema(description = "회원 기본정보 변경/생성 시각 중 최댓값. 팀·역할·OAuth만 바뀐 시각과 삭제는 포함하지 않음", nullable = true)
    val lastUpdatedAt: Instant?,
    val members: List<MemberSummary>,
) {
    @Schema(name = "MemberManagementTotals")
    data class Summary(
        @field:Schema(description = "제목 옆 조회 기수 승인 회원 수. 타입 미배정 포함, 가입 대기자 제외")
        val totalMemberCount: Int,
        val deeperCount: Int,
        val organizerCount: Int,
        val coreCount: Int,
        @field:Schema(description = "활성 기수 소속 또는 기수 없는 가입 대기자. 조회 기수와 무관")
        val pendingCount: Int,
        @field:Schema(description = "승인 멤버 중 타입 미배정자와 파트 또는 팀이 미배정인 디퍼의 합계")
        val missingInformationCount: Int,
        @field:Schema(description = "조회 기수 활동 ACTIVE 멤버 중 AT_RISK와 IMPOSSIBLE의 합계. 과거 기수는 0")
        val graduationRiskCount: Int,
    )

    @Schema(name = "MemberManagementSummary")
    data class MemberSummary(
        val memberId: Long,
        val cohortId: Long?,
        @field:Schema(description = "닉네임")
        val name: String,
        @field:Schema(
            description =
                "미승인·승인 목록 모두 대표 로그인 수단에 대응하는 이메일 하나를 표시합니다. 카카오 → 애플 → 이메일 로그인 순. " +
                    "선택된 소셜 연결의 이메일이 없으면 null이며 다른 수단의 이메일로 대체하지 않습니다. " +
                    "같은 제공자는 가장 큰 연결 ID 기준. 로그인 연결이 전혀 없으면 기존 가입 이메일 표시",
            nullable = true,
        )
        val email: String?,
        @field:Schema(description = "WEB/SERVER/DESIGN/IOS/ANDROID/UNASSIGNED")
        val part: String,
        @field:Schema(
            description = "배정된 타입 DEEPER/ORGANIZER/CORE/UNASSIGNED. 활동 정지 시에도 배정은 유지하며 실제 권한과 다름. MASTER는 표시하지 않음",
        )
        val memberType: String,
        @field:Schema(description = "팀 번호. 미배정은 0")
        val teamNumber: Int,
        val status: MemberStatus,
        @field:Schema(description = "승인된 타입 미배정자이거나 승인된 디퍼의 파트 또는 팀이 미배정이면 true")
        val missingInformation: Boolean,
        @field:Schema(
            description =
                "출석 집계 대상(DEEPER) 승인 회원만 표시. 활성 기수는 출석 기록이 없어도 0건으로 판정(NORMAL), " +
                    "과거 기수는 COMPLETED. 그 밖의 타입·미승인·기수 미소속은 null",
            nullable = true,
        )
        val graduationStatus: AttendanceGraduationStatus?,
        @field:Schema(description = "관리 대상 중 앞뒤 공백을 제외한 닉네임과 실제 파트가 같은 다른 회원 존재 여부. 대소문자 구분, 빈 닉네임·미배정 파트 제외")
        val duplicateSuspected: Boolean,
        @field:Schema(description = "저장된 기본정보 변경/생성 시각", nullable = true)
        val updatedAt: Instant?,
        @field:Schema(description = "대표 로그인 수단. 카카오 → 애플 → 이메일 계정 순. 최근 로그인 수단이 아니며, 연결 정보가 없으면 null", nullable = true)
        val loginMethod: LoginMethod? = null,
        @field:Schema(
            description = "해당 기수 활동 상태. ACTIVE/SUSPENDED/ENDED. 미승인 또는 활동 정보가 없으면 null. status는 기존 호환용 가입 상태",
            nullable = true,
        )
        val activityStatus: MemberActivityStatus? = null,
        @field:Schema(
            description =
                "소속된 기수 전체(행 펼침용). 기수 번호 오름차순이며 조회 기수와 무관하게 모든 소속을 포함합니다. " +
                    "가입 대기자는 신청한 현재 기수가 포함될 수 있습니다",
        )
        val participatedCohorts: List<ParticipatedCohort> = emptyList(),
    ) {
        @Schema(name = "MemberManagementParticipatedCohort")
        data class ParticipatedCohort(
            @field:Schema(description = "기수 ID. GET /v1/cohorts의 cohortId")
            val cohortId: Long,
            @field:Schema(description = "기수 번호. 예: 19")
            val cohortNumber: String,
        )
    }
}
