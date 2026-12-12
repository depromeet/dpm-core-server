package core.it.rollingPaper

import core.domain.cohort.aggregate.Cohort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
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
 * '현재 기수 롤페 대상 회원' 기준이 실제 MySQL(jOOQ)에서 맞물리는지 검증한다.
 * 대상: 삭제되지 않은 ACTIVE 회원이면서 현재 기수 소속·역할·활동 상태 ACTIVE 이고 QA(@dpm.test)가 아닌 회원.
 * 탈퇴·소프트삭제·비ACTIVE·이전 기수·역할 없음·QA, 그리고 활동 상태 정지(SUSPENDED)·종료(ENDED)·무활동(no-row, #783)은
 * 목록·단건 검증 모두에서 빠진다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperRecipientMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperRecipientMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var recipients: RollingPaperRecipientPersistencePort

    @Test
    @Transactional
    fun `현재 기수 ACTIVE 소속 역할보유만 대상이고 탈퇴·삭제·비ACTIVE·이전기수·역할없음·QA 는 제외하며 팀·파트를 채운다`() {
        val current = cohorts.save(Cohort(value = "77019")).id!!.value
        val old = cohorts.save(Cohort(value = "77018")).id!!.value
        jdbc.update("insert into roles (role_id, name) values (7701, 'DEEPER'), (7702, 'ORGANIZER'), (7703, 'CORE')")

        // 대상: ACTIVE + 현재 기수 + DEEPER + 팀3 + SERVER
        member(1, status = "ACTIVE", part = "SERVER", email = "r1@example.com")
        joinCohort(1, current)
        role(1, roleId = 7701, cohortId = current)
        team(1, teamId = 7701, number = 3, cohortId = current)

        // 대상: ACTIVE + 현재 기수 + ORGANIZER(운영진 포함) + 팀/파트 없음 → null 로 내려간다
        member(2, status = "ACTIVE", part = null, email = "r2@example.com")
        joinCohort(2, current)
        role(2, roleId = 7702, cohortId = current)

        // 제외: 탈퇴
        member(3, status = "WITHDRAWN", part = "WEB", email = "r3@example.com")
        joinCohort(3, current)
        role(3, roleId = 7701, cohortId = current)

        // 제외: 소프트 삭제
        member(4, status = "ACTIVE", part = "WEB", email = "r4@example.com", deleted = true)
        joinCohort(4, current)
        role(4, roleId = 7701, cohortId = current)

        // 목록에서만 제외: QA(@dpm.test) — 자격(ACTIVE·소속·역할)은 있어 수신(isRecipient)은 가능
        member(5, status = "ACTIVE", part = "WEB", email = "qa5@dpm.test")
        joinCohort(5, current)
        role(5, roleId = 7701, cohortId = current)

        // 제외: 이전 기수만 소속
        member(6, status = "ACTIVE", part = "WEB", email = "r6@example.com")
        joinCohort(6, old)
        role(6, roleId = 7701, cohortId = old)

        // 제외: 승인 전(PENDING)
        member(7, status = "PENDING", part = "WEB", email = "r7@example.com")
        joinCohort(7, current)

        // 제외: 기수 소속은 있지만 현재 기수 역할 없음(타입 미배정) — read:member 가 없어 받은 롤페를 못 본다
        member(8, status = "ACTIVE", part = "WEB", email = "r8@example.com")
        joinCohort(8, current)

        // P-MULTI: 이전+현재 기수 동시 소속, 양쪽에 팀 배정 → 한 줄만, 팀은 현재 기수(2) 기준
        member(9, status = "ACTIVE", part = "WEB", email = "r9@example.com")
        joinCohort(9, old)
        joinCohort(9, current)
        role(9, roleId = 7701, cohortId = current)
        team(9, teamId = 7709, number = 5, cohortId = old) // 이전 기수 팀(섞이면 안 됨)
        team(9, teamId = 7710, number = 2, cohortId = current)

        // 대상 후보(1·2·5·9)에 현재 기수 ACTIVE 활동 행을 심는다(#783). 없으면 공용 조건에서 빠진다.
        listOf(1L, 2L, 5L, 9L).forEach { activity(it, current, "ACTIVE") }

        // 제외(#783): 정지 — 소속·역할·ACTIVE 는 1번과 같고 활동 상태만 SUSPENDED
        member(10, status = "ACTIVE", part = "WEB", email = "r10@example.com")
        joinCohort(10, current)
        role(10, roleId = 7701, cohortId = current)
        activity(10, current, "SUSPENDED")

        // 제외(#783): 종료(ENDED)
        member(11, status = "ACTIVE", part = "WEB", email = "r11@example.com")
        joinCohort(11, current)
        role(11, roleId = 7701, cohortId = current)
        activity(11, current, "ENDED")

        // 제외(#783): 활동 행 없음(no-row) — Resolver 가 ACTIVE 아니면 제외하는 것과 동일
        member(12, status = "ACTIVE", part = "WEB", email = "r12@example.com")
        joinCohort(12, current)
        role(12, roleId = 7701, cohortId = current)

        // 목록: QA(5)는 숨김, 미배정(8)은 제외, 정지·종료·무활동(10·11·12)도 제외 → 1, 2, 9
        val rows = recipients.findRecipients(CohortId(current))
        assertThat(rows.map { it.memberId }).containsExactlyInAnyOrder(1L, 2L, 9L)
        val one = rows.single { it.memberId == 1L }
        assertThat(one.teamNumber).isEqualTo(3)
        assertThat(one.part?.name).isEqualTo("SERVER")
        val two = rows.single { it.memberId == 2L }
        assertThat(two.teamNumber).isNull()
        assertThat(two.part).isNull()
        // P-MULTI: 두 기수 소속이어도 한 줄만, 팀 번호는 현재 기수(2)이고 이전 기수(5)가 섞이지 않는다
        assertThat(rows.count { it.memberId == 9L }).isEqualTo(1)
        assertThat(rows.single { it.memberId == 9L }.teamNumber).isEqualTo(2)

        // 단건 자격(작성 시 수신자)은 ACTIVE·현재 기수 소속·역할 보유를 본다. QA 는 자격 있음(목록에서만 숨김).
        assertThat(recipients.isRecipient(MemberId(1), CohortId(current))).isTrue()
        assertThat(recipients.isRecipient(MemberId(5), CohortId(current))).isTrue() // QA 도 수신 자격 있음
        assertThat(recipients.isRecipient(MemberId(3), CohortId(current))).isFalse() // 탈퇴
        assertThat(recipients.isRecipient(MemberId(4), CohortId(current))).isFalse() // 삭제
        assertThat(recipients.isRecipient(MemberId(6), CohortId(current))).isFalse() // 이전 기수
        assertThat(recipients.isRecipient(MemberId(7), CohortId(current))).isFalse() // PENDING
        assertThat(recipients.isRecipient(MemberId(8), CohortId(current))).isFalse() // 역할 없음(타입 미배정)
        assertThat(recipients.isRecipient(MemberId(10), CohortId(current))).isFalse() // 정지(SUSPENDED)
        assertThat(recipients.isRecipient(MemberId(11), CohortId(current))).isFalse() // 종료(ENDED)
        assertThat(recipients.isRecipient(MemberId(12), CohortId(current))).isFalse() // 활동 행 없음(no-row)
        assertThat(recipients.isRecipient(MemberId(1), CohortId(old))).isFalse() // 현재 기수 아님

        // myTeamNumber 조회 (P-MULTI 는 현재 기수 팀만, 이전 기수 5 가 섞이지 않는다)
        assertThat(recipients.findTeamNumber(MemberId(1), CohortId(current))).isEqualTo(3)
        assertThat(recipients.findTeamNumber(MemberId(2), CohortId(current))).isNull()
        assertThat(recipients.findTeamNumber(MemberId(9), CohortId(current))).isEqualTo(2)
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
