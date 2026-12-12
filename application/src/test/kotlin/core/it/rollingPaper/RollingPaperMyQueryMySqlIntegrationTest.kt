package core.it.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.vo.RollingPaperMemberId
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

/**
 * 내 롤링페이퍼 조회(#768) 포트가 실제 MySQL 에서 맞물리는지 검증한다.
 * 목록 필터·정렬, count·newCount, 한 장 읽음(멱등), 디퍼 판정+팀(팀 미배정 디퍼 포함), 묶음 조회.
 * (조립 결과·canReply·unknown·PRIVATE 노출은 단위 테스트 Assembler/QueryService 가 커버한다.)
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMyQueryMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperMyQueryMySqlIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var rollingPapers: RollingPaperPersistencePort

    @Autowired lateinit var members: RollingPaperMemberPersistencePort

    @Autowired lateinit var recipients: RollingPaperRecipientPersistencePort

    @Autowired lateinit var externals: ExternalMemberPersistencePort

    @Autowired lateinit var profileCards: MemberProfileCardPersistencePort

    private val current = 9001L
    private val old = 9000L

    @BeforeEach
    fun fixture() {
        listOf(
            "rolling_papers", "rolling_paper_members", "external_members",
            "member_teams", "teams", "member_roles", "roles", "member_cohort_activities", "member_cohorts", "members", "cohorts",
        ).forEach { jdbc.execute("delete from $it") }
        jdbc.update("insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (?, '91', true, 0, 0), (?, '90', false, 0, 0)", current, old)
        jdbc.update("insert into roles (role_id, name) values (9101, 'DEEPER')")
    }

    @Test
    fun `받은·보낸 목록은 최신순·현재기수·숨김제외이고 count·newCount 가 맞다`() {
        val me = participant(1001, member(1))
        val a = participant(1002, member(2))
        val b = participant(1003, member(3))

        paper(601, a, me, at = "2026-12-22 03:00:00", readAt = null) // 받음, 안읽음, 최신
        paper(602, b, me, at = "2026-12-22 02:00:00", readAt = "2026-12-22 05:00:00") // 받음, 읽음
        paper(603, a, me, at = "2026-12-22 01:00:00", deleted = true) // 받음, 숨김 → 제외
        paper(604, a, me, at = "2026-12-22 04:00:00", cohortId = old) // 다른 기수 → 제외
        paper(605, me, a, at = "2026-12-22 02:30:00") // 보냄

        val received = rollingPapers.findReceived(me.value, current)
        assertThat(received.map { it.id!!.value }).containsExactly(601, 602) // 최신순, 숨김·다른기수 제외
        assertThat(rollingPapers.findSent(me.value, current).map { it.id!!.value }).containsExactly(605)
        assertThat(rollingPapers.countReceived(me.value, current)).isEqualTo(2)
        assertThat(rollingPapers.countNewReceived(me.value, current)).isEqualTo(1) // 601 만 안읽음
        assertThat(rollingPapers.countSent(me.value, current)).isEqualTo(1)
    }

    @Test
    fun `한 장 읽음은 read_at 을 세팅하고 다시 읽어도 덮어쓰지 않는다`() {
        val me = participant(1001, member(1))
        val a = participant(1002, member(2))
        paper(601, a, me, at = "2026-12-22 03:00:00", readAt = null)

        val first = rollingPapers.findByIdOrNull(601)!!
        first.markRead()
        rollingPapers.save(first)
        val afterFirst = rollingPapers.findByIdOrNull(601)!!.readAt
        assertThat(afterFirst).isNotNull()

        val second = rollingPapers.findByIdOrNull(601)!!
        second.markRead()
        rollingPapers.save(second)
        assertThat(rollingPapers.findByIdOrNull(601)!!.readAt).isEqualTo(afterFirst) // 불변
    }

    @Test
    fun `findDeeperTeamNumbers 는 디퍼만 키로 주고 팀 미배정 디퍼는 값만 null 이다`() {
        member(2) // 디퍼 + 팀 3
        deeper(2, teamNumber = 3)
        member(3) // 디퍼 + 팀 미배정
        deeper(3, teamNumber = null)
        member(4) // 비디퍼(현재 기수 소속이나 역할 없음)
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (4, ?)", current)

        val result = recipients.findDeeperTeamNumbers(setOf(2, 3, 4), CohortId(current))

        assertThat(result.containsKey(2)).isTrue()
        assertThat(result[2]).isEqualTo(3)
        assertThat(result.containsKey(3)).isTrue() // 팀 미배정 디퍼도 디퍼
        assertThat(result[3]).isNull()
        assertThat(result.containsKey(4)).isFalse() // 비디퍼는 키 없음
    }

    @Test
    fun `04 owner 의 팀·파트는 776 프로필 카드와 같다`() {
        member(2) // part=SERVER
        deeper(2, teamNumber = 3)

        val profileCard = profileCards.findCurrentCohortProfile(MemberId(2), CohortId(current))!!
        val ownerTeam = recipients.findDeeperTeamNumbers(setOf(2), CohortId(current))

        // owner(조립기)·#776 모두 같은 공용 조건(currentCohortActiveMemberCondition·팀 서브쿼리)을 쓰므로 팀·파트가 같다.
        assertThat(ownerTeam[2]).isEqualTo(profileCard.teamNumber)
        assertThat(profileCard.teamNumber).isEqualTo(3)
        assertThat(profileCard.part?.name).isEqualTo("SERVER")
    }

    @Test
    fun `findByIds 는 참여자·외부인을 묶음으로 준다`() {
        val a = participant(1002, member(2))
        jdbc.update("insert into external_members (external_member_id, provider, external_id, name, created_at) values (2001, 'KAKAO', 'ext-1', '외부인', now(6))")
        val ext = externalParticipant(1004, 2001)

        assertThat(members.findByIds(setOf(a, ext)).map { it.id!!.value }).containsExactlyInAnyOrder(1002, 1004)
        assertThat(externals.findByIds(setOf(ExternalMemberId(2001))).map { it.name }).containsExactly("외부인")
        assertThat(members.findByIds(emptySet())).isEmpty()
    }

    // --- 시딩 헬퍼 ---

    private fun member(id: Long): Long {
        jdbc.update(
            "insert into members (member_id, name, signup_email, part, status, created_at) values (?, ?, ?, 'SERVER', 'ACTIVE', now(6))",
            id,
            "회원$id",
            "m$id@example.com",
        )
        return id
    }

    /** 현재 기수 디퍼 자격(소속+DEEPER 역할) 부여. teamNumber 가 있으면 팀도 배정. */
    private fun deeper(
        memberId: Long,
        teamNumber: Int?,
    ) {
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, current)
        jdbc.update("insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, 9101, ?, now(6))", memberId, current)
        // 현재 기수 활동행(ACTIVE). #785(#783) 이후 currentCohortActiveMemberCondition 가 활동행 ACTIVE 를 요구한다.
        jdbc.update(
            "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) values (?, ?, 'ACTIVE', now(6), now(6))",
            memberId,
            current,
        )
        if (teamNumber != null) {
            val teamId = 92000 + teamNumber.toLong()
            jdbc.update("insert into teams (team_id, number, cohort_id, created_at, updated_at) values (?, ?, ?, 0, 0)", teamId, teamNumber, current)
            jdbc.update("insert into member_teams (member_id, team_id) values (?, ?)", memberId, teamId)
        }
    }

    private fun participant(
        participantId: Long,
        memberId: Long,
    ): RollingPaperMemberId {
        jdbc.update(
            "insert into rolling_paper_members (rolling_paper_member_id, member_id, invite_slug, created_at) values (?, ?, ?, now(6))",
            participantId,
            memberId,
            "s$participantId".padEnd(16, '0'),
        )
        return RollingPaperMemberId(participantId)
    }

    private fun externalParticipant(
        participantId: Long,
        externalMemberId: Long,
    ): RollingPaperMemberId {
        jdbc.update(
            "insert into rolling_paper_members (rolling_paper_member_id, external_member_id, invite_slug, created_at) values (?, ?, ?, now(6))",
            participantId,
            externalMemberId,
            "e$participantId".padEnd(16, '0'),
        )
        return RollingPaperMemberId(participantId)
    }

    private fun paper(
        id: Long,
        sender: RollingPaperMemberId,
        receiver: RollingPaperMemberId,
        at: String,
        readAt: String? = null,
        cohortId: Long = current,
        deleted: Boolean = false,
    ) {
        jdbc.update(
            "insert into rolling_papers (rolling_paper_id, sender_id, receiver_id, cohort_id, stationery, visibility, content, request_key, read_at, created_at, deleted_at) " +
                "values (?, ?, ?, ?, 'HOLLY', 'PUBLIC', '내용', ?, ?, ?, ?)",
            id,
            sender.value,
            receiver.value,
            cohortId,
            "rk-$id",
            readAt,
            at,
            if (deleted) at else null,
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
