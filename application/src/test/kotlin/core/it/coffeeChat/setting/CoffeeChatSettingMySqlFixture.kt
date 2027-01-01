package core.it.coffeeChat.setting

import core.application.coffeeChat.setting.presentation.request.CoffeeChatAvailableTimeRequest
import core.it.support.DeploymentSqlSchema
import org.springframework.jdbc.core.JdbcTemplate
import java.time.DayOfWeek

/**
 * 커피챗 설정 MySQL 통합 테스트의 스키마와 기초 데이터.
 *
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키와 CHECK 가 없다.
 * 그래서 테스트마다 두 테이블을 배포 SQL 의 DDL 로 다시 만든다. 열기 요청이 보는 명함 테이블도 배포 DDL 로 다시 만든다.
 * 회원 자격은 디퍼 프로필 카드와 같은 조건(ACTIVE·현재 기수 소속·현재 기수 역할·활동 상태 ACTIVE)을 그대로 채운다.
 */
internal class CoffeeChatSettingMySqlFixture(
    private val jdbc: JdbcTemplate,
) {
    /** 설정·명함 테이블을 배포 DDL 로 다시 만들고 회원·기수·역할을 비운 뒤 이전 기수(비활성)와 현재 기수(활성)를 넣는다. */
    fun reset() {
        DeploymentSqlSchema.recreate(jdbc, SQL_FILE, DEPLOYMENT_TABLES)
        DeploymentSqlSchema.recreate(jdbc, BUSINESS_CARD_SQL_FILE, BUSINESS_CARD_TABLES)
        SEEDED_TABLES.forEach { jdbc.execute("delete from $it") }
        jdbc.update(
            "insert into cohorts (cohort_id, value, is_active, created_at, updated_at) " +
                "values (?, '18', false, 0, 0), (?, '19', true, 0, 0)",
            PREVIOUS_COHORT,
            CURRENT_COHORT,
        )
        jdbc.update(
            "insert into roles (role_id, name) values (?, 'DEEPER'), (?, 'ORGANIZER'), (?, 'CORE')",
            DEEPER,
            ORGANIZER,
            CORE,
        )
    }

    /** [cohortId] 기수의 활동 회원(자격을 모두 갖춘 회원)을 만든다. 기본은 명함을 등록한 회원이다. */
    fun activeMember(
        memberId: Long,
        cohortId: Long = CURRENT_COHORT,
        roleId: Long = DEEPER,
        card: Boolean = true,
    ) {
        member(memberId)
        join(memberId, cohortId, roleId)
        if (card) card(memberId)
    }

    /** 회원의 명함을 등록한다. 커피챗 설정은 명함이 있고 공개인지만 보므로 관심사는 넣지 않는다. */
    fun card(
        memberId: Long,
        isPublic: Boolean = true,
    ) {
        jdbc.update(
            "insert into business_cards " +
                "(member_id, affiliation_type, affiliation_name, introduction, is_public, created_at, updated_at) " +
                "values (?, 'EMPLOYED', ?, ?, ?, now(6), now(6))",
            memberId,
            "회사$memberId",
            "소개$memberId",
            isPublic,
        )
    }

    /** 이미 있는 회원에게 [cohortId] 기수의 소속·역할·활동 상태를 준다. */
    fun join(
        memberId: Long,
        cohortId: Long,
        roleId: Long? = DEEPER,
        activity: String? = "ACTIVE",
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
    }

    fun member(
        memberId: Long,
        status: String = "ACTIVE",
        deleted: Boolean = false,
    ) {
        jdbc.update(
            "insert into members " +
                "(member_id, name, signup_email, email, part, status, created_at, updated_at, deleted_at) " +
                "values (?, ?, ?, ?, 'SERVER', ?, '2020-01-01', '2020-01-01', ?)",
            memberId,
            "회원$memberId",
            "member$memberId@example.com",
            "member$memberId@example.com",
            status,
            if (deleted) "2026-12-01" else null,
        )
    }

    /** 활성 기수를 [cohortId] 하나로 바꾼다. */
    fun activateCohort(cohortId: Long) {
        jdbc.update("update cohorts set is_active = (cohort_id = ?)", cohortId)
    }

    /** 기수 행은 그대로 두고 활성 기수만 없앤다. 번호가 가장 큰 기수는 여전히 [CURRENT_COHORT] 다. */
    fun deactivateAllCohorts() {
        jdbc.update("update cohorts set is_active = false")
    }

    fun totalSettingCount(): Int = count("select count(*) from coffee_chat_settings")

    fun totalAvailableTimeCount(): Int = count("select count(*) from coffee_chat_available_times")

    /**
     * 서비스를 거치지 않고 설정 행과 가능한 시간 줄을 직접 넣는다.
     * 자격 없는 회원에게 열린 설정이 남은 상태나 이전 기수의 기록을 만들 때 쓴다.
     */
    fun insertSetting(
        memberId: Long,
        cohortId: Long,
        open: Boolean,
        lines: Int = 1,
    ): Long {
        jdbc.update(
            "insert into coffee_chat_settings (member_id, cohort_id, is_open, created_at, updated_at) " +
                "values (?, ?, ?, now(6), now(6))",
            memberId,
            cohortId,
            open,
        )
        val settingId = settingId(memberId, cohortId)
        repeat(lines) { index ->
            jdbc.update(
                "insert into coffee_chat_available_times " +
                    "(coffee_chat_setting_id, sort_order, days_of_week_mask, start_minute, end_minute, created_at) " +
                    "values (?, ?, 1, ?, ?, now(6))",
                settingId,
                index,
                index * 60,
                index * 60 + 30,
            )
        }
        return settingId
    }

    fun settingId(
        memberId: Long,
        cohortId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "select coffee_chat_setting_id from coffee_chat_settings where member_id = ? and cohort_id = ?",
                Long::class.java,
                memberId,
                cohortId,
            ),
        )

    fun settingCount(memberId: Long): Int =
        count("select count(*) from coffee_chat_settings where member_id = ?", memberId)

    /** 회원의 모든 기수 설정에 딸린 가능한 시간 줄 수. */
    fun availableTimeCount(memberId: Long): Int =
        count(
            "select count(*) from coffee_chat_available_times t " +
                "join coffee_chat_settings s on s.coffee_chat_setting_id = t.coffee_chat_setting_id " +
                "where s.member_id = ?",
            memberId,
        )

    fun availableTimeCount(
        memberId: Long,
        cohortId: Long,
    ): Int =
        count(
            "select count(*) from coffee_chat_available_times t " +
                "join coffee_chat_settings s on s.coffee_chat_setting_id = t.coffee_chat_setting_id " +
                "where s.member_id = ? and s.cohort_id = ?",
            memberId,
            cohortId,
        )

    /** 불변식 위반: 가능한 시간이 한 줄도 없는데 열려 있는 설정 수. */
    fun openWithoutAvailableTime(): Int =
        count(
            "select count(*) from coffee_chat_settings s where s.is_open = true and not exists " +
                "(select 1 from coffee_chat_available_times t " +
                "where t.coffee_chat_setting_id = s.coffee_chat_setting_id)",
        )

    /** 불변식 위반: 명함이 비공개인데 열려 있는 설정 수. */
    fun openWithPrivateCard(): Int =
        count(
            "select count(*) from coffee_chat_settings s join business_cards c on c.member_id = s.member_id " +
                "where s.is_open = true and c.is_public = false",
        )

    /** 설정 행 없이 남은 가능한 시간 줄, 회원 행 없이 남은 설정 행의 합. 외래키가 살아 있으면 항상 0 이다. */
    fun orphanRows(): Int =
        count(
            "select (select count(*) from coffee_chat_available_times t where not exists " +
                "(select 1 from coffee_chat_settings s where s.coffee_chat_setting_id = t.coffee_chat_setting_id)) + " +
                "(select count(*) from coffee_chat_settings s where not exists " +
                "(select 1 from members m where m.member_id = s.member_id))",
        )

    fun count(
        sql: String,
        vararg args: Any,
    ): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, *args))

    companion object {
        const val PREVIOUS_COHORT = 18L
        const val CURRENT_COHORT = 19L
        const val DEEPER = 1L
        const val ORGANIZER = 2L
        const val CORE = 3L

        private const val SQL_FILE = "2612291200_coffee_chat_settings.sql"
        private const val BUSINESS_CARD_SQL_FILE = "2612291100_create_business_cards.sql"

        /** 자식 테이블부터 지운다. */
        private val DEPLOYMENT_TABLES = listOf("coffee_chat_available_times", "coffee_chat_settings")
        private val BUSINESS_CARD_TABLES = listOf("business_card_interests", "business_cards")
        private val SEEDED_TABLES =
            listOf("member_cohort_activities", "member_roles", "member_cohorts", "members", "roles", "cohorts")

        /**
         * 외래키가 걸린 두 테이블과 이 테스트가 넣은 기초 데이터를 지운다.
         * 외래키가 남아 있으면 뒤에 뜨는 다른 통합 테스트 컨텍스트의 Hibernate 스키마 재생성이 members 를 지우지 못한다.
         */
        fun cleanUp(jdbc: JdbcTemplate) {
            (DEPLOYMENT_TABLES + BUSINESS_CARD_TABLES).forEach { jdbc.execute("drop table if exists $it") }
            SEEDED_TABLES.forEach { jdbc.execute("delete from $it") }
        }

        fun line(
            days: List<DayOfWeek>,
            start: String,
            end: String,
            memo: String? = null,
        ) = CoffeeChatAvailableTimeRequest(daysOfWeek = days, startTime = start, endTime = end, memo = memo)

        val MONDAY_EVENING = line(listOf(DayOfWeek.MONDAY), "19:00", "21:00")
        val SATURDAY_MORNING = line(listOf(DayOfWeek.SATURDAY), "10:00", "12:00")
    }
}
