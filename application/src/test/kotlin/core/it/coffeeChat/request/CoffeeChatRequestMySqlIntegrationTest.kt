package core.it.coffeeChat.request

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.deeper.application.service.CoffeeChatDeeperQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.REQUEST_KEY
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.cohort.port.outbound.CohortPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.NEXT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.jooq.Table
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.net.URLEncoder
import java.sql.SQLException
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 신청 생성을 실제 MySQL 에서 검증한다. 신청·회차·명함·커피챗 설정 테이블은 배포 SQL(db/pending)의 DDL 로 다시 만든 것이다.
 *
 * Fake 로는 볼 수 없는 것
 * - 신청과 1회차가 한 트랜잭션에서 UTC 시각으로 저장되고, 알림과 함께 롤백되는지
 * - 이력 조회 쿼리(보낸 신청, 현재 기수, 대기 전부 + 그 상대의 거절·만료)가 명함 화면과 신청 생성에서 같은 판정을 내는지
 * - 배포 DDL 의 유니크·외래키(RESTRICT)·CHECK 가 실제로 걸리는지, 엔티티와 컬럼이 일치하는지
 * - 회원 영구 삭제가 외래키에 막히지 않고 그 회원의 신청·회차만 지우는지
 *
 * 동시 요청의 순서와 교착은 [CoffeeChatRequestConcurrencyMySqlIntegrationTest] 가 본다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class CoffeeChatRequestMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatRequestCommandService

    @Autowired lateinit var deeperQueries: CoffeeChatDeeperQueryService

    @Autowired lateinit var eligibilityChecker: CoffeeChatRequestEligibilityChecker

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var cohorts: CohortPersistencePort

    @Autowired lateinit var requestPort: CoffeeChatRequestPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture

    private val requester = MemberId(1)
    private val target = MemberId(2)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatRequestMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..6L).forEach { fixture.deeper(it) }
    }

    @Test
    fun `테스트 스키마의 신청과 회차 테이블은 배포 DDL 의 외래키와 유니크와 CHECK 를 갖는다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.CONSTRAINT_NAME, rc.TABLE_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds')",
            )
        assertThat(foreignKeys.map { row -> listOf("CONSTRAINT_NAME", "TABLE_NAME", "REFERENCED_TABLE_NAME").map { row[it].toString() } })
            .containsExactlyInAnyOrder(
                listOf("fk_coffee_chat_request_rounds_request", "coffee_chat_request_rounds", "coffee_chat_requests"),
                listOf("fk_coffee_chat_requests_receiver", "coffee_chat_requests", "members"),
                listOf("fk_coffee_chat_requests_requester", "coffee_chat_requests", "members"),
            )
        // 회원이나 신청을 지울 때 딸린 행이 조용히 함께 지워지지 않는다. MySQL 은 ON DELETE 를 적지 않으면 NO ACTION(= RESTRICT)으로 보고한다.
        assertThat(foreignKeys.map { it["DELETE_RULE"].toString() }).allMatch { it == "NO ACTION" || it == "RESTRICT" }

        val indexes =
            jdbc.queryForList(
                "select concat(TABLE_NAME, ':', INDEX_NAME, ':', NON_UNIQUE, ':', group_concat(COLUMN_NAME order by SEQ_IN_INDEX)) " +
                    "from information_schema.STATISTICS where TABLE_SCHEMA = database() " +
                    "and TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds') " +
                    "group by TABLE_NAME, INDEX_NAME, NON_UNIQUE",
                String::class.java,
            )
        // 외래키 컬럼은 모두 아래 인덱스의 맨 앞 컬럼이라 MySQL 이 외래키용 인덱스를 따로 만들지 않는다.
        assertThat(indexes).containsExactlyInAnyOrder(
            "coffee_chat_request_rounds:PRIMARY:0:coffee_chat_request_round_id",
            "coffee_chat_request_rounds:uk_coffee_chat_request_rounds_request_round:0:coffee_chat_request_id,round_no",
            "coffee_chat_requests:idx_coffee_chat_requests_receiver_cohort_status:1:receiver_member_id,cohort_id,status",
            // 수락 직전의 일정 충돌 검사가 두 참여자의 확정 약속을 방향별로 읽는다.
            "coffee_chat_requests:idx_coffee_chat_requests_receiver_confirmed_start:1:receiver_member_id,confirmed_start_at",
            "coffee_chat_requests:idx_coffee_chat_requests_requester_confirmed_start:1:requester_member_id,confirmed_start_at",
            // 이력 판정은 기수로 거르지 않는다. 신청자 인덱스에 cohort_id 가 없다.
            "coffee_chat_requests:idx_coffee_chat_requests_requester_status_receiver:1:" +
                "requester_member_id,status,receiver_member_id",
            // 주기 작업(만료 전환, 안내·리마인드)이 회원과 무관하게 상태와 시각으로 읽는다.
            "coffee_chat_requests:idx_coffee_chat_requests_status_confirmed_start:1:status,confirmed_start_at",
            "coffee_chat_requests:idx_coffee_chat_requests_status_response_due:1:status,response_due_at",
            "coffee_chat_requests:PRIMARY:0:coffee_chat_request_id",
            "coffee_chat_requests:uk_coffee_chat_requests_requester_request_key:0:requester_member_id,request_key",
        )

        val checks =
            jdbc.queryForList(
                "select CONSTRAINT_NAME from information_schema.TABLE_CONSTRAINTS where CONSTRAINT_SCHEMA = database() " +
                    "and TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds') and CONSTRAINT_TYPE = 'CHECK' " +
                    "and ENFORCED = 'YES'",
                String::class.java,
            )
        assertThat(checks).containsExactlyInAnyOrder(
            "chk_coffee_chat_request_rounds_members",
            "chk_coffee_chat_request_rounds_round_no",
            "chk_coffee_chat_request_rounds_times",
            "chk_coffee_chat_requests_confirmed_start",
            "chk_coffee_chat_requests_members",
            "chk_coffee_chat_requests_reject_detail",
            "chk_coffee_chat_requests_round_no",
        )
    }

    @Test
    fun `엔티티로 만든 테이블 정의와 배포 SQL 의 컬럼 이름과 타입과 NULL 허용이 일치한다`() {
        // jOOQ 테이블은 JPA 엔티티에서 생성된다. 엔티티와 배포 SQL 이 어긋나면 운영에서만 저장이 실패한다.
        val requests = jooqTable("CoffeeChatRequests")
        val rounds = jooqTable("CoffeeChatRequestRounds")
        listOf(requests, rounds).forEach { table ->
            val fromEntity =
                table.fields().associate { field ->
                    val type = field.dataType
                    val columnType =
                        when {
                            type.isString -> "varchar(${type.length()})"
                            type.isDateTime -> "datetime(${type.precision()})"
                            type.type == Long::class.javaObjectType -> "bigint"
                            type.type == Int::class.javaObjectType -> "int"
                            type.type == Boolean::class.javaObjectType -> "bit(1)"
                            else -> error("예상하지 못한 컬럼 타입: ${field.name} $type")
                        }
                    field.name.lowercase() to "$columnType ${if (type.nullable()) "NULL" else "NOT NULL"}"
                }
            val fromDeploymentSql =
                jdbc.queryForList(
                    "select COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE from information_schema.COLUMNS " +
                        "where TABLE_SCHEMA = database() and TABLE_NAME = ?",
                    table.name.lowercase(),
                ).associate { row ->
                    row["COLUMN_NAME"].toString() to
                        "${row["COLUMN_TYPE"]} ${if (row["IS_NULLABLE"] == "YES") "NULL" else "NOT NULL"}"
                }

            assertThat(fromDeploymentSql).describedAs(table.name).containsExactlyInAnyOrderEntriesOf(fromEntity)
        }
        // 신청 생성 스크립트의 18개에 응답 스크립트가 더한 4개(열람 시각, 확정 일시, 거절 사유, 거절 사유 글).
        assertThat(requests.fields()).hasSize(22)
        assertThat(rounds.fields()).hasSize(9)
    }

    @Test
    fun `배포 SQL 은 두 번 더 적용해도 오류 없이 구조와 데이터를 그대로 둔다`() {
        service.create(requester, body(requestKey = REQUEST_KEY))
        val structureBefore = structure()

        repeat(2) { fixture.reapplyDeploymentSql() }

        assertThat(structure()).isEqualTo(structureBefore)
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        // 다시 적용한 뒤에도 제약이 그대로 걸린다.
        assertThatThrownBy { jdbc.update("delete from members where member_id = 2") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `신청하면 신청과 1회차가 현재 기수와 UTC 시각으로 저장된다`() {
        val result = service.create(requester, body(requestKey = REQUEST_KEY.uppercase()))

        assertThat(result.created).isTrue()
        val request = jdbc.queryForMap("select * from coffee_chat_requests")
        assertThat(request["coffee_chat_request_id"]).isEqualTo(result.response.requestId)
        assertThat(request["cohort_id"]).isEqualTo(CURRENT_COHORT)
        assertThat(request["requester_member_id"]).isEqualTo(1L)
        assertThat(request["receiver_member_id"]).isEqualTo(2L)
        assertThat(request["status"]).isEqualTo("PENDING")
        assertThat(request["story"]).isEqualTo(STORY)
        assertThat(request["place_name"]).isEqualTo(PLACE_NAME)
        assertThat(request["place_address"]).isEqualTo(PLACE_ADDRESS)
        assertThat(request["place_map_url"]).isEqualTo(PLACE_MAP_URL)
        assertThat(request["open_chat_url"]).isEqualTo(OPEN_CHAT_URL)
        assertThat(request["current_round_no"]).isEqualTo(1)
        // 요청 키는 소문자로 맞춰 저장한다.
        assertThat(request["request_key"]).isEqualTo(REQUEST_KEY)
        assertThat(
            jdbc.queryForObject(
                "select concat_ws('|', requested_at, status_changed_at, response_due_at, created_at, updated_at) from coffee_chat_requests",
                String::class.java,
            ),
        ).isEqualTo(
            listOf(
                "2026-12-29 03:00:00.000000",
                "2026-12-29 03:00:00.000000",
                "2027-01-05 03:00:00.000000",
                "2026-12-29 03:00:00.000000",
                "2026-12-29 03:00:00.000000",
            ).joinToString("|"),
        )

        val round = jdbc.queryForMap("select * from coffee_chat_request_rounds")
        assertThat(round["coffee_chat_request_id"]).isEqualTo(result.response.requestId)
        assertThat(round["round_no"]).isEqualTo(1)
        assertThat(round["proposer_member_id"]).isEqualTo(1L)
        assertThat(round["responder_member_id"]).isEqualTo(2L)
        // 2027-01-04(월) 19:00, 20:00 KST 는 UTC 10:00, 11:00 이다. 응답 기한은 신청 시각 + 7일.
        assertThat(
            jdbc.queryForObject(
                "select concat_ws('|', first_proposed_at, second_proposed_at, response_due_at, created_at) from coffee_chat_request_rounds",
                String::class.java,
            ),
        ).isEqualTo(
            "2027-01-04 10:00:00.000000|2027-01-04 11:00:00.000000|2027-01-05 03:00:00.000000|2026-12-29 03:00:00.000000",
        )

        val response = result.response
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(response.requestedAt).isEqualTo(NOW)
        assertThat(response.responseDueAt).isEqualTo(NOW.plus(Duration.ofDays(7)))
        assertThat(response.receiver.memberId).isEqualTo(2L)
        assertThat(response.receiver.name).isEqualTo("디퍼2")
    }

    @Test
    fun `신청자의 QA 여부는 신청할 때의 가입 이메일로 저장되고 표시용 이메일과 상대의 QA 여부는 보지 않는다`() {
        // 1번은 가입 이메일만 QA 주소(대문자), 3번은 표시용 이메일만 QA 주소다.
        jdbc.update("update members set signup_email = 'QA1@DPM.TEST', email = 'one@example.com' where member_id = 1")
        jdbc.update("update members set signup_email = 'three@example.com', email = 'qa3@dpm.test' where member_id = 3")

        val fromTestAccount = service.create(requester, body(receiverMemberId = 4))
        val fromMember = service.create(MemberId(3), body(receiverMemberId = 4))
        jdbc.update("update members set signup_email = 'qa4@dpm.test' where member_id = 4")
        val toTestAccount = service.create(MemberId(5), body(receiverMemberId = 4))

        assertThat(requesterIsTestAccount(fromTestAccount.response.requestId)).isTrue()
        assertThat(requesterIsTestAccount(fromMember.response.requestId)).isFalse()
        assertThat(requesterIsTestAccount(toTestAccount.response.requestId)).isFalse()
        assertThat(mapper.writeValueAsString(fromTestAccount)).doesNotContainIgnoringCase("testAccount", "dpm.test")
    }

    @Test
    fun `가입 이메일이 바뀐 뒤 같은 요청 키로 다시 보내도 신청할 때의 QA 여부가 그대로 남는다`() {
        jdbc.update("update members set signup_email = 'qa1@dpm.test' where member_id = 1")
        val created = service.create(requester, body(requestKey = REQUEST_KEY))
        jdbc.update("update members set signup_email = 'one@example.com' where member_id = 1")

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(created.response)
        assertThat(requesterIsTestAccount(created.response.requestId)).isTrue()
    }

    @Test
    fun `QA 여부를 정하지 않은 신청은 일반 회원의 신청으로 저장되지 않고 실패한다`() {
        val requestId = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW)
        val columns =
            jdbc.queryForList(
                "select COLUMN_NAME from information_schema.COLUMNS where TABLE_SCHEMA = database() " +
                    "and TABLE_NAME = 'coffee_chat_requests' " +
                    "and COLUMN_NAME not in ('coffee_chat_request_id', 'requester_is_test_account')",
                String::class.java,
            ).joinToString()

        assertThatThrownBy {
            jdbc.update(
                "insert into coffee_chat_requests ($columns) " +
                    "select $columns from coffee_chat_requests where coffee_chat_request_id = ?",
                requestId,
            )
        }.isInstanceOf(DataAccessException::class.java).hasMessageContaining("requester_is_test_account")
        assertThat(fixture.requestCount()).isEqualTo(1)
    }

    @Test
    fun `마이크로초보다 작은 시각은 버리고 저장해 응답과 재조회 값이 같다`() {
        clock.now = Instant.parse("2026-12-29T03:00:00.123456789Z")

        val created = service.create(requester, body(requestKey = REQUEST_KEY))
        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

        assertThat(created.response.requestedAt).isEqualTo(Instant.parse("2026-12-29T03:00:00.123456Z"))
        assertThat(created.response.responseDueAt).isEqualTo(Instant.parse("2027-01-05T03:00:00.123456Z"))
        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(created.response)
    }

    @Test
    fun `신청하면 두 사람의 알림함에 한 건씩 기록되고 응답과 알림 어디에도 링크와 이야기가 없다`() {
        val result = service.create(requester, body())

        val notifications =
            jdbc.queryForList(
                "select recipient_member_id, area, type, category, target_type, target_id, title, body, payload, " +
                    "dedup_key, push_requested, cast(occurred_at as char) as occurred, read_at " +
                    "from inbox_notifications order by recipient_member_id",
            )
        assertThat(notifications).hasSize(2)
        val (sent, received) = notifications
        assertThat(sent["recipient_member_id"]).isEqualTo(1L)
        assertThat(sent["type"]).isEqualTo("REQUEST_SENT")
        assertThat(sent["category"]).isEqualTo("SENT")
        assertThat(mapper.readTree(sent["payload"].toString())["counterpartMemberId"].asText()).isEqualTo("2")
        assertThat(received["recipient_member_id"]).isEqualTo(2L)
        assertThat(received["type"]).isEqualTo("REQUEST_RECEIVED")
        assertThat(received["category"]).isEqualTo("RECEIVED")
        assertThat(mapper.readTree(received["payload"].toString())["counterpartMemberId"].asText()).isEqualTo("1")
        notifications.forEach { row ->
            assertThat(row["area"]).isEqualTo("COFFEE_CHAT")
            assertThat(row["target_type"]).isEqualTo("COFFEE_CHAT_REQUEST")
            assertThat(row["target_id"]).isEqualTo(result.response.requestId)
            assertThat(row["dedup_key"]).isEqualTo("coffee-chat:request:${result.response.requestId}:requested")
            assertThat(row["occurred"]).isEqualTo("2026-12-29 03:00:00.000000")
            assertThat(row["read_at"]).isNull()
            // OS 푸시는 받은 회원의 "신청 도착"에만 붙는다.
            assertThat(row["push_requested"]).isEqualTo(row["type"] == "REQUEST_RECEIVED")
            // 알림의 모든 컬럼에 오픈채팅 링크·이야기 원문·장소가 없다.
            val text = row.values.joinToString("\n")
            assertThat(text).doesNotContain("open.kakao", "sAbCdEfg", "://", STORY, "이야기 나누고", PLACE_NAME, PLACE_ADDRESS)
        }

        // 생성 응답을 JSON 으로 바꿔도 오픈채팅 링크가 없다. 저장은 되어 있다.
        val json = mapper.writeValueAsString(result.response)
        assertThat(json).contains(STORY).doesNotContain("open.kakao", "sAbCdEfg", "openChatUrl")
        assertThat(jdbc.queryForObject("select open_chat_url from coffee_chat_requests", String::class.java)).isEqualTo(OPEN_CHAT_URL)
    }

    @Test
    fun `신청을 감싼 트랜잭션이 롤백되면 신청과 회차와 알림이 모두 남지 않는다`() {
        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                val result = service.create(requester, body(requestKey = REQUEST_KEY))
                // 같은 트랜잭션 안에서는 신청과 알림이 함께 보인다.
                assertThat(result.created).isTrue()
                assertThat(fixture.requestCount()).isEqualTo(1)
                assertThat(fixture.roundCount()).isEqualTo(1)
                assertThat(fixture.notificationCount()).isEqualTo(2)
                throw IllegalStateException("신청 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
        // 롤백된 요청 키는 남지 않아 같은 키로 다시 보내면 새로 만들어진다.
        assertThat(service.create(requester, body(requestKey = REQUEST_KEY)).created).isTrue()
    }

    @Test
    fun `거절된 신청은 아무것도 남기지 않는다`() {
        fixture.deeper(7, open = false)

        assertCode("COFFEE_CHAT_REQUEST-409-01") { service.create(requester, body(receiverMemberId = 7)) }
        assertCode("COFFEE_CHAT_REQUEST-409-05") { service.create(requester, body(firstProposedAt = "2027-01-05T19:00:00+09:00")) }
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(requester, body(receiverMemberId = 999)) }
        assertCode("COFFEE_CHAT_REQUEST-400-10") { service.create(requester, body(receiverMemberId = 1)) }
        assertCode("COFFEE_CHAT_REQUEST-400-08") {
            service.create(requester, body(openChatUrl = "https://open.kakao.com.evil.com/o/sAbCdEfg"))
        }

        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    @Test
    fun `현재 기수 활동 회원이 아닌 신청자와 상대는 걸러진다`() {
        // 이전 기수에만 소속된 회원, 소프트 삭제된 회원, 탈퇴 회원
        fixture.deepers.member(10, part = "SERVER")
        fixture.deepers.join(10, PREVIOUS_COHORT)
        fixture.deepers.member(11, part = "SERVER", deleted = true)
        fixture.deepers.join(11, CURRENT_COHORT)
        fixture.deepers.member(12, part = "SERVER", status = "WITHDRAWN")
        fixture.deepers.join(12, CURRENT_COHORT)
        // 현재 기수 소속이지만 활동 정지
        fixture.deepers.member(13, part = "SERVER")
        fixture.deepers.join(13, CURRENT_COHORT, activity = "SUSPENDED")

        listOf(10L, 11L, 12L, 13L, 999L).forEach { memberId ->
            assertCode("MEMBER-404-04", "신청자 $memberId") { service.create(MemberId(memberId), body()) }
        }
        listOf(10L, 11L, 12L, 13L, 999L).forEach { memberId ->
            assertCode("COFFEE_CHAT_REQUEST-404-01", "상대 $memberId") { service.create(requester, body(receiverMemberId = memberId)) }
        }
        assertThat(fixture.requestCount()).isZero()
    }

    @Test
    fun `명함을 등록하지 않은 상대는 열어 두었어도 신청할 수 없고 아무 행도 남지 않으며 명함을 등록하면 신청할 수 있다`() {
        // 명함 없이 열 수 없게 되기 전에 만들어진 설정 행: 열림, 가능한 시간 있음, 명함 없음.
        fixture.deeper(7, card = false)
        assertThat(fixture.count("select count(*) from coffee_chat_settings where member_id = 7 and is_open = true")).isEqualTo(1)
        assertThat(fixture.count("select count(*) from business_cards where member_id = 7")).isZero()

        // 자격 판정과 신청 생성이 같은 사유다. 회원 ID 를 직접 적어 보내도 "신청할 수 없는 상대"다.
        assertThat(eligibilityChecker.check(requester, MemberId(7)).blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(requester, body(receiverMemberId = 7)) }
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(requester, body(receiverMemberId = 7, requestKey = REQUEST_KEY)) }
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()

        fixture.deepers.card(7)

        assertThat(eligibilityChecker.check(requester, MemberId(7)).isRequestable).isTrue()
        assertThat(service.create(requester, body(receiverMemberId = 7, requestKey = REQUEST_KEY)).created).isTrue()
        assertThat(fixture.requestCount("receiver_member_id = 7")).isEqualTo(1)
    }

    @Test
    fun `명함을 등록하지 않은 신청자는 409-15 로 거절되고 디퍼 명함 상세도 같은 사유이며 아무 행도 남지 않는다`() {
        fixture.deeper(7, card = false)
        val noCard = MemberId(7)
        val eligibility = { deeperQueries.getDeeperCard(noCard, target).requestEligibility }

        // 명함이 없어도 상대의 명함 상세는 볼 수 있다. 신청 가능 여부만 막힌다.
        assertThat(eligibility().requestable).isFalse()
        assertThat(eligibility().blockReason).isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
        assertCode("COFFEE_CHAT_REQUEST-409-15") { service.create(noCard, body()) }
        assertCode("COFFEE_CHAT_REQUEST-409-15") { service.create(noCard, body(requestKey = REQUEST_KEY)) }
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()

        fixture.deepers.card(7)

        assertThat(eligibility().requestable).isTrue()
        assertThat(service.create(noCard, body(requestKey = REQUEST_KEY)).created).isTrue()
        assertThat(fixture.requestCount("requester_member_id = 7")).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `후보 일시가 신청자나 상대의 확정된 약속과 시작 시각이 같으면 409-16 이고 아무 행도 남지 않는다`() {
        // 신청자(1)와 상대(2)가 각각 다른 신청의 신청자·받은 회원으로 확정해 둔 경우를, 첫째 후보와 겹칠 때와 둘째 후보만 겹칠 때로 본다.
        listOf(1L to 4L, 4L to 1L, 2L to 5L, 5L to 2L).forEach { (otherRequester, otherReceiver) ->
            listOf(CoffeeChatRequestMySqlFixture.FIRST_PROPOSED_AT, CoffeeChatRequestMySqlFixture.SECOND_PROPOSED_AT).forEach { confirmedAt ->
                val description = "$otherRequester -> $otherReceiver, $confirmedAt"
                fixture.reset()
                (1L..6L).forEach { fixture.deeper(it) }
                fixture.request(
                    requesterId = otherRequester,
                    receiverId = otherReceiver,
                    status = "CONFIRMED",
                    requestedAt = NOW.minusSeconds(120),
                    confirmedStartAt = confirmedAt,
                )

                assertCode("COFFEE_CHAT_REQUEST-409-16", description) { service.create(requester, body(requestKey = REQUEST_KEY)) }

                assertThat(fixture.requestCount()).describedAs(description).isEqualTo(1)
                assertThat(fixture.roundCount()).describedAs(description).isEqualTo(1)
                assertThat(fixture.notificationCount()).describedAs(description).isZero()
                // 겹치지 않는 후보 일시로 바꾸면 만들어진다.
                val moved = body(firstProposedAt = "2027-01-04T19:30:00+09:00", secondProposedAt = "2027-01-04T20:30:00+09:00")
                assertThat(service.create(requester, moved).created).describedAs(description).isTrue()
            }
        }
    }

    @Test
    fun `확정되지 않은 신청의 후보 일시와 시작 시각이 다른 확정 약속과 두 사람과 무관한 확정 약속은 신청을 막지 않는다`() {
        (7L..9L).forEach { fixture.deeper(it) }
        // 같은 후보 일시(월요일 19:00, 20:00)를 가진 대기·거절·철회·만료 신청. 확정된 약속이 아니다.
        fixture.request(requesterId = 3, receiverId = 2, requestedAt = NOW)
        fixture.request(requesterId = 4, receiverId = 2, status = "REJECTED", requestedAt = NOW)
        fixture.request(requesterId = 5, receiverId = 1, status = "WITHDRAWN", requestedAt = NOW)
        fixture.request(requesterId = 6, receiverId = 1, status = "EXPIRED", requestedAt = NOW.minus(Duration.ofDays(8)))
        // 신청자와 상대의 확정 약속이지만 시작 시각이 30분 다르다.
        fixture.request(requesterId = 1, receiverId = 7, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = CoffeeChatRequestMySqlFixture.FIRST_PROPOSED_AT.plusSeconds(1800))
        fixture.request(requesterId = 8, receiverId = 2, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = CoffeeChatRequestMySqlFixture.SECOND_PROPOSED_AT.plusSeconds(1800))
        // 같은 시작 시각이지만 두 사람과 무관한 확정 약속.
        fixture.request(requesterId = 8, receiverId = 9, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = CoffeeChatRequestMySqlFixture.FIRST_PROPOSED_AT)
        val before = fixture.requestCount()

        assertThat(service.create(requester, body()).created).isTrue()

        assertThat(fixture.requestCount()).isEqualTo(before + 1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `활성 기수가 없으면 번호가 가장 큰 기수에 자격이 남아 있어도 신청을 만들지 않고 아무 행도 남지 않는다`() {
        // 기수 행과 회원의 19기 활동 자격·명함·열린 설정은 그대로 두고 활성 기수만 없앤다.
        jdbc.update("update cohorts set is_active = false")

        assertCode("COHORT-404-1") { service.create(requester, body()) }
        assertCode("COHORT-404-1") { service.create(requester, body(requestKey = REQUEST_KEY)) }
        assertCode("COHORT-404-1") { eligibilityChecker.check(requester, target) }
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()

        fixture.deepers.activateCohort(CURRENT_COHORT)

        val created = service.create(requester, body(requestKey = REQUEST_KEY))
        assertThat(created.created).isTrue()
        assertThat(fixture.requestCount("cohort_id = $CURRENT_COHORT")).isEqualTo(1)
    }

    @Test
    fun `같은 요청 키의 재전송은 그 사이 명함이 없어졌거나 상대가 닫았거나 활성 기수가 없어져도 처음 신청을 돌려준다`() {
        val created = service.create(requester, body(requestKey = REQUEST_KEY))
        // 명함을 지우는 API 는 없다. 조건이 달라진 상황을 만들려고 직접 지운다.
        jdbc.update(
            "delete from business_card_interests where business_card_id in " +
                "(select business_card_id from business_cards where member_id in (1, 2))",
        )
        jdbc.update("delete from business_cards where member_id in (1, 2)")
        jdbc.update("update coffee_chat_settings set is_open = false where member_id = 2")
        jdbc.update("update cohorts set is_active = false")

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))

        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(created.response)
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)

        // 같은 조건에서 새 신청은 만들어지지 않는다.
        assertCode("COHORT-404-1") { service.create(requester, body(receiverMemberId = 3)) }
        fixture.deepers.activateCohort(CURRENT_COHORT)
        assertCode("COFFEE_CHAT_REQUEST-409-15") { service.create(requester, body(receiverMemberId = 3)) }
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(MemberId(3), body(receiverMemberId = 2)) }
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `같은 요청 키와 같은 내용의 재전송은 상태가 바뀐 뒤에도 처음 신청을 돌려주고 내용이 다르면 409 다`() {
        val created = service.create(requester, body(requestKey = REQUEST_KEY))

        val replayed = service.create(requester, body(requestKey = REQUEST_KEY))
        assertThat(replayed.created).isFalse()
        assertThat(replayed.response).isEqualTo(created.response)
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)

        // 상대가 거절했고, 후보 일시가 지났고, 상대가 자격을 잃었어도 같은 신청을 돌려준다.
        fixture.changeStatus(created.response.requestId, "REJECTED", NOW.plusSeconds(60))
        clock.now = Instant.parse("2027-02-01T00:00:00Z")
        jdbc.update("update member_cohort_activities set status = 'SUSPENDED' where member_id = 2")
        val afterRejected = service.create(requester, body(requestKey = REQUEST_KEY))
        assertThat(afterRejected.created).isFalse()
        assertThat(afterRejected.response.requestId).isEqualTo(created.response.requestId)
        assertThat(afterRejected.response.status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(afterRejected.response.copy(status = CoffeeChatRequestStatus.PENDING)).isEqualTo(created.response)

        listOf(
            body(requestKey = REQUEST_KEY, story = "다른 이야기"),
            body(requestKey = REQUEST_KEY, receiverMemberId = 3),
            // 같은 키로 회원 행이 없는 상대를 적어 보내도 "상대 없음"(404)이 아니라 "키 재사용"(409)이다.
            body(requestKey = REQUEST_KEY, receiverMemberId = 999),
            body(requestKey = REQUEST_KEY, firstProposedAt = MONDAY_20, secondProposedAt = MONDAY_19),
            body(requestKey = REQUEST_KEY, placeName = "다른 카페"),
            body(requestKey = REQUEST_KEY, openChatUrl = "https://open.kakao.com/o/other"),
        ).forEach { request -> assertCode("COFFEE_CHAT_REQUEST-409-06") { service.create(requester, request) } }
        // 그 키로 만든 신청이 없는 회원이 같은 요청을 보내면 없는 상대는 그대로 404 다.
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(MemberId(3), body(requestKey = REQUEST_KEY, receiverMemberId = 999)) }
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `요청 키는 신청자마다 따로이고 같은 신청자의 같은 키는 DB 유니크 제약으로도 한 건이다`() {
        service.create(requester, body(requestKey = REQUEST_KEY))
        // 다른 회원은 같은 키로 자기 신청을 만들 수 있다.
        assertThat(service.create(target, body(receiverMemberId = 1, requestKey = REQUEST_KEY)).created).isTrue()

        assertThatThrownBy { fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW, requestKey = REQUEST_KEY) }
            .isInstanceOf(DuplicateKeyException::class.java)
        // 키가 없는 신청은 여러 건 있을 수 있다.
        fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW)
        fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW)
        assertThat(fixture.requestCount("requester_member_id = 1 and request_key is null")).isEqualTo(2)
    }

    @Test
    fun `응답을 기다리는 보낸 신청은 3건까지이고 받은 신청과 확정된 신청은 세지 않는다`() {
        // 받은 대기 신청 3건과 확정된 보낸 신청은 한도와 무관하다.
        // 확정된 약속의 시작 시각은 새 후보 일시와 다르게 둔다. 같은 시작 시각이면 한도가 아니라 일정 충돌(409-16)로 막힌다.
        (3L..5L).forEach { fixture.request(requesterId = it, receiverId = 1, requestedAt = NOW.minusSeconds(60)) }
        fixture.request(
            requesterId = 1,
            receiverId = 6,
            status = "CONFIRMED",
            requestedAt = NOW.minusSeconds(60),
            confirmedStartAt = CoffeeChatRequestMySqlFixture.FIRST_PROPOSED_AT.plus(Duration.ofDays(7)),
        )

        (2L..4L).forEach { assertThat(service.create(requester, body(receiverMemberId = it)).created).isTrue() }
        assertCode("COFFEE_CHAT_REQUEST-409-02") { service.create(requester, body(receiverMemberId = 5)) }
        assertThat(eligibilityChecker.check(requester, MemberId(5)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED)
        assertThat(fixture.sentPendingCount(1)).isEqualTo(3)

        // 한 건이 확정되면 다시 한 건을 보낼 수 있다. 확정 일시(월요일 19:00)와 겹치지 않는 후보 일시로 보낸다.
        fixture.changeStatus(requestIdOf(1, 2), "CONFIRMED", NOW.plusSeconds(1))
        val halfPast = { receiverId: Long ->
            body(
                receiverMemberId = receiverId,
                firstProposedAt = "2027-01-04T19:30:00+09:00",
                secondProposedAt = "2027-01-04T20:30:00+09:00",
            )
        }
        assertThat(service.create(requester, halfPast(5)).created).isTrue()
        assertCode("COFFEE_CHAT_REQUEST-409-02") { service.create(requester, halfPast(6)) }
        // 다른 회원의 한도는 따로다.
        assertThat(service.create(target, halfPast(6)).created).isTrue()
    }

    @Test
    fun `같은 상대에게 대기 중인 신청이 있으면 다시 보낼 수 없고 상대가 내게 보낸 신청은 막지 않는다`() {
        fixture.request(requesterId = 2, receiverId = 1, requestedAt = NOW.minusSeconds(60))
        // 상대가 내게 보낸 대기 신청만 있을 때는 내가 보낼 수 있다(교차 신청을 막을지는 정해지지 않았다).
        assertThat(service.create(requester, body()).created).isTrue()

        assertCode("COFFEE_CHAT_REQUEST-409-03") { service.create(requester, body(story = "다른 이야기")) }
        assertThat(eligibilityChecker.check(requester, target).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        assertThat(fixture.requestCount("requester_member_id = 1")).isEqualTo(1)
    }

    @Test
    fun `거절은 거절 시각부터 만료는 응답 기한부터 7일 동안 같은 상대에게 다시 신청할 수 없다`() {
        val rejectedAt = NOW.minus(Duration.ofDays(7)).plusNanos(1_000)
        fixture.request(
            requesterId = 1,
            receiverId = 2,
            status = "REJECTED",
            requestedAt = rejectedAt.minusSeconds(3600),
            statusChangedAt = rejectedAt,
        )
        val dueAt = NOW.minus(Duration.ofDays(7)).plusNanos(1_000)
        fixture.request(
            requesterId = 1,
            receiverId = 3,
            status = "EXPIRED",
            requestedAt = dueAt.minus(Duration.ofDays(7)),
            // 만료 처리(상태 변경)가 늦게 됐어도 응답 기한부터 센다.
            statusChangedAt = NOW.minusSeconds(1),
            responseDueAt = dueAt,
        )

        // 7일이 되기 1마이크로초 전
        listOf(2L, 3L).forEach { receiverId ->
            assertCode("COFFEE_CHAT_REQUEST-409-04", "상대 $receiverId") { service.create(requester, body(receiverMemberId = receiverId)) }
            val eligibility = eligibilityChecker.check(requester, MemberId(receiverId))
            assertThat(eligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
            assertThat(eligibility.reapplyAvailableAt).isEqualTo(NOW.plusNanos(1_000))
        }
        // 다른 상대에게는 보낼 수 있다.
        assertThat(service.create(requester, body(receiverMemberId = 4)).created).isTrue()

        // 정확히 7일이 된 순간부터 다시 신청할 수 있다.
        clock.now = NOW.plusNanos(1_000)
        listOf(2L, 3L).forEach { receiverId ->
            assertThat(eligibilityChecker.check(requester, MemberId(receiverId)).isRequestable).isTrue()
            assertThat(service.create(requester, body(receiverMemberId = receiverId)).created).isTrue()
        }
    }

    @Test
    fun `응답 기한이 지난 대기 신청은 만료로 보아 한도에서 빠지고 그 상대에게는 재신청 제한이 걸린다`() {
        // 상태를 바꾸는 처리가 아직 돌지 않아 저장된 상태는 대기다.
        (2L..4L).forEach {
            fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minus(Duration.ofDays(7)), responseDueAt = NOW)
        }

        assertThat(service.create(requester, body(receiverMemberId = 5)).created).isTrue()
        assertCode("COFFEE_CHAT_REQUEST-409-04") { service.create(requester, body()) }
        assertThat(eligibilityChecker.check(requester, target).reapplyAvailableAt).isEqualTo(NOW.plus(Duration.ofDays(7)))
    }

    @Test
    fun `이전 기수에 보낸 신청도 대기 한도와 같은 상대 대기와 재신청 제한에 들어가고 새 신청은 현재 기수로 저장된다`() {
        // 이전 기수에 보낸 신청: 2, 3 에게 대기 중, 4 에게 5일 전 거절, 6 에게 3일 전 응답 기한이 지난 만료.
        (2L..3L).forEach {
            fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)
        }
        val rejectedAt = NOW.minus(Duration.ofDays(5))
        fixture.request(
            requesterId = 1,
            receiverId = 4,
            status = "REJECTED",
            requestedAt = rejectedAt.minusSeconds(3600),
            statusChangedAt = rejectedAt,
            cohortId = PREVIOUS_COHORT,
        )
        val dueAt = NOW.minus(Duration.ofDays(3))
        fixture.request(
            requesterId = 1,
            receiverId = 6,
            status = "EXPIRED",
            requestedAt = dueAt.minus(Duration.ofDays(7)),
            statusChangedAt = dueAt,
            responseDueAt = dueAt,
            cohortId = PREVIOUS_COHORT,
        )

        // 같은 상대 대기와 재신청 제한은 기수가 바뀌어도 그대로다. 명함 화면도 같은 판정이다.
        assertCode("COFFEE_CHAT_REQUEST-409-03") { service.create(requester, body()) }
        assertCode("COFFEE_CHAT_REQUEST-409-04") { service.create(requester, body(receiverMemberId = 4)) }
        assertCode("COFFEE_CHAT_REQUEST-409-04") { service.create(requester, body(receiverMemberId = 6)) }
        assertThat(eligibilityChecker.check(requester, MemberId(4)).reapplyAvailableAt).isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        assertThat(deeperQueries.getDeeperCard(requester, target).requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        assertThat(deeperQueries.getDeeperCard(requester, MemberId(6)).requestEligibility.reapplyAvailableAt)
            .isEqualTo(dueAt.plus(Duration.ofDays(7)))

        // 이전 기수의 대기 2건에 이번 기수의 1건을 더하면 한도(3건)다.
        val created = service.create(requester, body(receiverMemberId = 5))
        fixture.deeper(7)
        assertCode("COFFEE_CHAT_REQUEST-409-02") { service.create(requester, body(receiverMemberId = 7)) }
        assertThat(fixture.sentPendingCount(1)).isEqualTo(3)

        assertThat(
            jdbc.queryForObject(
                "select cohort_id from coffee_chat_requests where coffee_chat_request_id = ?",
                Long::class.java,
                created.response.requestId,
            ),
        ).isEqualTo(CURRENT_COHORT)
        // 신청이 참조하는 기수는 삭제 대상에서 빠진다.
        assertThat(cohorts.hasAnyReference(CohortId(CURRENT_COHORT))).isTrue()
        assertThat(cohorts.hasAnyReference(CohortId(PREVIOUS_COHORT))).isTrue()
        fixture.deepers.cohort(NEXT_COHORT, "20", active = false)
        assertThat(cohorts.hasAnyReference(CohortId(NEXT_COHORT))).isFalse()
        fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW, cohortId = NEXT_COHORT)
        assertThat(cohorts.hasAnyReference(CohortId(NEXT_COHORT))).isTrue()
    }

    @Test
    fun `이력 조회는 판정 시각 기준으로 기한이 남은 대기와 그 상대의 7일 이내 거절 만료만 읽는다`() {
        val sevenDaysAgo = NOW.minus(Duration.ofDays(7))
        val justInside = sevenDaysAgo.plusNanos(1_000)
        // 읽어야 하는 행: 기한이 남은 대기(다른 상대, 이전 기수 포함), 이 상대의 7일 이내 거절·만료·기한 지난 대기.
        fixture.request(requesterId = 1, receiverId = 3, requestedAt = justInside)
        fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)
        fixture.request(requesterId = 1, receiverId = 2, status = "REJECTED", requestedAt = sevenDaysAgo, statusChangedAt = justInside)
        fixture.request(
            requesterId = 1,
            receiverId = 2,
            status = "EXPIRED",
            requestedAt = justInside.minus(Duration.ofDays(7)),
            statusChangedAt = NOW,
            responseDueAt = justInside,
        )
        fixture.request(
            requesterId = 1,
            receiverId = 2,
            requestedAt = NOW.minus(Duration.ofDays(8)),
            responseDueAt = NOW.minus(Duration.ofDays(1)),
        )
        // 읽지 않는 행: 정확히 7일이 된 거절·만료·기한 지난 대기, 응답 기한이 정확히 지금인 다른 상대의 대기,
        // 다른 상대의 거절·만료, 확정, 내가 받은 신청, 다른 신청자의 신청.
        fixture.request(requesterId = 1, receiverId = 2, status = "REJECTED", requestedAt = sevenDaysAgo.minusSeconds(60), statusChangedAt = sevenDaysAgo)
        fixture.request(
            requesterId = 1,
            receiverId = 2,
            status = "EXPIRED",
            requestedAt = sevenDaysAgo.minus(Duration.ofDays(7)),
            // 만료 처리가 방금 됐어도 응답 기한이 기준이다.
            statusChangedAt = NOW,
            responseDueAt = sevenDaysAgo,
        )
        fixture.request(requesterId = 1, receiverId = 2, requestedAt = sevenDaysAgo.minus(Duration.ofDays(7)), responseDueAt = sevenDaysAgo)
        fixture.request(requesterId = 1, receiverId = 5, requestedAt = sevenDaysAgo, responseDueAt = NOW)
        fixture.request(requesterId = 1, receiverId = 5, status = "REJECTED", requestedAt = NOW.minusSeconds(60))
        fixture.request(requesterId = 1, receiverId = 5, status = "EXPIRED", requestedAt = NOW.minus(Duration.ofDays(8)))
        fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW.minusSeconds(60))
        fixture.request(requesterId = 2, receiverId = 1, requestedAt = NOW.minusSeconds(60))
        fixture.request(requesterId = 3, receiverId = 2, status = "REJECTED", requestedAt = NOW.minusSeconds(60))

        // 판정 시각이 마이크로초 아래 값을 가져도 컬럼과 같은 정밀도로 비교한다.
        val read = requestPort.findSentHistory(requester, target, NOW.plusNanos(999), Duration.ofDays(7))

        assertThat(read.map { "${it.receiverId.value}:${it.status}:${it.responseDueAt}" })
            .containsExactlyInAnyOrder(
                "3:PENDING:${NOW.plusNanos(1_000)}",
                "4:PENDING:${NOW.minusSeconds(60).plus(Duration.ofDays(7))}",
                "2:REJECTED:$NOW",
                "2:EXPIRED:$justInside",
                "2:PENDING:${NOW.minus(Duration.ofDays(1))}",
            )

        // 경계가 한 마이크로초 지나면 7일이 된 순간의 거절·만료는 더 읽지 않고, 기한이 된 대기도 빠진다.
        val later = requestPort.findSentHistory(requester, target, NOW.plusNanos(1_000), Duration.ofDays(7))
        assertThat(later.map { "${it.receiverId.value}:${it.status}" })
            .containsExactlyInAnyOrder("4:PENDING", "2:PENDING")
    }

    @Test
    fun `장소 검색 결과의 http 링크와 비 ASCII 링크와 빈 주소를 그대로 저장하고 재전송과 비교해도 같다`() {
        assertThat(
            jdbc.queryForObject(
                "select concat(COLUMN_TYPE, ' ', IS_NULLABLE) from information_schema.COLUMNS " +
                    "where TABLE_SCHEMA = database() and TABLE_NAME = 'coffee_chat_requests' and COLUMN_NAME = 'place_map_url'",
                String::class.java,
            ),
        ).isEqualTo("varchar(1000) NO")
        // 1000자(코드포인트)까지 저장한다. 한글과 이모지는 UTF-8 로 3 ~ 4바이트다.
        val longUrl = "https://map.naver.com/p/search/" + "가".repeat(469) + "😀".repeat(500)
        val places =
            listOf(
                Triple("커피빈 강남역점", "서울 강남구 강남대로 396", "http://www.coffeebean.co.kr"),
                Triple("이름만 있는 장소", "", "https://map.naver.com/p/search/" + URLEncoder.encode("이름만 있는 장소", Charsets.UTF_8)),
                Triple("가".repeat(100), "나".repeat(255), longUrl),
            )

        places.forEachIndexed { index, (name, address, mapUrl) ->
            val request =
                body(
                    receiverMemberId = 2L + index,
                    placeName = name,
                    placeAddress = address,
                    placeMapUrl = mapUrl,
                    requestKey = "00000000-0000-4000-8000-00000000000$index",
                )

            val created = service.create(requester, request)
            // 재전송은 저장된 값과 보낸 값을 비교한다. 저장하면서 글자가 바뀌었다면 409 가 난다.
            val replayed = service.create(requester, request)

            assertThat(created.created).isTrue()
            assertThat(replayed.created).isFalse()
            assertThat(replayed.response).isEqualTo(created.response)
            val stored =
                jdbc.queryForMap(
                    "select place_name, place_address, place_map_url from coffee_chat_requests where coffee_chat_request_id = ?",
                    created.response.requestId,
                )
            assertThat(stored["place_name"]).isEqualTo(name)
            assertThat(stored["place_address"]).isEqualTo(address)
            assertThat(stored["place_map_url"]).isEqualTo(mapUrl)
        }
        assertThat(longUrl.codePointCount(0, longUrl.length)).isEqualTo(1000)
    }

    @Test
    fun `신청한 뒤 디퍼 명함 상세의 신청 가능 여부가 신청 생성과 같은 판정으로 바뀐다`() {
        val card = { viewer: MemberId, shown: MemberId -> deeperQueries.getDeeperCard(viewer, shown).requestEligibility }
        assertThat(card(requester, target).requestable).isTrue()

        val created = service.create(requester, body())

        assertThat(card(requester, target).requestable).isFalse()
        assertThat(card(requester, target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
        assertThat(card(requester, target).reapplyAvailableAt).isNull()
        // 다른 상대의 명함과, 상대가 보는 내 명함은 그대로 신청 가능이다.
        assertThat(card(requester, MemberId(3)).requestable).isTrue()
        assertThat(card(target, requester).requestable).isTrue()

        (3L..4L).forEach { service.create(requester, body(receiverMemberId = it)) }
        assertThat(card(requester, MemberId(5)).blockReason).isEqualTo(CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED)
        assertThat(card(requester, target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)

        val rejectedAt = NOW.plusSeconds(3600)
        fixture.changeStatus(created.response.requestId, "REJECTED", rejectedAt)
        clock.now = rejectedAt
        assertThat(card(requester, target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(card(requester, target).reapplyAvailableAt).isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        assertThat(card(requester, MemberId(5)).requestable).isTrue()
        // 화면이 막힌다고 답한 상대는 신청 생성도 같은 사유로 거절한다.
        assertCode("COFFEE_CHAT_REQUEST-409-04") {
            service.create(requester, body(firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00"))
        }
    }

    @Test
    fun `배포 DDL 의 CHECK 는 자기 자신에게 보낸 신청과 같은 두 일시와 0 이하 회차를 막는다`() {
        assertCheckViolation("chk_coffee_chat_requests_members") {
            fixture.request(requesterId = 1, receiverId = 1, requestedAt = NOW)
        }
        val requestId = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW)
        assertCheckViolation("chk_coffee_chat_requests_round_no") {
            jdbc.update("update coffee_chat_requests set current_round_no = 0 where coffee_chat_request_id = ?", requestId)
        }
        assertCheckViolation("chk_coffee_chat_request_rounds_times") {
            jdbc.update("update coffee_chat_request_rounds set second_proposed_at = first_proposed_at where coffee_chat_request_id = ?", requestId)
        }
        assertCheckViolation("chk_coffee_chat_request_rounds_round_no") {
            jdbc.update("update coffee_chat_request_rounds set round_no = 0 where coffee_chat_request_id = ?", requestId)
        }
        assertCheckViolation("chk_coffee_chat_request_rounds_members") {
            jdbc.update("update coffee_chat_request_rounds set responder_member_id = proposer_member_id where coffee_chat_request_id = ?", requestId)
        }
        // 거절된 변경은 하나도 반영되지 않았다.
        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.requestCount("current_round_no = 1")).isEqualTo(1)
        assertThat(fixture.roundCount("round_no = 1 and responder_member_id = 2 and second_proposed_at <> first_proposed_at")).isEqualTo(1)
        // 같은 신청의 같은 회차 번호는 한 번만 있다.
        assertThatThrownBy {
            jdbc.update(
                "insert into coffee_chat_request_rounds (coffee_chat_request_id, round_no, proposer_member_id, responder_member_id, " +
                    "first_proposed_at, second_proposed_at, response_due_at, created_at) " +
                    "values (?, 1, 2, 1, '2027-01-04 10:00:00', '2027-01-04 11:00:00', '2027-01-05 03:00:00', now(6))",
                requestId,
            )
        }.isInstanceOf(DuplicateKeyException::class.java)
    }

    @Test
    fun `외래키는 신청이 있는 회원과 회차가 있는 신청의 삭제를 막고 함께 지우지 않는다`() {
        service.create(requester, body())

        // 보낸 사람, 받은 사람 모두 회원 행만 지울 수 없다.
        listOf(1L, 2L).forEach { memberId ->
            assertThatThrownBy { jdbc.update("delete from members where member_id = ?", memberId) }
                .isInstanceOf(DataIntegrityViolationException::class.java)
        }
        assertThatThrownBy { jdbc.update("delete from coffee_chat_requests") }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        // 없는 회원이나 없는 신청을 가리키는 행은 넣을 수 없다.
        assertThatThrownBy { fixture.request(requesterId = 1, receiverId = 999, requestedAt = NOW) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { fixture.request(requesterId = 999, receiverId = 1, requestedAt = NOW) }
            .isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(fixture.requestCount()).isEqualTo(1)
        assertThat(fixture.roundCount()).isEqualTo(1)
        assertThat(fixture.count("select count(*) from members where member_id in (1, 2)")).isEqualTo(2)
    }

    @Test
    fun `회원을 영구 삭제하면 그 회원의 알림 명함 관심사 설정 가능한 시간과 보낸 신청 받은 신청이 지워지고 다른 회원의 데이터는 남는다`() {
        seedEverythingForMember2()
        val unrelatedRequestId = requestIdOf(1, 3)
        val receivedByPurged = requestIdOf(1, 2)
        assertThat(ownedRowCounts(2)).doesNotContainValue(0)

        purgeService.purge(2, PURGE_ACTOR)

        // 삭제한 회원의 행은 하나도 남지 않는다.
        assertThat(ownedRowCounts(2).values).containsOnly(0)
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.requestCount("requester_member_id = 2 or receiver_member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()

        // 다른 회원끼리의 신청과 회차는 그대로다.
        assertThat(jdbc.queryForList("select coffee_chat_request_id from coffee_chat_requests", Long::class.java))
            .containsExactly(unrelatedRequestId)
        assertThat(jdbc.queryForList("select coffee_chat_request_id from coffee_chat_request_rounds", Long::class.java))
            .containsExactly(unrelatedRequestId)
        // 다른 회원의 회원 행·명함·관심사·커피챗 설정·가능한 시간·알림은 그대로다.
        assertThat(fixture.count("select count(*) from members")).isEqualTo(5)
        assertThat(fixture.count("select count(*) from business_cards")).isEqualTo(5)
        assertThat(fixture.count("select count(*) from business_card_interests")).isEqualTo(5)
        assertThat(fixture.count("select count(*) from coffee_chat_settings")).isEqualTo(5)
        assertThat(fixture.count("select count(*) from coffee_chat_available_times")).isEqualTo(5)
        // 1 → 2, 1 → 3 을 보낸 알림 2건(회원 1), 2 → 3, 1 → 3 을 받은 알림 2건(회원 3)
        assertThat(fixture.notificationCount("recipient_member_id = 1")).isEqualTo(2)
        assertThat(fixture.notificationCount("recipient_member_id = 3")).isEqualTo(2)
        // 상대의 알림함에는 지워진 신청을 가리키는 알림이 남는다. 알림은 수신자의 기록이라 상대가 삭제돼도 지우지 않는다.
        assertThat(fixture.notificationCount("recipient_member_id = 1 and target_id = $receivedByPurged")).isEqualTo(1)

        // 삭제된 회원과의 이력이 사라졌으므로 남은 회원의 판정에도 영향이 없다.
        assertThat(fixture.sentPendingCount(1)).isEqualTo(1)
        assertCode("COFFEE_CHAT_REQUEST-404-01") { service.create(requester, body()) }
    }

    @Test
    fun `영구 삭제가 롤백되면 회원과 알림 명함 설정 신청 회차가 모두 그대로 남는다`() {
        seedEverythingForMember2()
        val before = ownedRowCounts(2)
        val totalsBefore = totals()

        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                purgeService.purge(2, PURGE_ACTOR)
                // 같은 트랜잭션 안에서는 지워진 것으로 보인다.
                assertThat(ownedRowCounts(2).values).containsOnly(0)
                throw IllegalStateException("삭제 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.count("select count(*) from members where member_id = 2")).isEqualTo(1)
        assertThat(ownedRowCounts(2)).isEqualTo(before)
        assertThat(totals()).isEqualTo(totalsBefore)
        assertThat(fixture.orphanRows()).isZero()
        // 롤백 뒤에도 대기 중인 신청으로 그대로 판정된다.
        assertThat(eligibilityChecker.check(requester, target).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET)
    }

    @Test
    fun `신청이 없는 회원과 이전 기수 신청만 있는 회원도 영구 삭제된다`() {
        fixture.request(requesterId = 4, receiverId = 5, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)
        fixture.request(requesterId = 5, receiverId = 4, status = "EXPIRED", requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)

        purgeService.purge(6, PURGE_ACTOR)
        purgeService.purge(4, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id in (4, 6)")).isZero()
        assertThat(fixture.requestCount()).isZero()
        assertThat(fixture.roundCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    /**
     * 회원 2 가 알림, 명함과 관심사, 커피챗 설정과 가능한 시간, 보낸 신청(2 → 3, 거절된 2 → 4, 이전 기수의 2 → 5),
     * 받은 신청(1 → 2, 만료된 3 → 2)을 모두 갖게 한다. 회원 2 와 무관한 신청(1 → 3)도 하나 둔다.
     */
    private fun requesterIsTestAccount(requestId: Long): Boolean =
        requireNotNull(
            jdbc.queryForObject(
                "select requester_is_test_account from coffee_chat_requests where coffee_chat_request_id = ?",
                Boolean::class.javaObjectType,
                requestId,
            ),
        )

    private fun seedEverythingForMember2() {
        service.create(requester, body())
        service.create(target, body(receiverMemberId = 3))
        service.create(requester, body(receiverMemberId = 3))
        fixture.request(requesterId = 2, receiverId = 4, status = "REJECTED", requestedAt = NOW.minusSeconds(60))
        fixture.request(requesterId = 2, receiverId = 5, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)
        fixture.request(requesterId = 3, receiverId = 2, status = "EXPIRED", requestedAt = NOW.minus(Duration.ofDays(30)))
    }

    /** [memberId] 에 딸린 행 수. 영구 삭제 뒤에는 모두 0 이어야 한다. */
    private fun ownedRowCounts(memberId: Long): Map<String, Int> =
        mapOf(
            "알림" to fixture.notificationCount("recipient_member_id = $memberId"),
            "명함" to fixture.count("select count(*) from business_cards where member_id = ?", memberId),
            "관심사" to
                fixture.count(
                    "select count(*) from business_card_interests i join business_cards c " +
                        "on c.business_card_id = i.business_card_id where c.member_id = ?",
                    memberId,
                ),
            "커피챗 설정" to fixture.count("select count(*) from coffee_chat_settings where member_id = ?", memberId),
            "가능한 시간" to
                fixture.count(
                    "select count(*) from coffee_chat_available_times t join coffee_chat_settings s " +
                        "on s.coffee_chat_setting_id = t.coffee_chat_setting_id where s.member_id = ?",
                    memberId,
                ),
            "보낸 신청" to fixture.requestCount("requester_member_id = $memberId"),
            "받은 신청" to fixture.requestCount("receiver_member_id = $memberId"),
            "보낸 신청의 회차" to fixture.roundCount("proposer_member_id = $memberId"),
            "받은 신청의 회차" to fixture.roundCount("responder_member_id = $memberId"),
        )

    private fun totals(): Map<String, Int> =
        listOf(
            "members",
            "inbox_notifications",
            "business_cards",
            "business_card_interests",
            "coffee_chat_settings",
            "coffee_chat_available_times",
            "coffee_chat_requests",
            "coffee_chat_request_rounds",
            "member_cohorts",
            "member_roles",
            "member_cohort_activities",
        ).associateWith { fixture.count("select count(*) from $it") }

    private fun requestIdOf(
        requesterId: Long,
        receiverId: Long,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "select coffee_chat_request_id from coffee_chat_requests " +
                    "where requester_member_id = ? and receiver_member_id = ? and cohort_id = ? and status = 'PENDING'",
                Long::class.java,
                requesterId,
                receiverId,
                CURRENT_COHORT,
            ),
        )

    /**
     * 엔티티에서 생성된 jOOQ 테이블 정의. 생성 클래스는 persistence 모듈 안쪽 의존성이라 이 모듈에서는 컴파일 시점에 보이지 않는다.
     * 실행 시점에는 클래스패스에 있으므로 이름으로 불러온다.
     */
    private fun jooqTable(className: String): Table<*> = Class.forName("org.jooq.dsl.tables.$className").getDeclaredConstructor().newInstance() as Table<*>

    /** 두 테이블의 컬럼·인덱스·제약을 한 문자열 목록으로 모은다. */
    private fun structure(): List<String> =
        listOf(
            "select concat(TABLE_NAME, '.', COLUMN_NAME, ' ', COLUMN_TYPE, ' ', IS_NULLABLE) from information_schema.COLUMNS " +
                "where TABLE_SCHEMA = database() and TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds') " +
                "order by TABLE_NAME, ORDINAL_POSITION",
            "select concat(TABLE_NAME, '.', INDEX_NAME, ' ', SEQ_IN_INDEX, ' ', COLUMN_NAME, ' ', NON_UNIQUE) " +
                "from information_schema.STATISTICS where TABLE_SCHEMA = database() " +
                "and TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds') order by TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX",
            "select concat(TABLE_NAME, '.', CONSTRAINT_NAME, ' ', CONSTRAINT_TYPE) from information_schema.TABLE_CONSTRAINTS " +
                "where CONSTRAINT_SCHEMA = database() and TABLE_NAME in ('coffee_chat_requests', 'coffee_chat_request_rounds') " +
                "order by TABLE_NAME, CONSTRAINT_NAME",
        ).flatMap { jdbc.queryForList(it, String::class.java) }

    /** MySQL 이 [constraint] CHECK 위반(오류 3819)으로 거절했는지 확인한다. Spring 은 이 오류를 따로 분류하지 않는다. */
    private fun assertCheckViolation(
        constraint: String,
        block: () -> Unit,
    ) {
        val thrown = catchThrowable { block() }
        assertThat(thrown).describedAs(constraint).isInstanceOf(DataAccessException::class.java)
        val cause = generateSequence(thrown) { it.cause }.filterIsInstance<SQLException>().first()
        assertThat(cause.errorCode).describedAs(constraint).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED)
        assertThat(cause.message).contains(constraint)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun assertCode(
        expected: String,
        description: String = expected,
        block: () -> Unit,
    ) {
        val thrown = catchThrowable { block() }
        assertThat(thrown).describedAs(description).isInstanceOf(BusinessException::class.java)
        assertThat((thrown as BusinessException).getCode().getCode()).describedAs(description).isEqualTo(expected)
    }

    companion object {
        /** 2026-12-29(화) 12:00 KST. 다음 월요일(2027-01-04) 19:00, 20:00 이 기본 후보 일시다. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")

        private const val ER_CHECK_CONSTRAINT_VIOLATED = 3819

        // 배포 DDL 로 다시 만드는 일은 클래스마다 한 번만 한다.
        private var deploymentTablesReady = false

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        /** 외래키를 남겨 두지 않는다. 재생성이 성공했는지와 무관하게 항상 실행된다. */
        @JvmStatic
        @AfterAll
        fun cleanUp(
            @Autowired jdbc: JdbcTemplate,
        ) {
            deploymentTablesReady = false
            CoffeeChatRequestMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
