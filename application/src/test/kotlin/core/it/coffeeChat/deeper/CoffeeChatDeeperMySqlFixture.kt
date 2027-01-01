package core.it.coffeeChat.deeper

import core.it.support.DeploymentSqlSchema
import org.springframework.jdbc.core.JdbcTemplate

/**
 * 커피챗 탐색 MySQL 통합 테스트의 스키마와 기초 데이터.
 *
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키와 CHECK 가 없다. 명함과 커피챗 설정 테이블은 배포 SQL 의 DDL 로 다시 만들어
 * 운영과 같은 구조(유니크·외래키·CHECK)에서 목록 쿼리를 검증한다.
 * 회원 자격은 디퍼 프로필 카드와 같은 조건(ACTIVE·현재 기수 소속·현재 기수 역할·활동 상태 ACTIVE)을 그대로 채운다.
 */
internal class CoffeeChatDeeperMySqlFixture(
    private val jdbc: JdbcTemplate,
) {
    /** 배포 DDL 로 만든 네 테이블을 다시 만든다. 클래스마다 한 번이면 된다. */
    fun recreateDeploymentTables() {
        DeploymentSqlSchema.recreate(jdbc, BUSINESS_CARD_SQL, BUSINESS_CARD_TABLES)
        DeploymentSqlSchema.recreate(jdbc, SETTING_SQL, SETTING_TABLES)
    }

    /** 모든 행을 지우고 이전 기수(비활성)·현재 기수(활성)·역할·팀을 넣는다. */
    fun reset() {
        (DEPLOYMENT_TABLES + SEEDED_TABLES).forEach { jdbc.execute("delete from $it") }
        cohort(PREVIOUS_COHORT, "18", active = false)
        cohort(CURRENT_COHORT, "19", active = true)
        jdbc.update(
            "insert into roles (role_id, name) values (?, 'DEEPER'), (?, 'ORGANIZER'), (?, 'CORE')",
            DEEPER,
            ORGANIZER,
            CORE,
        )
        team(PREVIOUS_TEAM_5, number = 5, cohortId = PREVIOUS_COHORT)
        team(CURRENT_TEAM_2, number = 2, cohortId = CURRENT_COHORT)
        team(CURRENT_TEAM_3, number = 3, cohortId = CURRENT_COHORT)
    }

    fun cohort(
        cohortId: Long,
        value: String,
        active: Boolean,
    ) {
        jdbc.update(
            "insert into cohorts (cohort_id, value, is_active, created_at, updated_at) values (?, ?, ?, 0, 0)",
            cohortId,
            value,
            active,
        )
    }

    fun team(
        teamId: Long,
        number: Int,
        cohortId: Long,
    ) {
        jdbc.update(
            "insert into teams (team_id, number, cohort_id, created_at, updated_at) values (?, ?, ?, 0, 0)",
            teamId,
            number,
            cohortId,
        )
    }

    /** 활성 기수를 [cohortId] 하나로 바꾼다. */
    fun activateCohort(cohortId: Long) {
        jdbc.update("update cohorts set is_active = (cohort_id = ?)", cohortId)
    }

    /**
     * 목록에 노출되는 조건을 모두 갖춘 회원을 만든다: 현재 기수 활동 회원, 명함 등록, 이번 기수 커피챗 열림.
     * [card] 를 false 로 주면 명함이 없고, [open] 이 null 이면 이번 기수에 설정을 저장한 적이 없다.
     */
    fun deeper(
        memberId: Long,
        part: String?,
        name: String = "디퍼$memberId",
        roleId: Long = DEEPER,
        teamId: Long? = null,
        card: Boolean = true,
        open: Boolean? = true,
    ) {
        member(memberId, part, name = name)
        join(memberId, CURRENT_COHORT, roleId = roleId, teamId = teamId)
        if (card) card(memberId)
        if (open != null) setting(memberId, CURRENT_COHORT, open)
    }

    fun member(
        memberId: Long,
        part: String?,
        name: String = "디퍼$memberId",
        status: String = "ACTIVE",
        deleted: Boolean = false,
        signupEmail: String = "deeper$memberId@example.com",
    ) {
        jdbc.update(
            "insert into members " +
                "(member_id, name, signup_email, email, part, status, created_at, updated_at, deleted_at) " +
                "values (?, ?, ?, ?, ?, ?, '2020-01-01', '2020-01-01', ?)",
            memberId,
            name,
            signupEmail,
            signupEmail,
            part,
            status,
            if (deleted) "2026-12-01" else null,
        )
    }

    /** 이미 있는 회원에게 [cohortId] 기수의 소속·역할·활동 상태·팀을 준다. null 을 주면 그 행을 만들지 않는다. */
    fun join(
        memberId: Long,
        cohortId: Long,
        roleId: Long? = DEEPER,
        activity: String? = "ACTIVE",
        teamId: Long? = null,
    ) {
        jdbc.update("insert into member_cohorts (member_id, cohort_id) values (?, ?)", memberId, cohortId)
        if (roleId != null) {
            jdbc.update(
                "insert into member_roles (member_id, role_id, cohort_id, granted_at) values (?, ?, ?, now(6))",
                memberId,
                roleId,
                cohortId,
            )
        }
        if (activity != null) {
            jdbc.update(
                "insert into member_cohort_activities (member_id, cohort_id, status, created_at, updated_at) " +
                    "values (?, ?, ?, now(6), now(6))",
                memberId,
                cohortId,
                activity,
            )
        }
        if (teamId != null) jdbc.update("insert into member_teams (member_id, team_id) values (?, ?)", memberId, teamId)
    }

    fun card(
        memberId: Long,
        affiliationType: String? = "EMPLOYED",
        affiliationName: String? = "회사$memberId",
        interests: List<String> = listOf("커피"),
        isPublic: Boolean = true,
    ) {
        jdbc.update(
            "insert into business_cards " +
                "(member_id, affiliation_type, affiliation_name, introduction, is_public, created_at, updated_at) " +
                "values (?, ?, ?, ?, ?, now(6), now(6))",
            memberId,
            affiliationType,
            affiliationName,
            "소개$memberId",
            isPublic,
        )
        val cardId =
            jdbc.queryForObject(
                "select business_card_id from business_cards where member_id = ?",
                Long::class.java,
                memberId,
            )
        interests.forEachIndexed { index, interest ->
            jdbc.update(
                "insert into business_card_interests (business_card_id, display_order, name) values (?, ?, ?)",
                cardId,
                index,
                interest,
            )
        }
    }

    /**
     * 서비스를 거치지 않고 설정 행과 가능한 시간 한 줄(월요일 19:00 ~ 21:00)을 직접 넣는다.
     * 자격 없는 회원에게 열린 설정이 남은 상태나 이전 기수의 기록을 만들 때도 쓴다.
     */
    fun setting(
        memberId: Long,
        cohortId: Long,
        open: Boolean,
    ): Long {
        jdbc.update(
            "insert into coffee_chat_settings (member_id, cohort_id, is_open, created_at, updated_at) " +
                "values (?, ?, ?, now(6), now(6))",
            memberId,
            cohortId,
            open,
        )
        val settingId =
            requireNotNull(
                jdbc.queryForObject(
                    "select coffee_chat_setting_id from coffee_chat_settings where member_id = ? and cohort_id = ?",
                    Long::class.java,
                    memberId,
                    cohortId,
                ),
            )
        availableTime(settingId, sortOrder = 0, daysMask = MONDAY, startMinute = 19 * 60, endMinute = 21 * 60)
        return settingId
    }

    fun availableTime(
        settingId: Long,
        sortOrder: Int,
        daysMask: Int,
        startMinute: Int,
        endMinute: Int,
        memo: String? = null,
    ) {
        jdbc.update(
            "insert into coffee_chat_available_times " +
                "(coffee_chat_setting_id, sort_order, days_of_week_mask, start_minute, end_minute, memo, created_at) " +
                "values (?, ?, ?, ?, ?, ?, now(6))",
            settingId,
            sortOrder,
            daysMask,
            startMinute,
            endMinute,
            memo,
        )
    }

    companion object {
        const val PREVIOUS_COHORT = 18L
        const val CURRENT_COHORT = 19L
        const val NEXT_COHORT = 20L
        const val DEEPER = 1L
        const val ORGANIZER = 2L
        const val CORE = 3L
        const val PREVIOUS_TEAM_5 = 1805L
        const val CURRENT_TEAM_2 = 1902L
        const val CURRENT_TEAM_3 = 1903L
        const val MONDAY = 1
        const val SUNDAY = 64

        private const val BUSINESS_CARD_SQL = "2612291100_create_business_cards.sql"
        private const val SETTING_SQL = "2612291200_coffee_chat_settings.sql"

        /** 자식 테이블부터 지운다. */
        private val BUSINESS_CARD_TABLES = listOf("business_card_interests", "business_cards")
        private val SETTING_TABLES = listOf("coffee_chat_available_times", "coffee_chat_settings")
        private val DEPLOYMENT_TABLES = BUSINESS_CARD_TABLES + SETTING_TABLES
        private val SEEDED_TABLES =
            listOf(
                "social_badges",
                "member_cohort_activities",
                "member_teams",
                "member_roles",
                "member_cohorts",
                "teams",
                "roles",
                "members",
                "cohorts",
            )

        /**
         * 외래키가 걸린 네 테이블을 자식 → 부모 순서로 지우고 이 테스트가 넣은 기초 데이터를 지운다.
         * 외래키가 남아 있으면 뒤에 뜨는 다른 통합 테스트 컨텍스트의 Hibernate 스키마 재생성이 members 를 지우지 못한다.
         * 테이블이 일부만 만들어진 상태(재생성 도중 실패)에서도 끝까지 돈다.
         */
        fun cleanUp(jdbc: JdbcTemplate) {
            DEPLOYMENT_TABLES.forEach { jdbc.execute("drop table if exists $it") }
            SEEDED_TABLES.forEach { jdbc.execute("delete from $it") }
        }
    }
}
