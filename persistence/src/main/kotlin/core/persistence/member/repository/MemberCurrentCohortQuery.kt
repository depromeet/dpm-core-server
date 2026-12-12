package core.persistence.member.repository

import core.domain.authorization.vo.RoleType
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.enums.MemberStatus
import org.jooq.Condition
import org.jooq.Field
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.dsl.tables.references.MEMBER_COHORTS
import org.jooq.dsl.tables.references.MEMBER_COHORT_ACTIVITIES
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
 * 활동 상태 조건(#783)이 필요한 이유: 정지(SUSPENDED)·종료(ENDED)면 CurrentCohortRoleResolver 가 역할을 전부 무효로 만들어
 * 권한이 0개가 된다(받은 롤페를 못 봄). Resolver 는 현재 기수 역할이 유효하려면 활동 상태가 ACTIVE 여야 한다고 보며
 * (CurrentCohortRoleResolver.isAssignmentEffective: activityStatus != ACTIVE → 무효), 활동 행이 없으면(null) ACTIVE 가 아니므로
 * 제외한다. 그래서 여기서도 "현재 기수 활동 행이 ACTIVE" 를 요구해 Resolver 와 같은 기준을 쓴다.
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
        .and(hasActiveCohortActivity(cohortId))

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

/**
 * [cohortId] 기수 활동 상태가 ACTIVE 인 행이 있는지. 정지(SUSPENDED)·종료(ENDED)·활동 행 없음(no-row)은 제외한다
 * (CurrentCohortRoleResolver 와 같은 기준). 활동 행은 승인 시 ACTIVE 로 생성된다.
 */
private fun hasActiveCohortActivity(cohortId: Long): Condition =
    exists(
        selectOne().from(MEMBER_COHORT_ACTIVITIES)
            .where(MEMBER_COHORT_ACTIVITIES.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
            .and(MEMBER_COHORT_ACTIVITIES.COHORT_ID.eq(cohortId))
            .and(MEMBER_COHORT_ACTIVITIES.STATUS.eq(MemberActivityStatus.ACTIVE.name)),
    )

/** 회원별 [cohortId] 기수 최신 배정 팀 번호 서브쿼리(조인하지 않아 회원 행이 늘지 않는다). 없으면 null. */
internal fun currentCohortTeamNumberField(cohortId: Long): Field<Int?> =
    field(
        DSL.select(TEAMS.NUMBER).from(MEMBER_TEAMS)
            .join(TEAMS).on(TEAMS.TEAM_ID.eq(MEMBER_TEAMS.TEAM_ID))
            .where(MEMBER_TEAMS.MEMBER_ID.eq(MEMBERS.MEMBER_ID), TEAMS.COHORT_ID.eq(cohortId))
            .orderBy(MEMBER_TEAMS.MEMBER_TEAM_ID.desc()).limit(1),
    )
