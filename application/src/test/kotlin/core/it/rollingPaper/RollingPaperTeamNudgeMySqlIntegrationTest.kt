package core.it.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperTeamNudgePersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 팀 격려(#773) 포트를 실제 MySQL 에서 검증한다.
 * - recordNudgeIfAbsent 의 INSERT IGNORE: UNIQUE(team_id) 로 처음 1회만 true, 재시도·동시 시도는 1건만 저장
 * - 집계 쿼리(팀원 목록·같은 팀원에게 쓴 첫 글 id·쓴 팀원 목록)가 실제 스키마(참여자→회원 조인, 다른 팀·숨김 제외)에서 맞는지
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperTeamNudgeMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperTeamNudgeMySqlIntegrationTest {
    @Autowired lateinit var teamNudges: RollingPaperTeamNudgePersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    private val cohort = CohortId(9001)

    @BeforeEach
    fun clean() {
        listOf(
            "rolling_paper_team_nudges", "rolling_papers", "rolling_paper_members",
            "member_teams", "teams", "member_roles", "member_cohort_activities", "member_cohorts", "members", "roles", "cohorts",
        ).forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (?, '91', true, 0, 0)", cohort.value)
        jdbc.update("insert into roles (role_id, name) values (9101, 'DEEPER')")
    }

    @Test
    fun `같은 팀을 두 번 기록하면 처음만 true 이고 한 행만 남는다`() {
        assertThat(teamNudges.recordNudgeIfAbsent(100, Instant.now())).isTrue()
        assertThat(teamNudges.recordNudgeIfAbsent(100, Instant.now())).isFalse()

        val count = jdbc.queryForObject("select count(*) from rolling_paper_team_nudges where team_id = 100", Int::class.java)!!
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun `같은 팀을 동시에 기록해도 한 행만 저장된다`() {
        val results = runConcurrently(2) { teamNudges.recordNudgeIfAbsent(200, Instant.now()) }

        assertThat(results.count { it.getOrNull() == true }).isEqualTo(1) // 정확히 하나만 성공
        val count = jdbc.queryForObject("select count(*) from rolling_paper_team_nudges where team_id = 200", Int::class.java)!!
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun `집계는 같은 팀원·숨김 아닌 글만 보고, 다른 팀에게 쓴 글은 제외한다`() {
        team(100, 1)
        team(200, 2)
        deeper(1, 100)
        deeper(2, 100)
        deeper(3, 100)
        deeper(4, 100)
        deeper(5, 200)
        participant(11, 1)
        participant(12, 2)
        participant(13, 3)
        participant(14, 4)
        participant(15, 5)

        paper(1001, sender = 11, receiver = 12) // 1 → 2 (같은 팀)
        paper(1002, sender = 11, receiver = 12) // 1 → 2 (같은 팀, 두 번째)
        paper(1003, sender = 13, receiver = 14) // 3 → 4 (같은 팀)
        paper(1004, sender = 11, receiver = 15) // 1 → 5 (다른 팀) → 제외
        paper(1005, sender = 12, receiver = 11, deleted = true) // 2 → 1 (숨김) → 제외

        val teamMembers = teamNudges.findTeamMemberIds(100, cohort)
        assertThat(teamMembers.map { it.value }).containsExactlyInAnyOrder(1, 2, 3, 4)

        // 1 이 같은 팀원에게 쓴 글 중 가장 작은 id = 1001 (1004 는 다른 팀이라 제외)
        assertThat(teamNudges.findMinWrittenIdWithinTeam(MemberId(1), teamMembers, cohort)).isEqualTo(1001)

        // 같은 팀원에게 쓴 팀원 = 1, 3 (2 는 숨김 글뿐이라 제외)
        assertThat(teamNudges.findTeamMembersWhoWroteWithinTeam(teamMembers, cohort).map { it.value })
            .containsExactlyInAnyOrder(1, 3)

        assertThat(teamNudges.findCurrentCohortTeamId(MemberId(1), cohort)).isEqualTo(100)
    }

    // --- 시딩 헬퍼 ---

    private fun team(
        teamId: Long,
        number: Int,
    ) = jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (?, ?, ?, 0, 0)", teamId, number, cohort.value)

    private fun deeper(
        memberId: Long,
        teamId: Long,
    ) {
        jdbc.update(
            "insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, 'SERVER', 'ACTIVE', now(6))",
            memberId,
            "회원$memberId",
            "m$memberId@example.com",
        )
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, cohort.value)
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, 9101, ?, now(6))", memberId, cohort.value)
        jdbc.update(
            "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, ?, 'ACTIVE', now(6), now(6))",
            memberId,
            cohort.value,
        )
        jdbc.update("insert into member_teams (member_id, team_id) values (?, ?)", memberId, teamId)
    }

    private fun participant(
        participantId: Long,
        memberId: Long,
    ) = jdbc.update(
        "insert into rolling_paper_members (rolling_paper_member_id, member_id, invite_slug, created_at) values (?, ?, ?, now(6))",
        participantId,
        memberId,
        "s$participantId".padEnd(16, '0'),
    )

    private fun paper(
        id: Long,
        sender: Long,
        receiver: Long,
        deleted: Boolean = false,
    ) = jdbc.update(
        "insert into rolling_papers (rolling_paper_id, sender_id, receiver_id, cohort_id, stationery, visibility, content, request_key, created_at, deleted_at) " +
            "values (?, ?, ?, ?, 'HOLLY', 'PUBLIC', '내용', ?, now(6), ?)",
        id,
        sender,
        receiver,
        cohort.value,
        "rk-$id",
        if (deleted) java.sql.Timestamp.from(Instant.now()) else null,
    )

    private fun <T> runConcurrently(
        count: Int,
        task: () -> T,
    ): List<Result<T>> {
        val ready = CountDownLatch(count)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(count)
        try {
            val futures =
                (0 until count).map {
                    pool.submit(
                        Callable {
                            ready.countDown()
                            start.await()
                            runCatching { task() }
                        },
                    )
                }
            ready.await()
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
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
