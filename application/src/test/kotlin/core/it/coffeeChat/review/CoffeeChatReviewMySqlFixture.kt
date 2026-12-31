package core.it.coffeeChat.review

import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture
import core.it.support.DeploymentSqlSchema
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import java.sql.Statement
import java.time.Instant

/**
 * 커피챗 후기 MySQL 통합 테스트의 스키마와 기초 데이터.
 *
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키와 CHECK 가 없다. 후기·후기 키워드 테이블을 배포 SQL 의 DDL 로
 * 다시 만들어 운영과 같은 구조(유니크·외래키 RESTRICT·CHECK)에서 후기 작성과 회원 영구 삭제를 검증한다.
 * 회원·신청은 [CoffeeChatRequestMySqlFixture] 를 그대로 쓴다(신청·회차 테이블도 배포 DDL).
 */
internal class CoffeeChatReviewMySqlFixture(
    private val jdbc: JdbcTemplate,
) {
    val requests = CoffeeChatRequestMySqlFixture(jdbc)

    /** 배포 DDL 로 만드는 테이블을 다시 만든다. 클래스마다 한 번이면 된다. */
    fun recreateDeploymentTables() {
        // 후기가 신청 테이블을 외래키로 가리킬 수 있으므로 신청 테이블을 다시 만들기 전에 먼저 지운다.
        REVIEW_TABLES.forEach { jdbc.execute("drop table if exists $it") }
        requests.recreateDeploymentTables()
        DeploymentSqlSchema.recreate(jdbc, REVIEW_SQL, REVIEW_TABLES)
    }

    /** 배포 SQL 을 테이블을 지우지 않고 한 번 더 실행한다(운영에서 같은 파일을 다시 적용한 상황). */
    fun reapplyDeploymentSql() {
        DeploymentSqlSchema.recreate(jdbc, REVIEW_SQL, emptyList())
    }

    /** 모든 행을 지우고 기수·역할·팀을 넣는다. 후기는 신청을 참조하므로 가장 먼저 지운다. */
    fun reset() {
        REVIEW_TABLES.forEach { jdbc.execute("delete from $it") }
        requests.reset()
    }

    /** 현재 기수 활동 디퍼. */
    fun deeper(memberId: Long) = requests.deeper(memberId)

    /**
     * 일정이 확정된 신청(약속)을 직접 넣는다. 기본 약속 일시는 2027-01-04(월) 19:00 KST 다.
     * [status] 를 주면 그 상태의 신청이고, 확정이 아니면 확정 일시가 없다.
     */
    fun appointment(
        requesterId: Long,
        receiverId: Long,
        status: String = "CONFIRMED",
        meetingAt: Instant = MEETING_AT,
        cohortId: Long = CoffeeChatDeeperMySqlFixture.CURRENT_COHORT,
    ): Long =
        requests.request(
            cohortId = cohortId,
            requesterId = requesterId,
            receiverId = receiverId,
            status = status,
            requestedAt = REQUESTED_AT,
            firstProposedAt = meetingAt,
            secondProposedAt = meetingAt.plusSeconds(3600),
        )

    /**
     * 서비스를 거치지 않고 후기 한 행을 넣는다. 제약은 그대로 걸린다. 생성된 후기 ID 를 돌려준다.
     * 작성자의 QA 여부는 서비스와 같이 넣는 시점의 가입 이메일로 정한다. 회원 행이 없으면 일반 회원으로 넣는다.
     */
    fun review(
        requestId: Long,
        writerId: Long,
        type: String = "MET",
        comment: String? = null,
        keywords: List<String> = if (type == "MET") listOf("COMFORTABLE") else emptyList(),
    ): Long {
        val keyHolder = GeneratedKeyHolder()
        jdbc.update(
            { connection ->
                connection
                    .prepareStatement(
                        "insert into coffee_chat_reviews " +
                            "(coffee_chat_request_id, writer_member_id, review_type, comment_text, created_at, " +
                            "writer_is_test_account) values (?, ?, ?, ?, '2027-01-05 03:00:00', " +
                            "coalesce((select lower(signup_email) like '%@dpm.test' from members " +
                            "where member_id = ?), false))",
                        Statement.RETURN_GENERATED_KEYS,
                    ).also { statement ->
                        statement.setLong(1, requestId)
                        statement.setLong(2, writerId)
                        statement.setString(3, type)
                        statement.setString(4, comment)
                        statement.setLong(5, writerId)
                    }
            },
            keyHolder,
        )
        val reviewId = requireNotNull(keyHolder.key).toLong()
        keywords.forEach { keyword(reviewId, it) }
        return reviewId
    }

    /** 서비스를 거치지 않고 후기 키워드 한 행을 넣는다. */
    fun keyword(
        reviewId: Long,
        keyword: String,
    ) {
        jdbc.update(
            "insert into coffee_chat_review_keywords (coffee_chat_review_id, keyword) values (?, ?)",
            reviewId,
            keyword,
        )
    }

    /** 후기 전부. "신청 작성자 종류 [키워드,…] 한 줄 후기" 형식이고 신청·작성자 순서다. 키워드는 이름 순서다. */
    fun reviewRows(): List<String> =
        jdbc.queryForList(
            "select concat(v.coffee_chat_request_id, ' ', v.writer_member_id, ' ', v.review_type, ' [', " +
                "ifnull((select group_concat(k.keyword order by k.keyword) from coffee_chat_review_keywords k " +
                "where k.coffee_chat_review_id = v.coffee_chat_review_id), ''), '] ', " +
                "ifnull(v.comment_text, 'null')) " +
                "from coffee_chat_reviews v order by v.coffee_chat_request_id, v.writer_member_id",
            String::class.java,
        )

    /** 후기 한 건의 작성 시각. 저장된 UTC 벽시계 값 그대로다(마이크로초까지). */
    fun writtenAt(
        requestId: Long,
        writerId: Long,
    ): String =
        requireNotNull(
            jdbc.queryForObject(
                "select date_format(created_at, '%Y-%m-%d %H:%i:%s.%f') from coffee_chat_reviews " +
                    "where coffee_chat_request_id = ? and writer_member_id = ?",
                String::class.java,
                requestId,
                writerId,
            ),
        )

    fun reviewCount(where: String = "1 = 1"): Int = count("select count(*) from coffee_chat_reviews where $where")

    fun keywordCount(where: String = "1 = 1"): Int =
        count(
            "select count(*) from coffee_chat_review_keywords where $where",
        )

    /** 부모가 없는 행 수: 신청이 없거나 작성자가 그 신청의 당사자가 아닌 후기, 후기 없는 키워드, 신청 쪽의 고아 행. */
    fun orphanRows(): Int =
        count(
            "select " +
                "(select count(*) from coffee_chat_reviews v where not exists " +
                "(select 1 from coffee_chat_requests r where r.coffee_chat_request_id = v.coffee_chat_request_id " +
                "and v.writer_member_id in (r.requester_member_id, r.receiver_member_id))) + " +
                "(select count(*) from coffee_chat_reviews v where not exists " +
                "(select 1 from members m where m.member_id = v.writer_member_id)) + " +
                "(select count(*) from coffee_chat_review_keywords k where not exists " +
                "(select 1 from coffee_chat_reviews v where v.coffee_chat_review_id = k.coffee_chat_review_id))",
        ) + requests.orphanRows()

    fun count(
        sql: String,
        vararg args: Any,
    ): Int = requests.count(sql, *args)

    companion object {
        const val REVIEW_SQL = "2612292000_coffee_chat_reviews.sql"

        /** 2027-01-04(월) 19:00 KST. 작성 기간은 2027-01-05 00:00 KST 부터 2027-01-07 00:00 KST 직전까지다. */
        val MEETING_AT: Instant = Instant.parse("2027-01-04T10:00:00Z")
        val OPENS_AT: Instant = Instant.parse("2027-01-04T15:00:00Z")
        val CLOSES_AT: Instant = Instant.parse("2027-01-06T15:00:00Z")
        private val REQUESTED_AT: Instant = Instant.parse("2026-12-28T03:00:00Z")

        /** 자식 테이블부터 지운다. */
        val REVIEW_TABLES = listOf("coffee_chat_review_keywords", "coffee_chat_reviews")

        /**
         * 이 테스트가 만든 외래키와 행을 치운다.
         *
         * 두 테이블은 지우지 않고 외래키만 없앤다. 회원 영구 삭제(MemberRepository.hardDeleteById)가 후기 테이블을 직접
         * 지우므로, 테이블을 지우면 이미 떠 있는 다른 통합 테스트 컨텍스트(스키마를 다시 만들지 않는다)의 영구 삭제가 실패한다.
         * 외래키가 남아 있으면 뒤에 뜨는 컨텍스트의 Hibernate 스키마 재생성이 신청 테이블을 지우지 못하고,
         * 다른 컨텍스트의 영구 삭제가 후기가 없는데도 외래키 검사를 타게 된다.
         * 테이블이 일부만 만들어진 상태(재생성 도중 실패)에서도 끝까지 돈다.
         */
        fun cleanUp(jdbc: JdbcTemplate) {
            REVIEW_TABLES.forEach { table ->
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
            CoffeeChatRequestMySqlFixture.cleanUp(jdbc)
        }
    }
}
