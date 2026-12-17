package core.application.member.application.service

import core.application.attendance.application.service.AttendanceGraduationEvaluator
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.cohort.application.service.CohortQueryService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.member.presentation.request.MemberManagementRequest
import core.application.member.presentation.request.MemberManagementRequest.ActivityStatus
import core.application.member.presentation.request.MemberManagementRequest.ApprovalStatus
import core.application.member.presentation.request.MemberManagementRequest.MemberType
import core.domain.attendance.enums.AttendanceGraduationStatus
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.attendance.port.outbound.query.AttendanceSummaryQueryModel
import core.domain.attendance.port.outbound.query.MemberAttendanceQueryModel
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberCohortPersistencePort
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.port.outbound.query.MemberManagementQueryModel
import core.domain.member.vo.MemberRoleAssignment
import core.domain.team.vo.TeamNumber
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Instant

class MemberManagementQueryServiceTest {
    private val members = mock(MemberPersistencePort::class.java)
    private val roles = mock(MemberRolePersistencePort::class.java)
    private val attendance = mock(AttendancePersistencePort::class.java)
    private val cohorts = mock(CohortQueryUseCase::class.java)
    private val activities = mock(core.domain.member.port.outbound.MemberActivityPersistencePort::class.java)
    private val resolver = CurrentCohortRoleResolver(mock(CohortQueryService::class.java), mock(MemberCohortPersistencePort::class.java), roles, activities)
    private val cohortPort = mock(CohortPersistencePort::class.java)
    private val memberCohorts = mock(MemberCohortPersistencePort::class.java)
    private val service =
        MemberManagementQueryService(
            MemberManagementTargetQueryService(members, roles, attendance, resolver, AttendanceGraduationEvaluator(), activities),
            cohorts,
            cohortPort,
            members,
            memberCohorts,
        )
    private val updatedAt = Instant.parse("2026-10-06T02:00:00Z")
    private val source =
        listOf(
            member(1, "가", MemberPart.WEB),
            member(2, "나", MemberPart.SERVER),
            member(3, "다", MemberPart.WEB),
            member(4, "라", MemberPart.SERVER),
            member(5, "마", null, team = 0, status = MemberStatus.INACTIVE),
            member(6, "바", null, team = 0, status = MemberStatus.PENDING, cohortId = null),
            member(7, "사", MemberPart.WEB, status = MemberStatus.PENDING),
        )

    @BeforeEach
    fun setup() {
        `when`(activities.findAll(source.map { it.memberId }, 19)).thenReturn(
            source.filter { it.status != MemberStatus.PENDING }.associate {
                it.memberId to
                    core.domain.member.port.outbound.MemberCohortActivity(
                        it.memberId, 19,
                        if (it.status == MemberStatus.INACTIVE) core.domain.member.enums.MemberActivityStatus.ENDED else core.domain.member.enums.MemberActivityStatus.ACTIVE,
                    )
            },
        )

        `when`(cohorts.getActiveCohortId()).thenReturn(CohortId(19))
        `when`(members.findManagementMembers(19)).thenReturn(source)
        `when`(members.findPendingRequestTimes(listOf(6, 7))).thenReturn(mapOf(6L to updatedAt, 7L to updatedAt.minusSeconds(1)))
        `when`(roles.findActiveRoleAssignmentsByMemberIds(source.map { it.memberId })).thenReturn(
            mapOf(
                1L to listOf(role("DEEPER"), role("ORGANIZER", 18)),
                2L to listOf(role("DEEPER")),
                3L to listOf(role("MASTER", null), role("CORE")),
                4L to listOf(role("ORGANIZER")),
                5L to listOf(role("MASTER", null)),
                // 소속 없는 회원은 역할만 있어도 현재 기수 인원에 포함하지 않는다.
                6L to listOf(role("DEEPER")),
                7L to listOf(role("GUEST", null)),
            ),
        )
        `when`(attendance.findMemberAttendances(19, emptyList())).thenReturn(
            listOf(attendanceRow(1, 3), attendanceRow(2, 5), attendanceRow(3), attendanceRow(4), attendanceRow(5), attendanceRow(7)),
        )
    }

    @Test
    fun `정보 미입력 카드는 디퍼의 파트와 팀 누락을 한 번씩 세고 운영진과 코어를 제외한다`() {
        val rows =
            listOf(
                member(1, "가", MemberPart.WEB, team = 0),
                member(2, "나", null),
                member(3, "다", null, team = 0),
                member(4, "라", null, team = 0),
                member(5, "마", null, team = 0),
                member(6, "바", null, team = 0, status = MemberStatus.PENDING),
                member(7, "사", MemberPart.SERVER),
            )
        `when`(members.findManagementMembers(19)).thenReturn(rows)
        `when`(roles.findActiveRoleAssignmentsByMemberIds(rows.map { it.memberId })).thenReturn(
            mapOf(
                1L to listOf(role("DEEPER"), role("ORGANIZER", 18)),
                2L to listOf(role("DEEPER")),
                3L to listOf(role("CORE")),
                4L to listOf(role("ORGANIZER")),
                5L to listOf(role("DEEPER")),
                7L to listOf(role("DEEPER")),
            ),
        )

        val result = service.getOverview(MemberManagementRequest(missingInformationOnly = true))

        assertThat(result.members.map { it.memberId }).containsExactly(1L, 2L, 5L)
        assertThat(result.summary.missingInformationCount).isEqualTo(result.totalElements)
    }

    @Test
    fun `파트와 팀이 있어도 타입 미배정이면 카드에 포함하고 디퍼 총원에서는 제외한다`() {
        `when`(members.findManagementMembers(19)).thenReturn(listOf(member(5, "마", MemberPart.WEB)))
        val request = MemberManagementRequest(missingInformationOnly = true, memberTypes = listOf(MemberType.DEEPER, MemberType.UNASSIGNED))

        val result = service.getOverview(request)

        assertThat(result.members.single().memberType).isEqualTo("UNASSIGNED")
        assertThat(result.summary.deeperCount).isZero()
        assertThat(result.summary.missingInformationCount).isEqualTo(1)
        assertThat(result.totalElements).isEqualTo(1)

        `when`(roles.findActiveRoleAssignmentsByMemberIds(listOf(5L))).thenReturn(mapOf(5L to listOf(role("DEEPER"))))
        val assigned = service.getOverview(request)
        assertThat(assigned.summary.deeperCount).isEqualTo(1)
        assertThat(assigned.summary.missingInformationCount).isZero()
        assertThat(assigned.members).isEmpty()
    }

    @Test
    fun `총원은 타입 미배정 승인 회원을 포함하고 대기자는 제외하며 검색에 영향받지 않는다`() {
        val response = service.getOverview(MemberManagementRequest(search = "가", parts = listOf("WEB")))
        assertThat(response.totalElements).isEqualTo(1)
        assertThat(response.members.map { it.memberId }).containsExactly(1L)
        assertThat(response.summary.totalMemberCount).isEqualTo(5)
        assertThat(response.summary.deeperCount).isEqualTo(2)
        assertThat(response.summary.coreCount).isEqualTo(1)
        assertThat(response.summary.organizerCount).isEqualTo(1)
        assertThat(response.summary.pendingCount).isEqualTo(2)
        assertThat(response.summary.missingInformationCount).isEqualTo(1)
        assertThat(response.summary.graduationRiskCount).isEqualTo(2)
        assertThat(response.lastUpdatedAt).isEqualTo(updatedAt)
        assertThat(response.members.single().duplicateSuspected).isFalse()
    }

    @Test
    fun `현재 페이지 멤버에게만 소속 기수 전체를 기수 번호 오름차순으로 붙인다`() {
        `when`(memberCohorts.findCohortIdsByMemberIds(listOf(1L, 2L))).thenReturn(mapOf(1L to listOf(19L, 4L, 18L), 2L to listOf(19L)))
        `when`(cohortPort.findAll()).thenReturn(
            listOf(
                core.domain.cohort.aggregate.Cohort(id = CohortId(4), value = "9"),
                core.domain.cohort.aggregate.Cohort(id = CohortId(18), value = "18"),
                core.domain.cohort.aggregate.Cohort(id = CohortId(19), value = "19", isActive = true),
            ),
        )

        val response = service.getOverview(MemberManagementRequest(size = 2))

        assertThat(response.members.map { it.memberId }).containsExactly(1L, 2L)
        assertThat(response.members[0].participatedCohorts.map { it.cohortNumber }).containsExactly("9", "18", "19")
        assertThat(response.members[0].participatedCohorts.map { it.cohortId }).containsExactly(4L, 18L, 19L)
        assertThat(response.members[1].participatedCohorts.map { it.cohortNumber }).containsExactly("19")
        verify(memberCohorts).findCohortIdsByMemberIds(listOf(1L, 2L))
    }

    @Test
    fun `소속 기수는 0번 특수 기수와 없는 기수를 빼고 중복을 합치며 숫자가 아닌 값은 마지막에 둔다`() {
        `when`(memberCohorts.findCohortIdsByMemberIds(listOf(1L))).thenReturn(mapOf(1L to listOf(19L, 0L, 99L, 19L, 30L, 18L)))
        `when`(cohortPort.findAll()).thenReturn(
            listOf(
                core.domain.cohort.aggregate.Cohort(id = CohortId(0), value = "0"),
                core.domain.cohort.aggregate.Cohort(id = CohortId(18), value = " 18 "),
                core.domain.cohort.aggregate.Cohort(id = CohortId(19), value = "19", isActive = true),
                core.domain.cohort.aggregate.Cohort(id = CohortId(30), value = "특별"),
            ),
        )

        val member = service.getOverview(MemberManagementRequest(size = 1)).members.single()

        assertThat(member.participatedCohorts.map { it.cohortId }).containsExactly(18L, 19L, 30L)
    }

    @Test
    fun `빈 페이지는 소속 기수를 조회하지 않는다`() {
        val response = service.getOverview(MemberManagementRequest(page = 99))

        assertThat(response.members).isEmpty()
        verifyNoInteractions(memberCohorts)
    }

    @Test
    fun `dpm_test 계정은 목록과 요약에서 제외한다`() {
        val withQa =
            source +
                member(8, "테스트", MemberPart.WEB).copy(
                    email = "kakao8@example.com",
                    signupEmail = "qa8@dpm.test",
                ) +
                member(9, "대기QA", MemberPart.WEB, status = MemberStatus.PENDING).copy(
                    email = "pending-kakao@example.com",
                    signupEmail = "pending@DPM.TEST",
                )
        val visible = withQa.filterNot { it.signupEmail?.endsWith("@dpm.test", ignoreCase = true) == true }
        `when`(members.findManagementMembers(19)).thenReturn(withQa)
        `when`(roles.findActiveRoleAssignmentsByMemberIds(visible.map { it.memberId })).thenReturn(
            mapOf(
                1L to listOf(role("DEEPER"), role("ORGANIZER", 18)),
                2L to listOf(role("DEEPER")),
                3L to listOf(role("MASTER", null), role("CORE")),
                4L to listOf(role("ORGANIZER")),
                5L to listOf(role("MASTER", null)),
                6L to listOf(role("DEEPER")),
                7L to listOf(role("GUEST", null)),
            ),
        )
        `when`(activities.findAll(visible.map { it.memberId }, 19)).thenReturn(
            visible.filter { it.status != MemberStatus.PENDING }.associate {
                it.memberId to
                    core.domain.member.port.outbound.MemberCohortActivity(
                        it.memberId,
                        19,
                        if (it.status == MemberStatus.INACTIVE) {
                            core.domain.member.enums.MemberActivityStatus.ENDED
                        } else {
                            core.domain.member.enums.MemberActivityStatus.ACTIVE
                        },
                    )
            },
        )
        `when`(attendance.findMemberAttendances(19, emptyList())).thenReturn(
            listOf(attendanceRow(1, 3), attendanceRow(2, 5), attendanceRow(3), attendanceRow(4), attendanceRow(5), attendanceRow(7)),
        )

        val approved = service.getOverview(MemberManagementRequest())
        assertThat(approved.members.map { it.memberId }).doesNotContain(8L, 9L)
        assertThat(approved.summary.totalMemberCount).isEqualTo(5)
        assertThat(approved.summary.deeperCount).isEqualTo(2)
        assertThat(approved.summary.pendingCount).isEqualTo(2)

        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(pending.members.map { it.memberId }).containsExactly(6L, 7L)
        assertThat(pending.summary.pendingCount).isEqualTo(2)
    }

    @Test
    fun `위험 판정과 필터 후 페이지를 나누고 위험과 불가를 구분한다`() {
        val request = MemberManagementRequest(graduationStatuses = listOf(AttendanceGraduationStatus.AT_RISK, AttendanceGraduationStatus.IMPOSSIBLE), page = 2, size = 1)
        val response = service.getOverview(request)
        assertThat(response.totalElements).isEqualTo(2)
        assertThat(response.members.single().memberId).isEqualTo(2)
        assertThat(response.members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.IMPOSSIBLE)
        assertThat(service.getOverview(request.copy(page = 1)).members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.AT_RISK)
        assertThat(service.getOverview(request.copy(page = Int.MAX_VALUE)).members).isEmpty()
    }

    @Test
    fun `수료 필터에 빈 값이 섞여도 미평가 회원은 결과에 포함하지 않는다`() {
        // Spring MVC가 NORMAL, 을 바인딩한 결과와 동일한 입력이다.
        @Suppress("UNCHECKED_CAST")
        val statuses = listOf(AttendanceGraduationStatus.NORMAL, null) as List<AttendanceGraduationStatus>
        val response = service.getOverview(MemberManagementRequest(graduationStatuses = statuses))
        assertThat(response.totalElements).isEqualTo(3)
        assertThat(response.members.map { it.memberId }).containsExactly(3L, 4L, 5L)
        assertThat(response.members.map { it.graduationStatus }).containsOnly(AttendanceGraduationStatus.NORMAL)
        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING, graduationStatuses = statuses))
        assertThat(pending.totalElements).isZero()
        assertThat(pending.members).isEmpty()
    }

    @Test
    fun `무소속 대기자는 미승인 목록에만 나오고 수료는 미평가다`() {
        val response = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(response.members.map { it.memberId }).containsExactly(6L, 7L)
        assertThat(response.members.first().cohortId).isNull()
        assertThat(response.members.first().memberType).isEqualTo("UNASSIGNED")
        assertThat(response.members.map { it.graduationStatus }).containsOnlyNulls()
        assertThat(response.members.map { it.missingInformation }).containsOnly(false)
    }

    @Test
    fun `미배정과 활동 정지 필터를 조합하고 기본 조회는 모든 멤버 타입을 포함한다`() {
        assertThat(service.getOverview(MemberManagementRequest()).members.map { it.memberId }).containsExactly(1L, 2L, 3L, 4L, 5L)
        val result = service.getOverview(MemberManagementRequest(missingInformationOnly = true, parts = listOf("UNASSIGNED"), teamNumbers = listOf(0), activityStatuses = listOf(ActivityStatus.INACTIVE)))
        assertThat(result.members.single().memberId).isEqualTo(5)
        assertThat(result.members.single().memberType).isEqualTo("UNASSIGNED")
        assertThat(result.members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.NORMAL)
    }

    @Test
    fun `멤버 타입은 선택한 값끼리 OR로 거르고 생략하거나 비우면 전체를 조회한다`() {
        fun ids(request: MemberManagementRequest) = service.getOverview(request).members.map { it.memberId }

        assertThat(ids(MemberManagementRequest(memberTypes = listOf(MemberType.ORGANIZER)))).containsExactly(4L)
        assertThat(ids(MemberManagementRequest(memberTypes = listOf(MemberType.ORGANIZER, MemberType.CORE)))).containsExactly(3L, 4L)
        assertThat(ids(MemberManagementRequest(memberTypes = listOf(MemberType.UNASSIGNED)))).containsExactly(5L)
        assertThat(ids(MemberManagementRequest(memberTypes = listOf(MemberType.DEEPER, MemberType.UNASSIGNED)))).containsExactly(1L, 2L, 5L)
        // 네 타입을 모두 고르는 것과 생략·빈 리스트는 같은 범위다.
        assertThat(ids(MemberManagementRequest(memberTypes = MemberType.entries)))
            .isEqualTo(ids(MemberManagementRequest()))
            .containsExactly(1L, 2L, 3L, 4L, 5L)
        assertThat(ids(MemberManagementRequest(memberTypes = emptyList()))).isEqualTo(ids(MemberManagementRequest()))
    }

    @Test
    fun `멤버 타입 필터를 적용한 뒤 페이지를 나누고 요약은 필터와 무관하다`() {
        val request = MemberManagementRequest(memberTypes = listOf(MemberType.DEEPER, MemberType.CORE), page = 2, size = 1)
        val response = service.getOverview(request)
        assertThat(response.totalElements).isEqualTo(3)
        assertThat(response.members.single().memberId).isEqualTo(2L)
        assertThat(response.summary).isEqualTo(service.getOverview(MemberManagementRequest()).summary)
        assertThat(service.getOverview(request.copy(page = 3)).members.single().memberId).isEqualTo(3L)
        assertThat(service.getOverview(request.copy(page = 4)).members).isEmpty()
    }

    @Test
    fun `미승인 탭에서 네 타입을 모두 고르면 운영진 코어 포함 조회와 같은 범위다`() {
        val all = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING, memberTypes = MemberType.entries))
        val unfiltered = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(all.members.map { it.memberId }).containsExactlyElementsOf(unfiltered.members.map { it.memberId }).isNotEmpty()
        assertThat(all.totalElements).isEqualTo(unfiltered.totalElements)
    }

    @Test
    fun `파트와 팀은 각 그룹에서 OR로 그룹 사이는 AND로 적용한 뒤 페이지를 나눈다`() {
        val candidates =
            source.map {
                when (it.memberId) {
                    2L -> it.copy(part = MemberPart.DESIGN, teamNumber = 2)
                    3L -> it.copy(part = MemberPart.SERVER)
                    4L -> it.copy(part = MemberPart.DESIGN, teamNumber = 3)
                    else -> it
                }
            }
        `when`(members.findManagementMembers(19)).thenReturn(candidates)
        val request = MemberManagementRequest(parts = listOf("WEB", "DESIGN"), teamNumbers = listOf(1, 2), page = 2, size = 1)
        val response = service.getOverview(request)
        assertThat(response.totalElements).isEqualTo(2)
        assertThat(response.members.single().memberId).isEqualTo(2L)
        assertThat(response.summary.totalMemberCount).isEqualTo(5)
        assertThat(response.summary.graduationRiskCount).isEqualTo(2)
        assertThat(service.getOverview(request.copy(page = 1)).members.single().memberId).isEqualTo(1L)
        assertThat(service.getOverview(request.copy(page = Int.MAX_VALUE)).members).isEmpty()
        val unassigned = service.getOverview(MemberManagementRequest(parts = listOf("WEB", "UNASSIGNED"), teamNumbers = listOf(0, 1)))
        assertThat(unassigned.members.map { it.memberId }).containsExactly(1L, 5L)
    }

    @Test
    fun `활동 상태를 구분하고 위험 카드는 종료 회원을 제외한다`() {
        `when`(attendance.findMemberAttendances(19, emptyList())).thenReturn(
            listOf(attendanceRow(1, 3), attendanceRow(2, 5), attendanceRow(3), attendanceRow(4), attendanceRow(5, 5), attendanceRow(7, 5)),
        )
        val request = MemberManagementRequest()
        val normal = service.getOverview(request.copy(activityStatuses = listOf(ActivityStatus.NORMAL)))
        assertThat(normal.members.map { it.memberId }).containsExactly(3L, 4L)
        val risk = service.getOverview(request.copy(activityStatuses = listOf(ActivityStatus.AT_RISK)))
        assertThat(risk.members.map { it.memberId }).containsExactly(1L, 2L)
        val inactive = service.getOverview(request.copy(activityStatuses = listOf(ActivityStatus.INACTIVE)))
        assertThat(inactive.members.single().memberId).isEqualTo(5L)
        assertThat(inactive.members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.IMPOSSIBLE)
        val combined = service.getOverview(request.copy(activityStatuses = listOf(ActivityStatus.NORMAL, ActivityStatus.INACTIVE)))
        assertThat(combined.members.map { it.memberId }).containsExactly(3L, 4L, 5L)
        val card = service.getOverview(request.copy(graduationStatuses = listOf(AttendanceGraduationStatus.AT_RISK, AttendanceGraduationStatus.IMPOSSIBLE)))
        assertThat(card.members.map { it.memberId }).containsExactly(1L, 2L)
        assertThat(card.summary.graduationRiskCount).isEqualTo(card.totalElements)
        val intersection = service.getOverview(request.copy(activityStatuses = listOf(ActivityStatus.AT_RISK), graduationStatuses = listOf(AttendanceGraduationStatus.IMPOSSIBLE)))
        assertThat(intersection.members.single().memberId).isEqualTo(2L)
    }

    @Test
    fun `선택하지 않은 빈 필터는 전체를 유지하고 대기자는 활동 상태 선택에 포함하지 않는다`() {
        assertThat(service.getOverview(MemberManagementRequest(parts = emptyList(), teamNumbers = emptyList(), activityStatuses = emptyList())))
            .isEqualTo(service.getOverview(MemberManagementRequest()))
        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING, activityStatuses = ActivityStatus.entries))
        assertThat(pending.members).isEmpty()
        assertThat(pending.summary.pendingCount).isEqualTo(2)
    }

    @Test
    fun `닉네임과 표시 이메일을 검색하며 이메일이 없는 회원도 조회한다`() {
        `when`(members.findManagementMembers(19)).thenReturn(source.map { if (it.memberId == 5L) it.copy(email = null) else it })
        assertThat(service.getOverview(MemberManagementRequest(search = "  USER1@EXAMPLE.COM ")).members.single().memberId).isEqualTo(1)
        assertThat(service.getOverview(MemberManagementRequest(search = "마")).members.single().email).isNull()
        val empty = service.getOverview(MemberManagementRequest(search = "없는이름"))
        assertThat(empty.totalElements).isZero()
        assertThat(empty.members).isEmpty()
        assertThat(empty.summary.totalMemberCount).isEqualTo(5)
    }

    @Test
    fun `앞뒤 공백을 제외한 닉네임과 실제 파트가 모두 같아야 중복 의심이다`() {
        val candidates =
            listOf(
                member(1, "닉네임", MemberPart.WEB),
                member(2, "  닉네임  ", MemberPart.WEB),
                member(3, "닉네임", MemberPart.SERVER),
                member(4, "다른닉", MemberPart.WEB).copy(email = "user1@example.com"),
                member(5, "Nick", MemberPart.SERVER),
                member(6, "nick", MemberPart.SERVER),
                member(7, "미배정", null),
                member(8, "미배정", null),
                member(9, " ", MemberPart.WEB),
                member(10, "", MemberPart.WEB),
            )
        `when`(members.findManagementMembers(19)).thenReturn(candidates)
        val result = service.getOverview(MemberManagementRequest()).members.associateBy { it.memberId }
        assertThat(result.filterValues { it.duplicateSuspected }.keys).containsExactlyInAnyOrder(1L, 2L)
        assertThat(result.getValue(2).name).isEqualTo("  닉네임  ")
        assertThat(result.filterKeys { it !in setOf(1L, 2L) }.values.map { it.duplicateSuspected }).containsOnly(false)
    }

    @Test
    fun `비교 상대가 다른 탭 검색 팀 필터 페이지나 운영진 제외로 숨겨져도 중복 배지를 유지한다`() {
        val candidates =
            listOf(
                member(1, "닉네임", MemberPart.WEB, team = 1),
                member(2, "닉네임", MemberPart.WEB, team = 2),
                member(3, "코어별명", MemberPart.SERVER),
                member(6, "닉네임", MemberPart.WEB, status = MemberStatus.PENDING, cohortId = null),
                member(7, "코어별명", MemberPart.SERVER, status = MemberStatus.PENDING),
            )
        `when`(members.findManagementMembers(19)).thenReturn(candidates)
        `when`(roles.findActiveRoleAssignmentsByMemberIds(candidates.map { it.memberId })).thenReturn(mapOf(3L to listOf(role("CORE"))))
        val filtered = service.getOverview(MemberManagementRequest(search = "user1@example.com", parts = listOf("WEB"), teamNumbers = listOf(1)))
        assertThat(filtered.members.single().memberId).isEqualTo(1L)
        assertThat(filtered.members.single().duplicateSuspected).isTrue()
        val page = service.getOverview(MemberManagementRequest(page = 2, size = 1))
        assertThat(page.members.single().memberId).isEqualTo(2L)
        assertThat(page.members.single().duplicateSuspected).isTrue()
        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(pending.members.map { it.memberId }).containsExactly(6L, 7L)
        assertThat(pending.members.map { it.duplicateSuspected }).containsOnly(true)
    }

    @Test
    fun `미승인 요청시각 내림차순과 ID 동률 순서로 정렬한 뒤 페이지를 나눈다`() {
        val candidates =
            listOf(
                member(11, "가", MemberPart.WEB, status = MemberStatus.PENDING),
                member(12, "나", MemberPart.WEB, status = MemberStatus.PENDING),
                member(13, "다", MemberPart.SERVER, status = MemberStatus.PENDING),
                member(14, "라", MemberPart.WEB, status = MemberStatus.PENDING),
                member(15, "마", MemberPart.WEB, status = MemberStatus.PENDING),
            )
        `when`(members.findManagementMembers(19)).thenReturn(candidates)
        `when`(members.findPendingRequestTimes(candidates.map { it.memberId })).thenReturn(
            mapOf(11L to updatedAt, 12L to updatedAt.plusSeconds(1), 13L to updatedAt.plusSeconds(2)),
        )
        val request = MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING)
        assertThat(service.getOverview(request).members.map { it.memberId }).containsExactly(13L, 12L, 11L, 15L, 14L)
        val page = service.getOverview(request.copy(parts = listOf("WEB"), page = 2, size = 2))
        assertThat(page.totalElements).isEqualTo(4)
        assertThat(page.members.map { it.memberId }).containsExactly(15L, 14L)
        assertThat(page.summary.pendingCount).isEqualTo(5)

        // 이름/파트 수정으로 updatedAt이 바뀌어도 요청시각은 바뀌지 않는다.
        `when`(members.findManagementMembers(19)).thenReturn(candidates.map { it.copy(updatedAt = updatedAt.plusSeconds(it.memberId)) })
        assertThat(service.getOverview(request).members.map { it.memberId }).containsExactly(13L, 12L, 11L, 15L, 14L)
    }

    @Test
    fun `같은 요청시각은 큰 ID를 먼저 보여주며 승인 목록 이름순은 유지한다`() {
        val pending = listOf(member(11, "나", MemberPart.WEB, status = MemberStatus.PENDING), member(12, "가", MemberPart.WEB, status = MemberStatus.PENDING))
        `when`(members.findManagementMembers(19)).thenReturn(pending)
        `when`(members.findPendingRequestTimes(listOf(11, 12))).thenReturn(mapOf(11L to updatedAt, 12L to updatedAt))
        assertThat(service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING)).members.map { it.memberId }).containsExactly(12L, 11L)
        `when`(members.findManagementMembers(19)).thenReturn(pending.map { it.copy(status = MemberStatus.ACTIVE) } + member(10, "가", MemberPart.WEB))
        assertThat(service.getOverview(MemberManagementRequest()).members.map { it.memberId }).containsExactly(10L, 12L, 11L)
    }

    @Test
    fun `회원별 조회 없이 회원수에 무관하게 각 port를 한번만 부른다`() {
        service.getOverview(MemberManagementRequest())
        verify(cohorts).getActiveCohortId()
        verify(members).findManagementMembers(19)
        verify(roles).findActiveRoleAssignmentsByMemberIds(source.map { it.memberId })
        verify(attendance).findMemberAttendances(19, emptyList())
        verify(cohortPort).findAll()
        verify(memberCohorts).findCohortIdsByMemberIds(org.mockito.ArgumentMatchers.anyList())
        verifyNoMoreInteractions(cohorts, members, roles, attendance, cohortPort, memberCohorts)
    }

    @Test
    fun `과거 기수를 지정하면 그 기수의 소속 팀 역할 활동 상태와 요약으로 조회한다`() {
        stubPastCohort()

        val response = service.getOverview(MemberManagementRequest(cohortId = 18))

        assertThat(response.cohortId).isEqualTo(18)
        // 19기 역할은 18기 조회에서 유효하지 않고, 18기 운영진 역할만 운영진으로 보인다.
        assertThat(response.members.associate { it.memberId to it.memberType })
            .containsExactlyInAnyOrderEntriesOf(mapOf(1L to "ORGANIZER", 2L to "UNASSIGNED", 3L to "UNASSIGNED", 4L to "UNASSIGNED", 5L to "UNASSIGNED"))
        assertThat(response.members.map { it.activityStatus }).containsOnly(core.domain.member.enums.MemberActivityStatus.ENDED)
        assertThat(response.summary.totalMemberCount).isEqualTo(5)
        assertThat(response.summary.organizerCount).isEqualTo(1)
        assertThat(response.summary.deeperCount).isZero()
        assertThat(service.getOverview(MemberManagementRequest(cohortId = 18, memberTypes = listOf(MemberType.ORGANIZER))).members.map { it.memberId })
            .containsExactly(1L)
        // 승인 회원은 조회 기수, 가입 대기자는 활성 기수 기준으로 조회한다.
        verify(members, org.mockito.Mockito.atLeastOnce()).findManagementMembers(18, 19)
    }

    @Test
    fun `과거 기수 수료 상태는 판정하지 않고 COMPLETED로 두어 위험 필터와 요약이 0건이다`() {
        stubPastCohort()
        // 출석 집계는 그 기수 DEEPER만 돌려준다. 1번은 18기 운영진이라 행이 없다.
        // 2번은 18기 결석 5회라 판정했다면 수료 불가가 되는 회원이다.
        `when`(attendance.findMemberAttendances(18, emptyList())).thenReturn(
            listOf(attendanceRow(2, 5), attendanceRow(3), attendanceRow(4), attendanceRow(5)),
        )

        val response = service.getOverview(MemberManagementRequest(cohortId = 18))

        assertThat(response.members.associate { it.memberId to it.graduationStatus }).containsExactlyInAnyOrderEntriesOf(
            mapOf(1L to null, 2L to AttendanceGraduationStatus.COMPLETED, 3L to AttendanceGraduationStatus.COMPLETED, 4L to AttendanceGraduationStatus.COMPLETED, 5L to AttendanceGraduationStatus.COMPLETED),
        )
        assertThat(response.summary.graduationRiskCount).isZero()
        listOf(AttendanceGraduationStatus.NORMAL, AttendanceGraduationStatus.AT_RISK, AttendanceGraduationStatus.IMPOSSIBLE).forEach { status ->
            assertThat(service.getOverview(MemberManagementRequest(cohortId = 18, graduationStatuses = listOf(status))).totalElements)
                .isZero()
        }
        assertThat(service.getOverview(MemberManagementRequest(cohortId = 18, graduationStatuses = listOf(AttendanceGraduationStatus.COMPLETED))).totalElements)
            .isEqualTo(4)
        // 활성 기수는 기존처럼 출석으로 판정한다.
        assertThat(service.getOverview(MemberManagementRequest()).members.map { it.graduationStatus })
            .doesNotContain(AttendanceGraduationStatus.COMPLETED)
    }

    @Test
    fun `가입 대기 탭은 활성 기수 기준이라 과거 기수를 지정해도 같은 목록과 수다`() {
        stubPastCohort()
        val current = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        val past = service.getOverview(MemberManagementRequest(cohortId = 18, approvalStatus = ApprovalStatus.PENDING))
        assertThat(past.members.map { it.memberId }).isEqualTo(current.members.map { it.memberId }).containsExactly(6L, 7L)
        assertThat(past.summary.pendingCount).isEqualTo(current.summary.pendingCount)
    }

    @Test
    fun `없는 기수를 지정하면 404 예외로 거절하고 회원을 조회하지 않는다`() {
        assertThrows<CohortNotFoundException> { service.getOverview(MemberManagementRequest(cohortId = 999)) }
        verifyNoInteractions(members, roles, attendance)
    }

    @Test
    fun `미승인 요청시각은 목록 대상 ID를 한 번에 조회한다`() {
        service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        verify(members).findManagementMembers(19)
        verify(members).findPendingRequestTimes(listOf(6, 7))
        verifyNoMoreInteractions(members)
    }

    private fun member(
        id: Long,
        name: String,
        part: MemberPart?,
        team: Int = 1,
        status: MemberStatus = MemberStatus.ACTIVE,
        cohortId: Long? = 19,
    ) = MemberManagementQueryModel(
        id,
        name,
        "user$id@example.com",
        part,
        status,
        cohortId,
        team,
        updatedAt,
        signupEmail = "user$id@example.com",
    )

    /** 18기를 과거 기수로 조회할 때의 저장소 결과. 활성 기수 대기자는 18기 소속이 아니라 cohortId가 비어 있다. */
    private fun stubPastCohort() {
        val past = source.map { if (it.status != MemberStatus.PENDING) it.copy(cohortId = 18) else it.copy(cohortId = null) }
        `when`(cohortPort.findById(CohortId(18))).thenReturn(Cohort(id = CohortId(18), value = "18"))
        `when`(members.findManagementMembers(18, 19)).thenReturn(past)
        `when`(activities.findAll(past.map { it.memberId }, 18)).thenReturn(
            past.filter { it.status != MemberStatus.PENDING }.associate {
                it.memberId to core.domain.member.port.outbound.MemberCohortActivity(it.memberId, 18, core.domain.member.enums.MemberActivityStatus.ENDED)
            },
        )
    }

    private fun role(
        name: String,
        cohortId: Long? = 19,
    ) = MemberRoleAssignment(name, cohortId?.let(::CohortId))

    private fun attendanceRow(
        id: Long,
        absent: Int = 0,
    ): MemberAttendanceQueryModel {
        val member = source.single { it.memberId == id }
        return MemberAttendanceQueryModel(id, member.name, TeamNumber(member.teamNumber), false, member.part?.name, AttendanceSummaryQueryModel(20, 0, 0, 0, absent, 0))
    }
}
