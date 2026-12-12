package core.it.member

import core.application.attendance.application.service.AttendanceGraduationEvaluator
import core.application.member.application.service.MemberManagementQueryService
import core.application.member.application.service.role.CurrentCohortRoleResolver
import core.application.member.presentation.request.MemberManagementRequest
import core.application.member.presentation.request.MemberManagementRequest.ApprovalStatus
import core.domain.attendance.aggregate.Attendance
import core.domain.attendance.enums.AttendanceGraduationStatus
import core.domain.attendance.enums.AttendanceStatus
import core.domain.attendance.port.outbound.AttendancePersistencePort
import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.member.aggregate.Member
import core.domain.member.enums.LoginMethod
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.port.outbound.MemberPersistencePort
import core.domain.member.port.outbound.MemberRolePersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.port.inbound.SentSessionNotificationCommandUseCase
import core.domain.session.aggregate.Session
import core.domain.session.port.outbound.SessionPersistencePort
import core.domain.session.vo.AttendancePolicy
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.attendance.AttendanceMySqlIntegrationTestApplication
import core.persistence.member.repository.MemberRepository
import core.persistence.member.repository.cohort.MemberCohortRepository
import core.persistence.member.repository.role.MemberRoleRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.time.Instant

@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [AttendanceMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(core.application.member.application.service.MemberActivityService::class, core.persistence.member.repository.MemberActivityRepository::class, MemberRepository::class, MemberRoleRepository::class, MemberCohortRepository::class, CurrentCohortRoleResolver::class, MemberManagementQueryService::class, core.application.member.application.service.MemberManagementTargetQueryService::class, AttendanceGraduationEvaluator::class)
class MemberManagementMySqlIntegrationTest {
    // 출석 서비스가 운영진 출석 인증 차단에 쓰는 빈. 회원 시나리오에서는 호출하지 않는다.
    @MockitoBean lateinit var memberAccessService: core.application.member.application.service.access.MemberAccessService

    @MockitoBean lateinit var feedbackForms: core.application.sessionFeedback.application.service.SessionFeedbackFormCommandService

    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var members: MemberPersistencePort

    @Autowired lateinit var roles: MemberRolePersistencePort

    @Autowired lateinit var sessions: SessionPersistencePort

    @Autowired lateinit var attendances: AttendancePersistencePort

    @Autowired lateinit var service: MemberManagementQueryService

    @MockitoBean lateinit var memberQueryUseCase: MemberQueryUseCase

    @MockitoBean lateinit var notifications: SentSessionNotificationCommandUseCase

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `새 기수 활성화 시 운영진팀과 코어팀만 한 번 추가하고 기존 팀을 유지한다`() {
        val id = requireNotNull(cohorts.save(Cohort(value = "80901")).id)
        jdbc.update("insert into teams (number, cohort_id, created_at, updated_at) values (8, ?, 0, 0)", id.value)
        cohorts.activate(id)
        val teams = cohorts.findTeamsByCohortId(id)
        assertThat(teams.map { it.displayName }).containsExactly("8팀", "운영진팀", "코어팀")
        assertThat(teams.map { it.number }).containsExactly(8, 10001, 10002)
        cohorts.activate(id)
        assertThat(cohorts.findTeamsByCohortId(id)).isEqualTo(teams)
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `가입과 최신 재신청 요청순은 수정시각과 반려이력을 무시하고 페이지 전체에 적용된다`() {
        val cohort = cohorts.save(Cohort(value = "68101")).id!!
        jdbc.update("update cohorts set is_active = (cohort_id = ?)", cohort.value)
        val dates = mapOf(68101L to "2026-10-01 00:00:00", 68102L to "2026-10-24 00:00:00", 68103L to "2026-10-23 00:00:00", 68104L to "2026-10-23 00:00:00", 68105L to "2026-09-01 00:00:00", 68106L to "2026-10-02 00:00:00")
        dates.forEach { (id, createdAt) ->
            jdbc.update("insert into members (member_id, name, signup_email, part, status, created_at, updated_at) values (?, ?, ?, 'SERVER', 'PENDING', ?, '2026-10-30 00:00:00')", id, "정렬$id", "sort$id@example.com", createdAt)
        }
        jdbc.update("update members set profile_completed_at = created_at where member_id between 68101 and 68106")
        jdbc.update("insert into member_admission_events (member_id, event_type, created_at) values (68101, 'REAPPLIED', '2026-10-20 00:00:00'), (68101, 'REAPPLIED', '2026-10-25 00:00:00.123456'), (68106, 'REJECTED', '2026-10-29 00:00:00')")
        // 계정 생성 시각을 바꾸어도 최초 제출 시각으로 정렬한다.
        jdbc.update("update members set created_at='2026-10-29 00:00:00' where member_id=68105")
        jdbc.update("insert into members (member_id,name,signup_email,part,status,created_at) values (68107,'정렬미제출','unsubmitted@example.test','SERVER','PENDING',now(6))")
        val expected = listOf(68101L, 68102L, 68104L, 68103L, 68106L, 68105L)
        val request = MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING, search = "정렬")
        val result = service.getOverview(request)
        assertThat(result.members.map { it.memberId }).containsExactlyElementsOf(expected)
        assertThat(result.totalElements).isEqualTo(6)
        assertThat((1..3).flatMap { page -> service.getOverview(request.copy(page = page, size = 2)).members.map { it.memberId } })
            .containsExactlyElementsOf(expected)
        assertThat(members.findPendingRequestTimes(expected)[68101]).isEqualTo(Instant.parse("2026-10-25T00:00:00.123456Z"))
        assertThat(members.findPendingRequestTimes(emptyList())).isEmpty()

        // 같은 회원의 재신청이 여러 번이어도 목록 행은 늘지 않고, 가장 최근 요청만 순서에 사용한다.
        jdbc.update("insert into member_admission_events (member_id, event_type, created_at) values (68106, 'REAPPLIED', '2026-10-26 00:00:00')")
        assertThat(service.getOverview(request).members.map { it.memberId }).containsExactly(68106L, 68101L, 68102L, 68104L, 68103L, 68105L)
        jdbc.update("update members set name = '정렬가', updated_at = '2026-11-01 00:00:00' where member_id = 68105")
        assertThat(service.getOverview(request).members.last().memberId).isEqualTo(68105L)

        jdbc.update("update members set status = 'ACTIVE' where member_id = 68102")
        jdbc.update("update members set deleted_at = now(6) where member_id = 68103")
        assertThat(members.findPendingRequestTimes(listOf(68102, 68103, 999999))).isEmpty()
    }

    @Test
    fun `공통 출석 집계를 회원별로 연결하고 최신 유효 기록과 0건으로 수료를 판정한다`() {
        val old = cohorts.save(Cohort(value = "18")).id!!
        val current = cohorts.save(Cohort(value = "19")).id!!
        // 번호가 더 큰 준비 기수가 있어도 활성 기수를 조회해야 한다.
        cohorts.save(Cohort(value = "20"))
        jdbc.update("update cohorts set is_active = (cohort_id = ?)", current.value)
        val at = Instant.parse("2026-10-06T02:03:04Z")
        (1L..8L).forEach { id ->
            jdbc.update("insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, 'SERVER', 'ACTIVE', '2026-10-01 00:00:00')", id, "member$id", "member$id@example.com")
        }
        // JPA Instant 쓰기 -> jOOQ LocalDateTime 읽기에서 시각이 9시간 이동하지 않아야 한다.
        members.save(Member(id = MemberId(1), name = "member1", signupEmail = "member1@example.com", part = MemberPart.SERVER, status = MemberStatus.ACTIVE, createdAt = at.minusSeconds(10), updatedAt = at))
        jdbc.update("update members set status = 'PENDING', profile_completed_at = created_at where member_id in (3, 4)")
        jdbc.update("update members set deleted_at = '2026-10-02 00:00:00' where member_id = 5")
        jdbc.update("update members set status = 'WITHDRAWN' where member_id = 6")
        listOf(1L, 2L, 5L, 6L, 7L, 8L).forEach { joinCohort(it, current.value) }
        joinCohort(1, old.value)
        joinCohort(1, current.value) // 중복 소속 행은 인원 수를 늘리지 않는다.
        joinCohort(4, old.value) // 이전 기수만 있는 PENDING은 이번 관리 대상이 아니다.
        jdbc.update("insert into roles (role_id, name) values (1, 'DEEPER'), (2, 'CORE'), (3, 'ORGANIZER'), (4, 'MASTER')")
        addRole(1, 1, current.value)
        addRole(1, 3, old.value)
        addRole(2, 2, current.value)
        addRole(2, 4, null)
        addRole(3, 2, current.value) // 현재 기수 역할만 있고 소속이 없으면 총원에서 제외.
        addRole(7, 1, current.value)
        addRole(8, 3, current.value, deleted = true)
        team(1, 101, 1, old.value)
        team(1, 102, 2, current.value)
        team(1, 103, 3, current.value)
        team(2, 104, 4, current.value)
        val start = Instant.parse("2026-09-01T03:00:00Z")
        val first = sessions.save(Session(cohortId = current, date = start, week = 1, place = "test", eventName = "test", isOnline = true, attendancePolicy = AttendancePolicy(start, start.plusSeconds(600), start.plusSeconds(1200), "1234")))
        val deleted = sessions.save(Session(cohortId = current, date = start, week = 2, place = "test", eventName = "test", isOnline = false, deletedAt = start, attendancePolicy = AttendancePolicy(start, start.plusSeconds(600), start.plusSeconds(1200), "1234")))
        val oldSession = sessions.save(Session(cohortId = old, date = start, week = 1, place = "test", eventName = "test", isOnline = false, attendancePolicy = AttendancePolicy(start, start.plusSeconds(600), start.plusSeconds(1200), "1234")))
        attendances.save(Attendance(sessionId = first.id!!, memberId = MemberId(1), status = AttendanceStatus.ABSENT))
        attendances.save(Attendance(sessionId = first.id!!, memberId = MemberId(1), status = AttendanceStatus.PRESENT))
        attendances.save(Attendance(sessionId = first.id!!, memberId = MemberId(1), status = AttendanceStatus.ABSENT, deletedAt = start))
        attendances.save(Attendance(sessionId = deleted.id!!, memberId = MemberId(1), status = AttendanceStatus.ABSENT))
        attendances.save(Attendance(sessionId = oldSession.id!!, memberId = MemberId(1), status = AttendanceStatus.ABSENT))
        attendances.save(Attendance(sessionId = first.id!!, memberId = MemberId(7), status = AttendanceStatus.ABSENT))
        attendances.save(Attendance(sessionId = first.id!!, memberId = MemberId(8), status = AttendanceStatus.ABSENT, deletedAt = start))

        repeat(3) { index ->
            val extra = sessions.save(Session(cohortId = current, date = start.plusSeconds((index + 1) * 86400L), week = index + 3, place = "test", eventName = "offline", isOnline = false, attendancePolicy = AttendancePolicy(start, start.plusSeconds(600), start.plusSeconds(1200), "1234")))
            attendances.save(Attendance(sessionId = extra.id!!, memberId = MemberId(7), status = AttendanceStatus.ABSENT))
        }
        MemberActivityFixtures.seed(jdbc)
        val rows = members.findManagementMembers(current.value)
        assertThat(rows.map { it.memberId }).containsExactlyInAnyOrder(1L, 2L, 3L, 7L, 8L)
        assertThat(rows.map { it.loginMethod }).containsOnlyNulls()
        assertThat(rows.single { it.memberId == 1L }.teamNumber).isEqualTo(3)
        assertThat(rows.single { it.memberId == 1L }.updatedAt).isEqualTo(at)
        assertThat(rows.single { it.memberId == 3L }.cohortId).isNull()
        assertThat(roles.findActiveRoleAssignmentsByMemberIds(listOf(1, 2, 8))[8]).isNull()
        assertThat(roles.findActiveRoleAssignmentsByMemberIds(emptyList())).isEmpty()
        val response = service.getOverview(MemberManagementRequest(teamNumbers = listOf(3)))
        assertThat(response.cohortId).isEqualTo(current.value)
        assertThat(response.members.map { it.memberId }).containsExactly(1L)
        assertThat(response.totalElements).isEqualTo(1)
        assertThat(response.summary.totalMemberCount).isEqualTo(4)
        assertThat(response.summary.pendingCount).isEqualTo(1)
        assertThat(response.summary.graduationRiskCount).isEqualTo(1)
        assertThat(response.summary.missingInformationCount).isEqualTo(2)
        assertThat(response.members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.NORMAL)

        // 수료 판정은 현재 기수 DEEPER만 한다. 최신 유효 기록이 PRESENT인 1번은 NORMAL이고,
        // CORE인 2번과 역할이 삭제된 8번은 판정 대상이 아니라 NORMAL 필터에 나오지 않는다.
        val normal = service.getOverview(MemberManagementRequest(graduationStatuses = listOf(AttendanceGraduationStatus.NORMAL)))
        assertThat(normal.members.map { it.memberId }).containsExactly(1L)
        assertThat(normal.totalElements).isEqualTo(1)
        val risk = service.getOverview(MemberManagementRequest(graduationStatuses = listOf(AttendanceGraduationStatus.AT_RISK, AttendanceGraduationStatus.IMPOSSIBLE)))
        assertThat(risk.members.single().memberId).isEqualTo(7L)
        assertThat(risk.members.single().graduationStatus).isEqualTo(AttendanceGraduationStatus.IMPOSSIBLE)
        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(pending.members.single().memberId).isEqualTo(3L)
        assertThat(pending.members.single().graduationStatus).isNull()

        verifyManagementEmailsAndDuplicates(current.value)
    }

    private fun verifyManagementEmailsAndDuplicates(cohortId: Long) {
        // 기존 출석 fixture에 OAuth와 닉네임 조건을 추가해 같은 관리 대상에서 함께 확인한다.
        (9L..11L).forEach { id ->
            jdbc.update("insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, 'SERVER', 'ACTIVE', '2026-10-01 00:00:00')", id, "member$id", "member$id@example.com")
            joinCohort(id, cohortId)
        }
        listOf(1L, 2L, 3L).forEach { id ->
            jdbc.update("insert into member_credentials (member_id, email, password, created_at) values (?, ?, 'test-hash', now(6))", id, "member$id@example.com")
        }
        jdbc.update("update member_credentials set email='password3@example.com' where member_id=3")
        oauth(1001, 1, "KAKAO", "kakao1@example.com")
        oauth(1002, 1, "APPLE", "apple1@example.com") // 애플 연결이 나중에 생겨도 카카오 우선.
        oauth(1003, 2, "APPLE", "old-apple2@example.com")
        oauth(1004, 2, "APPLE", "  apple2@example.com  ")
        oauth(1005, 7, "APPLE", "apple7@example.com")
        oauth(1006, 7, "KAKAO", null)
        oauth(1007, 8, "KAKAO", "old-kakao8@example.com")
        oauth(1008, 8, "KAKAO", " \t ")
        oauth(1009, 8, "APPLE", "apple8@example.com")
        oauth(1010, 9, "APPLE", " \n ")
        oauth(1011, 10, "APPLE", null)
        oauth(1012, 11, "KAKAO", "old-kakao11@example.com")
        oauth(1013, 11, "KAKAO", "kakao11@example.com")
        jdbc.update("update members set name = '중복별명' where member_id = 1")
        jdbc.update("update members set name = '  중복별명  ' where member_id = 3")
        jdbc.update("update members set name = '이전별명' where member_id in (2, 4)")
        jdbc.update("update members set name = '삭제별명' where member_id in (5, 7)")
        jdbc.update("update members set name = '탈퇴별명' where member_id in (6, 8)")

        MemberActivityFixtures.seed(jdbc)
        val rows = members.findManagementMembers(cohortId)
        assertThat(rows.map { it.memberId }).containsExactlyInAnyOrder(1L, 2L, 3L, 7L, 8L, 9L, 10L, 11L)
        assertThat(rows.associate { it.memberId to it.email }).containsExactlyInAnyOrderEntriesOf(
            mapOf(1L to "kakao1@example.com", 2L to "apple2@example.com", 3L to "password3@example.com", 7L to null, 8L to null, 9L to null, 10L to null, 11L to "kakao11@example.com"),
        )
        assertThat(rows.associate { it.memberId to it.loginMethod }).containsExactlyInAnyOrderEntriesOf(
            mapOf(1L to LoginMethod.KAKAO, 2L to LoginMethod.APPLE, 3L to LoginMethod.EMAIL, 7L to LoginMethod.KAKAO, 8L to LoginMethod.KAKAO, 9L to LoginMethod.APPLE, 10L to LoginMethod.APPLE, 11L to LoginMethod.KAKAO),
        )
        rows.forEach { row ->
            assertThat(jdbc.queryForObject("select signup_email from members where member_id = ?", String::class.java, row.memberId)).isEqualTo("member${row.memberId}@example.com")
        }
        val response = service.getOverview(MemberManagementRequest())
        assertThat(response.members.single { it.memberId == 1L }.loginMethod).isEqualTo(LoginMethod.KAKAO)
        assertThat(response.totalElements).isEqualTo(7)
        assertThat(response.summary.totalMemberCount).isEqualTo(7)
        assertThat(response.members.filter { it.duplicateSuspected }.map { it.memberId }).containsExactly(1L)
        assertThat(response.members.single { it.memberId == 1L }.name).isEqualTo("중복별명")
        val pending = service.getOverview(MemberManagementRequest(approvalStatus = ApprovalStatus.PENDING))
        assertThat(pending.members.single().name).isEqualTo("  중복별명  ")
        assertThat(pending.members.single().duplicateSuspected).isTrue()
        assertThat(pending.members.single().loginMethod).isEqualTo(LoginMethod.EMAIL)
        assertThat(pending.members.single().email).isEqualTo("password3@example.com")
        assertThat(service.getOverview(MemberManagementRequest(search = " KAKAO1@EXAMPLE.COM ")).members.single().memberId).isEqualTo(1L)
        listOf("member1@example.com", "apple1@example.com", "old-kakao8@example.com", "apple7@example.com").forEach { hiddenEmail ->
            assertThat(service.getOverview(MemberManagementRequest(search = hiddenEmail)).members).isEmpty()
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `기존 멤버 목록과 출석 목록의 관리자 표시는 역할과 조회 기수를 따른다`() {
        val old = cohorts.save(Cohort(value = "63501")).id!!
        val current = cohorts.save(Cohort(value = "63502")).id!!
        val roleNames = listOf("CORE", "ORGANIZER", "MASTER", "DEEPER", "GUEST")
        val roleIds =
            roleNames.mapIndexed { index, role ->
                val existing = jdbc.queryForList("select role_id from roles where name = ?", Long::class.java, role)
                existing.firstOrNull() ?: (63500L + index).also { id ->
                    jdbc.update("insert into roles (role_id, name) values (?, ?)", id, role)
                }
            }
        val cases =
            listOf(
                // CORE
                Triple(roleIds[0], current.value, true),
                // ORGANIZER
                Triple(roleIds[1], current.value, true),
                // MASTER
                Triple(roleIds[2], null, true),
                // DEEPER
                Triple(roleIds[3], current.value, false),
                // GUEST
                Triple(roleIds[4], null, false),
                // 이전 기수 CORE
                Triple(roleIds[0], old.value, false),
                // 이전 기수 ORGANIZER
                Triple(roleIds[1], old.value, false),
                // 기수 없는 기존 역할
                Triple(roleIds[0], null, true),
                Triple(roleIds[1], null, true),
                // 삭제된 역할
                Triple(roleIds[0], current.value, false),
            )
        val expected =
            cases.mapIndexed { index, (roleId, cohortId, admin) ->
                val id = 63500L + index
                jdbc.update("insert into members (member_id, name, signup_email, part, status, created_at) values (?, '홍길동', ?, 'SERVER', 'ACTIVE', now(6))", id, "member$id@example.com")
                joinCohort(id, current.value)
                addRole(id, roleId, cohortId, deleted = index == 9)
                id to admin
            }.toMap()
        val overview = members.findAllOrderedByHighestCohortAndStatus(true, current.value)
        assertThat(overview.filter { it.memberId in expected }.associate { it.memberId to it.isAdmin }).isEqualTo(expected)
        // 운영진 출석 목록은 현재 기수 DEEPER만 보여준다. 단건 조회는 역할과 무관하게 관리자 표시를 유지한다.
        val attendance = attendances.findMemberAttendances(current.value, emptyList())
        assertThat(attendance.associate { it.id to it.isAdmin }).isEqualTo(mapOf(63503L to false))
        expected.forEach { (id, admin) ->
            assertThat(attendances.findDetailMemberAttendance(id, current.value)?.isAdmin).isEqualTo(admin)
        }
    }

    private fun oauth(
        id: Long,
        memberId: Long,
        provider: String,
        email: String?,
    ) {
        jdbc.update("insert into member_oauth (member_oauth_id, external_id, member_id, provider, email) values (?, ?, ?, ?, ?)", id, "member593-$id", memberId, provider, email)
    }

    private fun joinCohort(
        memberId: Long,
        cohortId: Long,
    ) {
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, cohortId)
    }

    private fun addRole(
        memberId: Long,
        roleId: Long,
        cohortId: Long?,
        deleted: Boolean = false,
    ) {
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at, deleted_at) values (?, ?, ?, now(6), ?)", memberId, roleId, cohortId, if (deleted) "2026-10-01 00:00:00" else null)
    }

    private fun team(
        memberId: Long,
        teamId: Long,
        number: Int,
        cohortId: Long,
    ) {
        jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (?, ?, ?, 0, 0)", teamId, number, cohortId)
        jdbc.update("insert into member_teams (member_id, team_id) values (?, ?)", memberId, teamId)
    }

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
