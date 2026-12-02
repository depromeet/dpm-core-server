package core.persistence.member.repository

import core.domain.authorization.vo.RoleType
import core.domain.member.enums.MemberStatus
import org.jooq.Condition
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

/**
 * '현재 기수 활동 회원' 자격 조건. 삭제되지 않은 ACTIVE 회원이면서 [cohortId] 기수에 소속되고
 * 현재 기수 역할(DEEPER/ORGANIZER/CORE)이 살아 있는 회원.
 *
 * 역할 조건이 필요한 이유: 운영진이 타입을 UNASSIGNED 로 바꾸면 현재 기수 역할만 지워지고(replaceCurrentCohortRoles(..., null))
 * 기수 소속은 남는다. 역할이 없으면 read:member 권한이 없어 조회·수신을 못 하므로 제외한다.
 *
 * 디퍼 프로필 카드(#776)와 롤페 받는 사람(#770)이 같은 기준을 쓰도록 한곳에서 정의한다.
 * (QA 제외는 자격이 아니라 롤페 목록 표시용 필터라 여기 넣지 않는다 — 호출 측에서 더한다.)
 */
internal fun currentCohortActiveMemberCondition(cohortId: Long): Condition =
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
        .and(hasCurrentCohortRole(cohortId))

/** [cohortId] 기수에 살아 있는 활동 역할(DEEPER/ORGANIZER/CORE)이 있는지. 역할 없는 소속(타입 미배정)은 제외한다. */
private fun hasCurrentCohortRole(cohortId: Long): Condition =
    exists(
        selectOne().from(MEMBER_ROLES)
            .join(ROLES).on(MEMBER_ROLES.ROLE_ID.eq(ROLES.ROLE_ID))
            .where(MEMBER_ROLES.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
            .and(MEMBER_ROLES.DELETED_AT.isNull)
            .and(MEMBER_ROLES.COHORT_ID.eq(cohortId))
            .and(ROLES.NAME.`in`(RoleType.Deeper.code, RoleType.Organizer.code, RoleType.Core.code)),
    )

/** 회원별 [cohortId] 기수 최신 배정 팀 번호 서브쿼리(조인하지 않아 회원 행이 늘지 않는다). 없으면 null. */
internal fun currentCohortTeamNumberField(cohortId: Long): Field<Int?> =
    field(
        DSL.select(TEAMS.NUMBER).from(MEMBER_TEAMS)
            .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
            .where(MEMBER_TEAMS.MEMBER_ID.eq(MEMBERS.MEMBER_ID), TEAMS.COHORT_ID.eq(cohortId))
            .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc()).limit(1),
    )
