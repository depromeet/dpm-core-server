package core.persistence.rollingPaper.repository

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperTeamNudgePersistencePort
import core.persistence.member.repository.currentCohortActiveMemberCondition
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.dsl.tables.references.MEMBER_TEAMS
import org.jooq.dsl.tables.references.TEAMS
import org.jooq.impl.DSL
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.name
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * 팀 격려 푸시(#773) 영속성. 팀 조회·팀원 목록은 jOOQ(디퍼 조건 [currentCohortActiveMemberCondition] 재사용),
 * 집계는 JPA(참여자→회원 조인 JPQL), 기록은 jOOQ INSERT IGNORE 로 처리한다.
 * rolling_papers·rolling_paper_members·rolling_paper_team_nudges 는 jOOQ 생성 클래스가 없어 문자열(DSL.table/field)로 쓴다.
 */
@Repository
class RollingPaperTeamNudgeRepository(
    private val dsl: DSLContext,
    private val rollingPaperJpaRepository: RollingPaperJpaRepository,
) : RollingPaperTeamNudgePersistencePort {
    override fun findCurrentCohortTeamId(
        memberId: MemberId,
        cohortId: CohortId,
    ): Long? =
        dsl.select(TEAMS.TEAM_ID)
            .from(MEMBER_TEAMS)
            .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
            .where(MEMBER_TEAMS.MEMBER_ID.eq(memberId.value), TEAMS.COHORT_ID.eq(cohortId.value))
            .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc())
            .limit(1)
            .fetchOne(TEAMS.TEAM_ID)

    override fun findTeamMemberIds(
        teamId: Long,
        cohortId: CohortId,
    ): List<MemberId> {
        // 회원별 현재 기수 최신 팀 team_id(상관 서브쿼리, 회원 행이 늘지 않는다).
        val currentTeamId =
            field(
                DSL.select(TEAMS.TEAM_ID).from(MEMBER_TEAMS)
                    .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
                    .where(MEMBER_TEAMS.MEMBER_ID.eq(MEMBERS.MEMBER_ID), TEAMS.COHORT_ID.eq(cohortId.value))
                    .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc()).limit(1),
            )
        return dsl.select(MEMBERS.MEMBER_ID)
            .from(MEMBERS)
            .where(currentCohortActiveMemberCondition(cohortId.value))
            .and(currentTeamId.eq(teamId))
            .fetch { MemberId(requireNotNull(it[MEMBERS.MEMBER_ID])) }
    }

    override fun findMinWrittenIdWithinTeam(
        senderMemberId: MemberId,
        teamMemberIds: List<MemberId>,
        cohortId: CohortId,
    ): Long? {
        if (teamMemberIds.isEmpty()) return null
        return rollingPaperJpaRepository.findMinWrittenIdWithinTeam(
            senderMemberId = senderMemberId.value,
            teamMemberIds = teamMemberIds.map { it.value },
            cohortId = cohortId.value,
        )
    }

    override fun findTeamMembersWhoWroteWithinTeam(
        teamMemberIds: List<MemberId>,
        cohortId: CohortId,
    ): List<MemberId> {
        if (teamMemberIds.isEmpty()) return emptyList()
        return rollingPaperJpaRepository
            .findTeamMembersWhoWroteWithinTeam(teamMemberIds.map { it.value }, cohortId.value)
            .map { MemberId(it) }
    }

    override fun recordNudgeIfAbsent(
        teamId: Long,
        sentAt: Instant,
    ): Boolean {
        val inserted =
            dsl.insertInto(DSL.table("rolling_paper_team_nudges"))
                .columns(
                    field(name("team_id"), Long::class.java),
                    field(name("sent_at"), LocalDateTime::class.java),
                )
                .values(teamId, LocalDateTime.ofInstant(sentAt, ZoneOffset.UTC))
                .onDuplicateKeyIgnore()
                .execute()
        return inserted == 1
    }
}
