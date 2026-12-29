package core.it.coffeeChat.talkMenu

import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture
import core.it.support.DeploymentSqlSchema
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import java.sql.Statement
import java.time.Instant

/**
 * 커피챗 토크 메뉴 MySQL 통합 테스트의 스키마와 기초 데이터.
 *
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키와 CHECK 가 없다. 토크 메뉴·선택 기록 테이블을 배포 SQL 의 DDL 로
 * 다시 만들어 운영과 같은 구조(유니크·외래키 RESTRICT·CHECK)에서 선택·해제와 회원 영구 삭제를 검증한다.
 * 회원·신청은 [CoffeeChatRequestMySqlFixture] 를 그대로 쓴다(신청·회차 테이블도 배포 DDL).
 */
internal class CoffeeChatTalkMenuMySqlFixture(
    private val jdbc: JdbcTemplate,
) {
    val requests = CoffeeChatRequestMySqlFixture(jdbc)

    /** 배포 DDL 로 만드는 테이블을 다시 만든다. 클래스마다 한 번이면 된다. */
    fun recreateDeploymentTables() {
        // 선택 기록이 신청 테이블을 외래키로 가리킬 수 있으므로 신청 테이블을 다시 만들기 전에 먼저 지운다.
        TALK_MENU_TABLES.forEach { jdbc.execute("drop table if exists $it") }
        requests.recreateDeploymentTables()
        DeploymentSqlSchema.recreate(jdbc, TALK_MENU_SQL, TALK_MENU_TABLES)
    }

    /** 배포 SQL 을 테이블을 지우지 않고 한 번 더 실행한다(운영에서 같은 파일을 다시 적용한 상황). */
    fun reapplyDeploymentSql() {
        DeploymentSqlSchema.recreate(jdbc, TALK_MENU_SQL, emptyList())
    }

    /** 모든 행을 지우고 기수·역할·권한을 넣는다. 선택 기록은 신청과 메뉴를 참조하므로 가장 먼저 지운다. */
    fun reset() {
        (TALK_MENU_TABLES + PERMISSION_TABLES).forEach { jdbc.execute("delete from $it") }
        requests.reset()
        jdbc.update(
            "insert into permissions (permission_id, resource, action) " +
                "values (1, 'member', 'update'), (2, 'member', 'read')",
        )
        // 운영진·코어는 회원 수정 권한이 있고 디퍼는 조회 권한만 있다.
        jdbc.update(
            "insert into role_permissions (role_id, permission_id, granted_at) values " +
                "(?, 1, now(6)), (?, 2, now(6)), (?, 1, now(6)), (?, 2, now(6)), (?, 2, now(6))",
            CoffeeChatDeeperMySqlFixture.ORGANIZER,
            CoffeeChatDeeperMySqlFixture.ORGANIZER,
            CoffeeChatDeeperMySqlFixture.CORE,
            CoffeeChatDeeperMySqlFixture.CORE,
            CoffeeChatDeeperMySqlFixture.DEEPER,
        )
    }

    /** 현재 기수 활동 디퍼. */
    fun deeper(memberId: Long) = requests.deeper(memberId)

    /** 현재 기수 운영진. */
    fun organizer(memberId: Long) =
        requests.deepers.deeper(memberId, part = "SERVER", roleId = CoffeeChatDeeperMySqlFixture.ORGANIZER)

    /** 일정이 확정된 신청(약속)을 직접 넣는다. [status] 를 주면 그 상태의 신청이다. */
    fun appointment(
        requesterId: Long,
        receiverId: Long,
        status: String = "CONFIRMED",
        cohortId: Long = CoffeeChatDeeperMySqlFixture.CURRENT_COHORT,
        requestedAt: Instant = Instant.parse("2026-12-28T03:00:00Z"),
    ): Long =
        requests.request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = requestedAt,
            cohortId = cohortId,
        )

    /**
     * 서비스를 거치지 않고 메뉴 한 행을 넣는다. 다른 기수의 세트나 세트에서 내려간 메뉴, 제약을 어기는 행을 만들 때 쓴다.
     * [displayOrder] 가 null 이면 세트에서 내려간 메뉴다.
     */
    fun menu(
        cohortId: Long,
        content: String,
        displayOrder: Int?,
    ): Long {
        val keyHolder = GeneratedKeyHolder()
        jdbc.update(
            { connection ->
                connection
                    .prepareStatement(
                        "insert into coffee_chat_talk_menus " +
                            "(cohort_id, content, display_order, created_at, updated_at) " +
                            "values (?, ?, ?, '2026-12-01 00:00:00', '2026-12-01 00:00:00')",
                        Statement.RETURN_GENERATED_KEYS,
                    ).also { statement ->
                        statement.setLong(1, cohortId)
                        statement.setString(2, content)
                        statement.setObject(3, displayOrder)
                    }
            },
            keyHolder,
        )
        return requireNotNull(keyHolder.key).toLong()
    }

    /** [cohortId] 기수에 "[prefix]1" ~ "[prefix]9" 세트를 직접 넣고 자리 순서대로 메뉴 ID 를 돌려준다. */
    fun menuSet(
        cohortId: Long = CoffeeChatDeeperMySqlFixture.CURRENT_COHORT,
        prefix: String = "메뉴",
    ): List<Long> = (1..9).map { menu(cohortId, "$prefix$it", it) }

    /** 서비스를 거치지 않고 선택 기록 한 행을 넣는다. 제약은 그대로 걸린다. */
    fun selection(
        requestId: Long,
        memberId: Long,
        menuId: Long,
    ) {
        jdbc.update(
            "insert into coffee_chat_talk_menu_selections " +
                "(coffee_chat_request_id, member_id, coffee_chat_talk_menu_id, created_at) " +
                "values (?, ?, ?, '2026-12-01 00:00:00')",
            requestId,
            memberId,
            menuId,
        )
    }

    /** 한 기수의 메뉴 행 전부. "ID 자리 문구" 형식이고 ID 순서다. 내려간 메뉴의 자리는 null 이다. */
    fun menuRows(cohortId: Long = CoffeeChatDeeperMySqlFixture.CURRENT_COHORT): List<String> =
        jdbc.queryForList(
            "select concat(coffee_chat_talk_menu_id, ' ', ifnull(display_order, 'null'), ' ', content) " +
                "from coffee_chat_talk_menus where cohort_id = ? order by coffee_chat_talk_menu_id",
            String::class.java,
            cohortId,
        )

    /** 선택 기록 전부. "신청 회원 메뉴" 형식이다. */
    fun selectionRows(): List<String> =
        jdbc.queryForList(
            "select concat(coffee_chat_request_id, ' ', member_id, ' ', coffee_chat_talk_menu_id) " +
                "from coffee_chat_talk_menu_selections " +
                "order by coffee_chat_request_id, member_id, coffee_chat_talk_menu_id",
            String::class.java,
        )

    fun selectionCount(where: String = "1 = 1"): Int =
        count("select count(*) from coffee_chat_talk_menu_selections where $where")

    fun menuCount(where: String = "1 = 1"): Int = count("select count(*) from coffee_chat_talk_menus where $where")

    /** 부모가 없는 행 수: 신청·메뉴가 없는 선택 기록, 당사자가 아닌 회원의 선택 기록과 신청 쪽의 고아 행. */
    fun orphanRows(): Int =
        count(
            "select " +
                "(select count(*) from coffee_chat_talk_menu_selections s where not exists " +
                "(select 1 from coffee_chat_requests r where r.coffee_chat_request_id = s.coffee_chat_request_id " +
                "and s.member_id in (r.requester_member_id, r.receiver_member_id))) + " +
                "(select count(*) from coffee_chat_talk_menu_selections s where not exists " +
                "(select 1 from coffee_chat_talk_menus m " +
                "where m.coffee_chat_talk_menu_id = s.coffee_chat_talk_menu_id)) + " +
                "(select count(*) from coffee_chat_talk_menu_selections s where not exists " +
                "(select 1 from members m where m.member_id = s.member_id))",
        ) + requests.orphanRows()

    fun count(
        sql: String,
        vararg args: Any,
    ): Int = requests.count(sql, *args)

    companion object {
        const val TALK_MENU_SQL = "2612291900_coffee_chat_talk_menus.sql"

        /** 자식 테이블부터 지운다. */
        val TALK_MENU_TABLES = listOf("coffee_chat_talk_menu_selections", "coffee_chat_talk_menus")
        private val PERMISSION_TABLES = listOf("role_permissions", "permissions")

        /**
         * 이 테스트가 만든 외래키와 행을 치운다.
         *
         * 두 테이블은 지우지 않고 외래키만 없앤다. 회원 영구 삭제(MemberRepository.hardDeleteById)가 선택 기록 테이블을 직접
         * 지우므로, 테이블을 지우면 이미 떠 있는 다른 통합 테스트 컨텍스트(스키마를 다시 만들지 않는다)의 영구 삭제가 실패한다.
         * 외래키가 남아 있으면 뒤에 뜨는 컨텍스트의 Hibernate 스키마 재생성이 신청 테이블을 지우지 못하고,
         * 다른 컨텍스트의 영구 삭제가 선택 기록이 없는데도 외래키 검사를 타게 된다.
         * 테이블이 일부만 만들어진 상태(재생성 도중 실패)에서도 끝까지 돈다.
         */
        fun cleanUp(jdbc: JdbcTemplate) {
            TALK_MENU_TABLES.forEach { table ->
                val exists =
                    jdbc.queryForObject(
                        "select count(*) from information_schema.TABLES " +
                            "where TABLE_SCHEMA = database() and TABLE_NAME = ?",
                        Int::class.java,
                        table,
                    ) == 1
                if (!exists) return@forEach
                jdbc.execute("delete from $table")
                jdbc.queryForList(
                    "select CONSTRAINT_NAME from information_schema.REFERENTIAL_CONSTRAINTS " +
                        "where CONSTRAINT_SCHEMA = database() and TABLE_NAME = ?",
                    String::class.java,
                    table,
                ).forEach { foreignKey -> jdbc.execute("alter table `$table` drop foreign key `$foreignKey`") }
            }
            PERMISSION_TABLES.forEach { jdbc.execute("delete from $it") }
            CoffeeChatRequestMySqlFixture.cleanUp(jdbc)
        }
    }
}
