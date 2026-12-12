package core.it.member

import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional

/**
 * 디퍼 프로필 카드 조회 기준이 실제 MySQL(jOOQ)에서 롤페 받는 사람과 같게 맞물리는지 검증한다.
 * 대상: ACTIVE·현재 기수 소속·현재 기수 역할 보유·활동 상태 ACTIVE·삭제 아님.
 * 탈퇴·삭제·비ACTIVE·이전 기수·역할 없음(타입 미배정), 활동 상태 정지(SUSPENDED)·종료(ENDED)·무활동(no-row, #783)은 null(=404).
 * QA·본인은 조회 가능하고, P-MULTI 는 현재 기수 팀으로 조회된다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [MemberProfileCardMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MemberProfileCardMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var profileCards: MemberProfileCardPersistencePort

    @Test
    @Transactional
    fun `현재 기수 활동 회원만 조회되고 팀·파트를 채우며 비대상은 null 이다`() {
        val current = cohorts.save(Cohort(value = "76019")).id!!.value
        val old = cohorts.save(Cohort(value = "76018")).id!!.value
        jdbc.update("insert into roles (role_id, name) values (7601, 'DEEPER'), (7602, 'ORGANIZER'), (7603, 'CORE')")

        // 대상: ACTIVE + 현재 기수 + DEEPER + 팀3 + SERVER
        member(1, status = "ACTIVE", part = "SERVER", email = "p1@example.com")
        joinCohort(1, current)
        role(1, roleId = 7601, cohortId = current)
        team(1, teamId = 7601, number = 3, cohortId = current)

        // 대상: 팀·파트 미배정 → null
        member(2, status = "ACTIVE", part = null, email = "p2@example.com")
        joinCohort(2, current)
        role(2, roleId = 7602, cohortId = current)

        member(3, status = "WITHDRAWN", part = "WEB", email = "p3@example.com") // 탈퇴
        joinCohort(3, current)
        role(3, roleId = 7601, cohortId = current)

        member(4, status = "ACTIVE", part = "WEB", email = "p4@example.com", deleted = true) // 삭제
        joinCohort(4, current)
        role(4, roleId = 7601, cohortId = current)

        member(5, status = "ACTIVE", part = "WEB", email = "qa5@dpm.test") // QA — 조회 허용
        joinCohort(5, current)
        role(5, roleId = 7601, cohortId = current)

        member(6, status = "ACTIVE", part = "WEB", email = "p6@example.com") // 이전 기수만
        joinCohort(6, old)
        role(6, roleId = 7601, cohortId = old)

        member(7, status = "PENDING", part = "WEB", email = "p7@example.com") // 승인 전
        joinCohort(7, current)

        member(8, status = "ACTIVE", part = "WEB", email = "p8@example.com") // 역할 없음(타입 미배정)
        joinCohort(8, current)

        // P-MULTI: 이전+현재 동시 소속, 양쪽 팀 → 현재 기수 팀(2)
        member(9, status = "ACTIVE", part = "WEB", email = "p9@example.com")
        joinCohort(9, old)
        joinCohort(9, current)
        role(9, roleId = 7601, cohortId = current)
        team(9, teamId = 7609, number = 5, cohortId = old)
        team(9, teamId = 7610, number = 2, cohortId = current)

        // 대상 후보(1·2·5·9)에 현재 기수 ACTIVE 활동 행을 심는다(#783). 없으면 공용 조건에서 빠진다.
        listOf(1L, 2L, 5L, 9L).forEach { activity(it, current, "ACTIVE") }

        member(10, status = "ACTIVE", part = "WEB", email = "p10@example.com") // 정지(SUSPENDED)
        joinCohort(10, current)
        role(10, roleId = 7601, cohortId = current)
        activity(10, current, "SUSPENDED")

        member(11, status = "ACTIVE", part = "WEB", email = "p11@example.com") // 종료(ENDED)
        joinCohort(11, current)
        role(11, roleId = 7601, cohortId = current)
        activity(11, current, "ENDED")

        member(12, status = "ACTIVE", part = "WEB", email = "p12@example.com") // 활동 행 없음(no-row)
        joinCohort(12, current)
        role(12, roleId = 7601, cohortId = current)

        // 대상 조회
        val one = profileCards.findCurrentCohortProfile(MemberId(1), CohortId(current))
        assertThat(one).isNotNull
        assertThat(one!!.name).isEqualTo("회원1")
        assertThat(one.teamNumber).isEqualTo(3)
        assertThat(one.part?.name).isEqualTo("SERVER")

        val two = profileCards.findCurrentCohortProfile(MemberId(2), CohortId(current))!!
        assertThat(two.teamNumber).isNull()
        assertThat(two.part).isNull()

        // QA·본인은 조회 가능
        assertThat(profileCards.findCurrentCohortProfile(MemberId(5), CohortId(current))).isNotNull

        // 비대상은 null
        assertThat(profileCards.findCurrentCohortProfile(MemberId(3), CohortId(current))).isNull() // 탈퇴
        assertThat(profileCards.findCurrentCohortProfile(MemberId(4), CohortId(current))).isNull() // 삭제
        assertThat(profileCards.findCurrentCohortProfile(MemberId(6), CohortId(current))).isNull() // 이전 기수
        assertThat(profileCards.findCurrentCohortProfile(MemberId(7), CohortId(current))).isNull() // PENDING
        assertThat(profileCards.findCurrentCohortProfile(MemberId(8), CohortId(current))).isNull() // 역할 없음
        assertThat(profileCards.findCurrentCohortProfile(MemberId(10), CohortId(current))).isNull() // 정지(SUSPENDED)
        assertThat(profileCards.findCurrentCohortProfile(MemberId(11), CohortId(current))).isNull() // 종료(ENDED)
        assertThat(profileCards.findCurrentCohortProfile(MemberId(12), CohortId(current))).isNull() // 활동 행 없음(no-row)
        assertThat(profileCards.findCurrentCohortProfile(MemberId(1), CohortId(old))).isNull() // 현재 기수 아님
        assertThat(profileCards.findCurrentCohortProfile(MemberId(9_999_999), CohortId(current))).isNull() // 존재하지 않는 회원

        // P-MULTI: 현재 기수 팀(2)만, 이전 기수(5) 안 섞임
        val multi = profileCards.findCurrentCohortProfile(MemberId(9), CohortId(current))!!
        assertThat(multi.teamNumber).isEqualTo(2)
    }

    private fun member(
        id: Long,
        status: String,
        part: String?,
        email: String,
        deleted: Boolean = false,
    ) {
        jdbc.update(
            "insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, ?, ?, now(6))",
            id,
            "회원$id",
            email,
            part,
            status,
        )
        if (deleted) jdbc.update("update members set deleted_at = now(6) where member_id = ?", id)
    }

    private fun joinCohort(
        memberId: Long,
        cohortId: Long,
    ) {
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, cohortId)
    }

    private fun role(
        memberId: Long,
        roleId: Long,
        cohortId: Long,
    ) {
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, ?, now(6))", memberId, roleId, cohortId)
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

    private fun activity(
        memberId: Long,
        cohortId: Long,
        status: String,
    ) {
        jdbc.update(
            "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, ?, ?, now(6), now(6))",
            memberId,
            cohortId,
            status,
        )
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
