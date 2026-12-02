package core.persistence.member.repository

import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.MEMBERS
import org.springframework.stereotype.Repository

/**
 * 디퍼 프로필 카드 조회(jOOQ). 대상 자격은 롤페 받는 사람과 같은 [currentCohortActiveMemberCondition] 을 공유한다.
 * (롤페 목록이 거는 QA 숨김 필터는 걸지 않는다 — QA 프로필 조회는 허용.)
 */
@Repository
class MemberProfileCardRepository(
    private val dsl: DSLContext,
) : MemberProfileCardPersistencePort {
    override fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard? {
        val teamNumber = currentCohortTeamNumberField(cohortId.value)
        return dsl.select(MEMBERS.MEMBER_ID, MEMBERS.NAME, MEMBERS.PART, teamNumber)
            .from(MEMBERS)
            .where(currentCohortActiveMemberCondition(cohortId.value))
            .and(MEMBERS.MEMBER_ID.eq(memberId.value))
            .fetchOne { record ->
                MemberProfileCard(
                    memberId = requireNotNull(record[MEMBERS.MEMBER_ID]),
                    name = requireNotNull(record[MEMBERS.NAME]),
                    teamNumber = record.get(teamNumber),
                    part = record[MEMBERS.PART]?.let { runCatching { MemberPart.valueOf(it) }.getOrNull() },
                )
            }
    }
}
