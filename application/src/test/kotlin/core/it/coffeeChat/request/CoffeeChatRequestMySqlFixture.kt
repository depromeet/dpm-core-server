package core.it.coffeeChat.request

import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture
import core.it.notification.InboxPushMySqlSchema
import core.it.support.DeploymentSqlSchema
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import java.sql.Statement
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 커피챗 신청 MySQL 통합 테스트의 스키마와 기초 데이터.
 *
 * 통합 테스트 스키마는 Hibernate 가 만들어 외래키와 CHECK 가 없다. 신청·회차 테이블을 배포 SQL 의 DDL 로 다시 만들고
 * 그 위에 응답용 컬럼을 더하는 배포 SQL(ALTER)을 적용해, 운영과 같은 구조(유니크·외래키 RESTRICT·CHECK)에서
 * 신청 생성·응답과 회원 영구 삭제를 검증한다.
 * 회원·명함·커피챗 설정은 [CoffeeChatDeeperMySqlFixture] 를 그대로 쓴다(명함·설정 테이블도 배포 DDL).
 */
internal class CoffeeChatRequestMySqlFixture(
    private val jdbc: JdbcTemplate,
) {
    val deepers = CoffeeChatDeeperMySqlFixture(jdbc)

    /** 배포 DDL 로 만드는 테이블을 다시 만든다. 클래스마다 한 번이면 된다. */
    fun recreateDeploymentTables() {
        deepers.recreateDeploymentTables()
        recreateRequestTablesWithoutResponseColumns()
        DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)
        DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)
        // 발송 작업은 알림 행이 지워질 때 외래키로 함께 지워진다. 회원 영구 삭제 뒤에 남는 행이 없는지 보려면 배포 DDL 이어야 한다.
        InboxPushMySqlSchema.recreate(jdbc)
    }

    /**
     * 응답용 컬럼을 더하는 스크립트를 적용하기 전의 구조(신청 생성까지만 배포된 상태)로 신청·회차 테이블을 다시 만든다.
     * 처리 기록 테이블은 지우기만 한다. 그 뒤의 스크립트([REMINDER_SQL])를 적용해야 다시 생긴다.
     */
    fun recreateRequestTablesWithoutResponseColumns() {
        DeploymentSqlSchema.recreate(jdbc, REQUEST_SQL, REQUEST_TABLES)
    }

    /** 두 배포 SQL 을 테이블을 지우지 않고 순서대로 한 번 더 실행한다(운영에서 같은 파일을 다시 적용한 상황). */
    fun reapplyDeploymentSql() {
        DeploymentSqlSchema.recreate(jdbc, REQUEST_SQL, emptyList())
        DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)
        DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)
    }

    /** 모든 행을 지우고 기수·역할·팀을 넣는다. 신청은 회원을 참조하므로 회원보다 먼저 지운다. */
    fun reset() {
        (PUSH_TABLES + REQUEST_TABLES + "inbox_notifications" + "notification_tokens")
            .forEach { jdbc.execute("delete from $it") }
        deepers.reset()
    }

    /** 현재 기수 활동 회원. 기본은 명함을 등록하고 커피챗을 열어 둔 상태(월요일 19:00 ~ 21:00)다. */
    fun deeper(
        memberId: Long,
        open: Boolean? = true,
        card: Boolean = true,
        part: String? = "SERVER",
    ) = deepers.deeper(memberId, part = part, open = open, card = card)

    /**
     * 서비스를 거치지 않고 신청과 1회차를 직접 넣는다. 과거의 거절·만료, 이전 기수의 신청, 기한이 지난 대기 신청처럼
     * 서비스로는 만들 수 없는 이력을 만들 때 쓴다. 후보 일시의 기본값은 2027-01-04(월) 19:00, 20:00 KST 다.
     * 확정 상태로 넣으면 첫 후보가 확정 일시가 된다(확정된 신청에는 확정 일시가 있어야 한다).
     * 신청자의 QA 여부는 서비스와 같이 넣는 시점의 가입 이메일로 정한다.
     */
    fun request(
        requesterId: Long,
        receiverId: Long,
        status: String = "PENDING",
        requestedAt: Instant,
        statusChangedAt: Instant = requestedAt,
        responseDueAt: Instant = requestedAt.plus(Duration.ofDays(7)),
        cohortId: Long = CoffeeChatDeeperMySqlFixture.CURRENT_COHORT,
        requestKey: String? = null,
        firstProposedAt: Instant = FIRST_PROPOSED_AT,
        secondProposedAt: Instant = SECOND_PROPOSED_AT,
        confirmedStartAt: Instant? = firstProposedAt.takeIf { status == "CONFIRMED" },
    ): Long {
        val sql =
            "insert into coffee_chat_requests (cohort_id, requester_member_id, receiver_member_id, status, " +
                "status_changed_at, story, place_name, place_address, place_map_url, open_chat_url, " +
                "current_round_no, response_due_at, request_key, requested_at, created_at, updated_at, " +
                "confirmed_start_at, requester_is_test_account) " +
                "values (?, ?, ?, ?, ?, '$SEED_STORY', '카페', '서울', 'https://naver.me/seed', " +
                "'$SEED_OPEN_CHAT_URL', 1, ?, ?, ?, ?, ?, ?, " +
                "(select lower(signup_email) like '%@dpm.test' from members where member_id = ?))"
        val arguments =
            listOf(
                cohortId,
                requesterId,
                receiverId,
                status,
                utc(statusChangedAt),
                utc(responseDueAt),
                requestKey,
                utc(requestedAt),
                utc(requestedAt),
                utc(statusChangedAt),
                confirmedStartAt?.let(::utc),
                requesterId,
            )
        // 풀에서 받는 연결이 호출마다 다를 수 있어 last_insert_id() 대신 생성 키를 같은 문에서 받는다.
        val keyHolder = GeneratedKeyHolder()
        jdbc.update(
            { connection ->
                connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).also { statement ->
                    arguments.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                }
            },
            keyHolder,
        )
        val requestId = requireNotNull(keyHolder.key).toLong()
        jdbc.update(
            "insert into coffee_chat_request_rounds (coffee_chat_request_id, round_no, proposer_member_id, " +
                "responder_member_id, first_proposed_at, second_proposed_at, response_due_at, created_at) " +
                "values (?, 1, ?, ?, ?, ?, ?, ?)",
            requestId,
            requesterId,
            receiverId,
            utc(firstProposedAt),
            utc(secondProposedAt),
            utc(responseDueAt),
            utc(requestedAt),
        )
        return requestId
    }

    /**
     * 서비스를 거치지 않고 상태를 바꾼다. 만료 배치처럼 아직 없는 변경이나, 응답 서비스와 무관한 이력을 만들 때 쓴다.
     * 확정으로 바꾸면 2027-01-04(월) 19:00 KST 가 확정 일시가 된다.
     */
    fun changeStatus(
        requestId: Long,
        status: String,
        changedAt: Instant,
        confirmedStartAt: Instant? = FIRST_PROPOSED_AT.takeIf { status == "CONFIRMED" },
    ) {
        jdbc.update(
            "update coffee_chat_requests set status = ?, status_changed_at = ?, updated_at = ?, " +
                "confirmed_start_at = ? where coffee_chat_request_id = ?",
            status,
            utc(changedAt),
            utc(changedAt),
            confirmedStartAt?.let(::utc),
            requestId,
        )
    }

    /** 신청 한 건의 컬럼 값을 문자열로 읽는다. 시각은 저장된 UTC 벽시계 값 그대로다(마이크로초까지). */
    fun requestRow(requestId: Long): Map<String, String?> =
        jdbc.queryForMap(
            "select status, " +
                "date_format(status_changed_at, '%Y-%m-%d %H:%i:%s.%f') as status_changed_at, " +
                "date_format(first_viewed_at, '%Y-%m-%d %H:%i:%s.%f') as first_viewed_at, " +
                "date_format(confirmed_start_at, '%Y-%m-%d %H:%i:%s.%f') as confirmed_start_at, " +
                "date_format(updated_at, '%Y-%m-%d %H:%i:%s.%f') as updated_at, " +
                "reject_reason, reject_reason_detail, current_round_no " +
                "from coffee_chat_requests where coffee_chat_request_id = ?",
            requestId,
        ).mapValues { it.value?.toString() }

    fun requestCount(where: String = "1 = 1"): Int = count("select count(*) from coffee_chat_requests where $where")

    fun roundCount(where: String = "1 = 1"): Int = count("select count(*) from coffee_chat_request_rounds where $where")

    fun notificationCount(where: String = "1 = 1"): Int = count("select count(*) from inbox_notifications where $where")

    fun reminderCount(where: String = "1 = 1"): Int =
        count("select count(*) from coffee_chat_request_reminders where $where")

    /** 푸시 발송 작업 수. 알림 행과 이어서 센다(조건은 n: 알림, d: 발송 작업 별칭으로 쓴다). */
    fun pushDeliveryCount(where: String = "1 = 1"): Int =
        count(
            "select count(*) from inbox_push_deliveries d " +
                "join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id where $where",
        )

    /** 서비스를 거치지 않고 처리 기록을 넣는다. */
    fun reminder(
        requestId: Long,
        kind: String,
        processedAt: Instant,
        roundNo: Int = 1,
    ) {
        jdbc.update(
            "insert into coffee_chat_request_reminders (coffee_chat_request_id, round_no, kind, processed_at) " +
                "values (?, ?, ?, ?)",
            requestId,
            roundNo,
            kind,
            utc(processedAt),
        )
    }

    /** 응답을 기다리는 보낸 신청 수(저장된 상태 기준). */
    fun sentPendingCount(requesterId: Long): Int =
        count(
            "select count(*) from coffee_chat_requests where requester_member_id = ? and status = 'PENDING'",
            requesterId,
        )

    /**
     * 부모가 없는 행 수: 신청 없는 처리 기록·회차, 알림 없는 발송 작업, 회원 없는 신청·알림·명함·커피챗 설정,
     * 설정 없는 가능한 시간, 명함 없는 관심사.
     */
    fun orphanRows(): Int =
        count(
            "select " +
                "(select count(*) from coffee_chat_request_reminders x where not exists " +
                "(select 1 from coffee_chat_requests q where q.coffee_chat_request_id = x.coffee_chat_request_id)) + " +
                "(select count(*) from inbox_push_deliveries d where not exists " +
                "(select 1 from inbox_notifications n where n.inbox_notification_id = d.inbox_notification_id)) + " +
                "(select count(*) from coffee_chat_request_rounds r where not exists " +
                "(select 1 from coffee_chat_requests q where q.coffee_chat_request_id = r.coffee_chat_request_id)) + " +
                "(select count(*) from coffee_chat_requests q where not exists " +
                "(select 1 from members m where m.member_id = q.requester_member_id) or not exists " +
                "(select 1 from members m where m.member_id = q.receiver_member_id)) + " +
                "(select count(*) from inbox_notifications n where not exists " +
                "(select 1 from members m where m.member_id = n.recipient_member_id)) + " +
                "(select count(*) from business_cards c where not exists " +
                "(select 1 from members m where m.member_id = c.member_id)) + " +
                "(select count(*) from business_card_interests i where not exists " +
                "(select 1 from business_cards c where c.business_card_id = i.business_card_id)) + " +
                "(select count(*) from coffee_chat_settings s where not exists " +
                "(select 1 from members m where m.member_id = s.member_id)) + " +
                "(select count(*) from coffee_chat_available_times t where not exists " +
                "(select 1 from coffee_chat_settings s where s.coffee_chat_setting_id = t.coffee_chat_setting_id))",
        )

    fun count(
        sql: String,
        vararg args: Any,
    ): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java, *args))

    /**
     * 회원 탈퇴가 회원 행에 남기는 변경(탈퇴 상태와 삭제 시각)만 적용한다. 회원 행은 남는다.
     * 트랜잭션 안에서 부르면 커밋할 때까지 그 회원 행을 잠근다. 기수 소속·역할 정리는 하지 않는다.
     */
    fun markWithdrawn(
        memberId: Long,
        at: Instant,
    ) {
        jdbc.update(
            "update members set status = 'WITHDRAWN', deleted_at = ?, updated_at = ? where member_id = ?",
            utc(at),
            utc(at),
            memberId,
        )
    }

    /** 운영 저장소와 같이 UTC 벽시계 값을 넣는다. 드라이버의 시간대 변환을 타지 않게 문자열로 넘긴다. */
    fun utc(instant: Instant): String = UTC_DATETIME.format(LocalDateTime.ofInstant(instant, ZoneOffset.UTC))

    companion object {
        const val REQUEST_SQL = "2612291500_create_coffee_chat_requests.sql"

        /** 열람 시각·확정 일시·거절 사유 컬럼을 더하는 스크립트. [REQUEST_SQL] 뒤에 적용한다. */
        const val RESPONSE_SQL = "2612291600_coffee_chat_request_responses.sql"

        /** 처리 기록 테이블과 주기 작업용 인덱스를 더하는 스크립트. [RESPONSE_SQL] 뒤에 적용한다. */
        const val REMINDER_SQL = "2612291700_coffee_chat_request_reminders.sql"

        /** [request] 로 넣는 신청의 이야기와 오픈채팅 링크. 응답과 알림에 새지 않는지 볼 때 쓴다. */
        const val SEED_STORY = "직접 넣은 이야기"
        const val SEED_OPEN_CHAT_URL = "https://open.kakao.com/o/seed"

        /** [request] 로 넣는 신청의 기본 후보 일시. 2027-01-04(월) 19:00, 20:00 KST. */
        val FIRST_PROPOSED_AT: Instant = Instant.parse("2027-01-04T10:00:00Z")
        val SECOND_PROPOSED_AT: Instant = Instant.parse("2027-01-04T11:00:00Z")

        private val UTC_DATETIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS")

        /** 자식 테이블부터 지운다. */
        val REQUEST_TABLES =
            listOf("coffee_chat_request_reminders", "coffee_chat_request_rounds", "coffee_chat_requests")

        /** 푸시 발송 작업 테이블. 자식 테이블부터다. */
        val PUSH_TABLES = InboxPushMySqlSchema.TABLES_IN_DROP_ORDER

        /**
         * 이 테스트가 만든 외래키와 행을 치운다.
         *
         * 신청·회차 테이블은 지우지 않고 외래키만 없앤다. 회원 영구 삭제(MemberRepository.hardDeleteById)가 신청 테이블을 직접
         * 읽으므로, 테이블을 지우면 이미 떠 있는 다른 통합 테스트 컨텍스트(스키마를 다시 만들지 않는다)의 영구 삭제가 실패한다.
         * 외래키가 남아 있으면 뒤에 뜨는 컨텍스트의 Hibernate 스키마 재생성이 members 와 신청 테이블을 지우지 못한다.
         * 테이블이 일부만 만들어진 상태(재생성 도중 실패)에서도 끝까지 돈다.
         */
        fun cleanUp(jdbc: JdbcTemplate) {
            (PUSH_TABLES + REQUEST_TABLES).forEach { table ->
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
            jdbc.execute("delete from inbox_notifications")
            CoffeeChatDeeperMySqlFixture.cleanUp(jdbc)
        }
    }
}
