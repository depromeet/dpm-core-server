package core.persistence.rollingPaper.repository

import core.domain.authorization.vo.RoleType
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.persistence.member.repository.notTestAccountEmail
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.dsl.tables.references.MEMBER_COHORTS
import org.jooq.dsl.tables.references.MEMBER_ROLES
import org.jooq.dsl.tables.references.MEMBER_TEAMS
import org.jooq.dsl.tables.references.ROLES
import org.jooq.dsl.tables.references.TEAMS
import org.jooq.impl.DSL
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.field
import org.jooq.impl.DSL.selectOne
import org.springframework.stereotype.Repository

/**
 * 롤링페이퍼 대상 회원 조회(jOOQ). 대상 자격([eligibleCondition]: ACTIVE·현재 기수 소속·현재 기수 역할 보유·삭제 아님)은 목록·단건 검증이 공유한다.
 * QA(@dpm.test) 제외는 '사람이 보는 목록'에서만 거는 표시용 필터라 [findRecipients] 에만 추가하고, 자격 판정([isRecipient])에는 걸지 않는다
 * (QA 계정끼리 롤페 작성·테스트가 가능하도록). 현재 기수 소속 판정은 멤버 관리 목록(findManagementMembers)과 같은 MEMBER_COHORTS 기준이다.
 */
@Repository
class RollingPaperRecipientRepository(
    private val dsl: DSLContext,
) : RollingPaperRecipientPersistencePort {
    override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> {
        val teamNumber = teamNumberField(cohortId.value)
        return dsl.select(MEMBERS.MEMBER_ID, MEMBERS.NAME, MEMBERS.PART, teamNumber)
            .from(MEMBERS)
            // 목록은 자격 조건에 더해 QA(@dpm.test)를 숨긴다(멤버 관리 목록과 같은 소스).
            .where(eligibleCondition(cohortId.value).and(notTestAccountEmail()))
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
                .where(eligibleCondition(cohortId.value))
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

    /**
     * '현재 기수 롤페 대상 회원' 자격 조건. 삭제되지 않은 ACTIVE 회원이면서 [cohortId] 기수에 소속되고
     * 현재 기수 역할(DEEPER/ORGANIZER/CORE)이 살아 있는 회원.
     *
     * 역할 조건이 필요한 이유: 운영진이 타입을 UNASSIGNED 로 바꾸면 현재 기수 역할만 지워지고(replaceCurrentCohortRoles(..., null))
     * 기수 소속은 남는다. 역할이 없으면 read:member 권한이 없어 받은 롤페를 못 보므로 받는 사람에서 제외한다.
     * 목록·단건 검증(작성 시 수신자)·프로필이 공유한다. QA 제외는 자격이 아니라 목록 표시용 필터라 여기 넣지 않는다.
     */
    private fun eligibleCondition(cohortId: Long): Condition =
        MEMBERS.DELETED_AT.isNull
            .and(MEMBERS.STATUS.eq(MemberStatus.ACTIVE.name))
            .and(
                exists(
                    selectOne().from(MEMBER_COHORTS)
                        .where(
                            MEMBER_COHORTS.MEMBER_ID.eq(MEMBERS.MEMBER_ID),
                            MEMBER_COHORTS.COHORT_ID.eq(cohortId),
                        ),
                ),
            )
            .and(hasRecipientRoleInCohort(cohortId))

    /** [cohortId] 기수에 살아 있는 롤페 대상 역할(DEEPER/ORGANIZER/CORE)이 있는지. 역할 없는 소속(타입 미배정)은 제외한다. */
    private fun hasRecipientRoleInCohort(cohortId: Long): Condition =
        exists(
            selectOne().from(MEMBER_ROLES)
                .join(ROLES).on(MEMBER_ROLES.ROLE_ID.eq(ROLES.ROLE_ID))
                .where(MEMBER_ROLES.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
                .and(MEMBER_ROLES.DELETED_AT.isNull)
                .and(MEMBER_ROLES.COHORT_ID.eq(cohortId))
                .and(ROLES.NAME.`in`(RoleType.Deeper.code, RoleType.Organizer.code, RoleType.Core.code)),
        )

    /** 회원별 [cohortId] 기수 최신 배정 팀 번호 서브쿼리(조인하지 않아 회원 행이 늘지 않는다). 없으면 null. */
    private fun teamNumberField(cohortId: Long): Field<Int?> =
        field(
            DSL.select(TEAMS.NUMBER).from(MEMBER_TEAMS)
                .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
                .where(MEMBER_TEAMS.MEMBER_ID.eq(MEMBERS.MEMBER_ID), TEAMS.COHORT_ID.eq(cohortId))
                .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc()).limit(1),
        )
}
