package core.persistence.rollingPaper.repository

import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.persistence.member.repository.currentCohortActiveMemberCondition
import core.persistence.member.repository.currentCohortTeamNumberField
import core.persistence.member.repository.notTestAccountEmail
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.dsl.tables.references.MEMBER_TEAMS
import org.jooq.dsl.tables.references.TEAMS
import org.jooq.impl.DSL.selectOne
import org.springframework.stereotype.Repository

/**
 * 롤링페이퍼 대상 회원 조회(jOOQ). 대상 자격(ACTIVE·현재 기수 소속·현재 기수 역할 보유·삭제 아님)은
 * 디퍼 프로필 카드(#776)와 공유하는 [currentCohortActiveMemberCondition] 을 쓴다.
 * QA(@dpm.test) 제외는 '사람이 보는 목록'에서만 거는 표시용 필터라 [findRecipients] 에만 추가하고, 자격 판정([isRecipient])에는 걸지 않는다
 * (QA 계정끼리 롤페 작성·테스트가 가능하도록).
 */
@Repository
class RollingPaperRecipientRepository(
    private val dsl: DSLContext,
) : RollingPaperRecipientPersistencePort {
    override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> {
        val teamNumber = currentCohortTeamNumberField(cohortId.value)
        return dsl.select(MEMBERS.MEMBER_ID, MEMBERS.NAME, MEMBERS.PART, teamNumber)
            .from(MEMBERS)
            // 목록은 자격 조건에 더해 QA(@dpm.test)를 숨긴다(멤버 관리 목록과 같은 소스).
            .where(currentCohortActiveMemberCondition(cohortId.value).and(notTestAccountEmail()))
            .fetch { record ->
                RollingPaperRecipient(
                    memberId = requireNotNull(record[MEMBERS.MEMBER_ID]),
                    name = requireNotNull(record[MEMBERS.NAME]),
                    teamNumber = record.get(teamNumber),
                    part = record[MEMBERS.PART]?.let { runCatching { MemberPart.valueOf(it) }.getOrNull() },
                )
            }
    }

    override fun isRecipient(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean =
        dsl.fetchExists(
            selectOne().from(MEMBERS)
                .where(currentCohortActiveMemberCondition(cohortId.value))
                .and(MEMBERS.MEMBER_ID.eq(memberId.value)),
        )

    override fun findTeamNumber(
        memberId: MemberId,
        cohortId: CohortId,
    ): Int? =
        dsl.select(TEAMS.NUMBER)
            .from(MEMBER_TEAMS)
            .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
            .where(MEMBER_TEAMS.MEMBER_ID.eq(memberId.value), TEAMS.COHORT_ID.eq(cohortId.value))
            .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc())
            .limit(1)
            .fetchOne(TEAMS.NUMBER)

    override fun findDeeperTeamNumbers(
        memberIds: Set<Long>,
        cohortId: CohortId,
    ): Map<Long, Int?> {
        if (memberIds.isEmpty()) return emptyMap()
        // 디퍼 자격(currentCohortActiveMemberCondition)을 만족하는 회원만 행으로 돌아온다 → 키 존재 = 디퍼.
        // 팀 번호는 서브쿼리 필드라 회원 수와 무관하게 쿼리 한 번.
        val teamNumber = currentCohortTeamNumberField(cohortId.value)
        return dsl.select(MEMBERS.MEMBER_ID, teamNumber)
            .from(MEMBERS)
            .where(currentCohortActiveMemberCondition(cohortId.value))
            .and(MEMBERS.MEMBER_ID.`in`(memberIds))
            .fetch()
            .associate { requireNotNull(it[MEMBERS.MEMBER_ID]) to it.get(teamNumber) }
    }
}
