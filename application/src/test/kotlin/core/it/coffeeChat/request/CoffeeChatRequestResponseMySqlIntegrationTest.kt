package core.it.coffeeChat.request

import com.fasterxml.jackson.databind.ObjectMapper
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRejection
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.CURRENT_COHORT
import core.it.coffeeChat.deeper.CoffeeChatDeeperMySqlFixture.Companion.PREVIOUS_COHORT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.FIRST_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.REMINDER_SQL
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.RESPONSE_SQL
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SECOND_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SEED_OPEN_CHAT_URL
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.SEED_STORY
import core.it.coffeeChat.request.CoffeeChatRequestMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
import core.it.support.DeploymentSqlSchema
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 신청 상세 조회와 열람 기록·수락·거절·철회를 실제 MySQL 에서 검증한다.
 * 신청·회차 테이블은 배포 SQL 두 개(테이블 생성, 응답용 컬럼 추가)를 순서대로 적용한 구조다.
 *
 * Fake 로는 볼 수 없는 것
 * - 응답용 컬럼을 더하는 스크립트가 기존 구조 위에 그대로 적용되고, 적어 둔 VERIFY 기대값과 맞는지
 * - 상태 변경이 조건부 갱신(대기 중·기한 안·회차 일치·미열람)으로만 일어나고 UTC 시각으로 저장되는지
 * - 확정 일시 충돌 조회가 두 참여자의 양방향 확정 약속을 읽는지
 * - 상태 변경과 알림이 한 트랜잭션으로 묶여 함께 롤백되는지
 * - 거절 사유가 저장되지만 어떤 응답·알림에도 나가지 않는지, 거절·철회가 신청 이력 판정에 맞게 반영되는지
 * - 회원 영구 삭제가 응답이 끝난 신청까지 지우고, 남은 상대의 알림이 행동 없이 내려가는지
 *
 * 동시 요청의 순서와 교착은 [CoffeeChatRequestResponseConcurrencyMySqlIntegrationTest] 가 본다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatRequestResponseMySqlIntegrationTest {
    @Autowired lateinit var service: CoffeeChatRequestResponseService

    @Autowired lateinit var queries: CoffeeChatRequestQueryService

    @Autowired lateinit var createService: CoffeeChatRequestCommandService

    @Autowired lateinit var eligibilityChecker: CoffeeChatRequestEligibilityChecker

    @Autowired lateinit var inboxQueries: InboxNotificationQueryService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var requestPort: CoffeeChatRequestPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var mapper: ObjectMapper

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture

    private val requester = MemberId(1)
    private val receiver = MemberId(2)
    private val stranger = MemberId(3)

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

    // ---------- 스키마 ----------

    @Test
    fun `응답 스크립트의 VERIFY 조회는 스크립트에 적어 둔 기대값을 돌려준다`() {
        val results = DeploymentSqlSchema.verify(jdbc, RESPONSE_SQL)

        assertThat(results).hasSize(5)
        assertThat(results[0].map { "${it["COLUMN_NAME"]} ${it["COLUMN_TYPE"]} ${it["IS_NULLABLE"]}" })
            .containsExactly(
                "confirmed_start_at datetime(6) YES",
                "first_viewed_at datetime(6) YES",
                "reject_reason varchar(30) YES",
                "reject_reason_detail varchar(300) YES",
                "status varchar(30) NO",
            )
        assertThat(results[1].single()["column_count"].toString()).isEqualTo("22")
        assertThat(results[2].map { "${it["INDEX_NAME"]} ${it["NON_UNIQUE"]} ${it["index_columns"]}" })
            .containsExactly(
                "idx_coffee_chat_requests_receiver_confirmed_start 1 receiver_member_id,confirmed_start_at",
                "idx_coffee_chat_requests_requester_confirmed_start 1 requester_member_id,confirmed_start_at",
            )
        assertThat(results[3].map { "${it["CONSTRAINT_NAME"]} ${it["ENFORCED"]}" })
            .containsExactly(
                "chk_coffee_chat_requests_confirmed_start YES",
                "chk_coffee_chat_requests_members YES",
                "chk_coffee_chat_requests_reject_detail YES",
                "chk_coffee_chat_requests_round_no YES",
            )
        val clauses = results[3].associate { it["CONSTRAINT_NAME"].toString() to normalized(it["CHECK_CLAUSE"].toString()) }
        assertThat(clauses.getValue("chk_coffee_chat_requests_confirmed_start"))
            .isEqualTo("status <> 'CONFIRMED' or confirmed_start_at is not null")
        assertThat(clauses.getValue("chk_coffee_chat_requests_reject_detail"))
            .isEqualTo("reject_reason_detail is null or reject_reason is not null and reject_reason = 'CUSTOM'")
        // 신청이 없으면 집계는 NULL 이고, 응답이 없는 신청만 있으면 모두 0 이다.
        assertThat(results[4].single().values).containsOnlyNulls()
        fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW)
        assertThat(DeploymentSqlSchema.verify(jdbc, RESPONSE_SQL)[4].single().values.map { it.toString() }).containsOnly("0")
        // 상태 컬럼의 주석에 새 상태가 들어갔다.
        assertThat(
            jdbc.queryForObject(
                "select COLUMN_COMMENT from information_schema.COLUMNS where TABLE_SCHEMA = database() " +
                    "and TABLE_NAME = 'coffee_chat_requests' and COLUMN_NAME = 'status'",
                String::class.java,
            ),
        ).isEqualTo("PENDING, CONFIRMED, REJECTED, EXPIRED, WITHDRAWN")
    }

    @Test
    fun `응답 스크립트는 신청 생성까지만 배포된 구조에 적용되고 기존 행을 바꾸지 않으며 확정 행이 있으면 CHECK 추가에서 멈춘다`() {
        try {
            fixture.recreateRequestTablesWithoutResponseColumns()
            assertThat(columnCount()).isEqualTo(18)
            val pendingId = insertBeforeResponseColumns(requesterId = 1, receiverId = 2, status = "PENDING")
            insertBeforeResponseColumns(requesterId = 1, receiverId = 3, status = "REJECTED")
            val confirmedId = insertBeforeResponseColumns(requesterId = 2, receiverId = 3, status = "CONFIRMED")

            // 스크립트 머리말의 PRECHECK 가 이 상황을 미리 알려 준다.
            assertThat(fixture.requestCount("status = 'CONFIRMED'")).isEqualTo(1)
            val thrown = catchThrowable { DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL) }
            assertThat(thrown).isInstanceOf(DataAccessException::class.java)
            assertThat(sqlErrorOf(thrown).errorCode).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED)
            assertThat(sqlErrorOf(thrown).message).contains("chk_coffee_chat_requests_confirmed_start")
            // 앞 단계(컬럼과 인덱스)까지는 적용됐고 행은 그대로다.
            assertThat(columnCount()).isEqualTo(22)
            assertThat(fixture.requestCount()).isEqualTo(3)

            // 확정 일시를 채운 뒤 다시 실행하면 이미 있는 컬럼·인덱스는 건너뛰고 끝까지 적용된다.
            jdbc.update(
                "update coffee_chat_requests set confirmed_start_at = '2027-01-04 10:00:00' where coffee_chat_request_id = ?",
                confirmedId,
            )
            DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)

            assertThat(fixture.requestCount()).isEqualTo(3)
            assertThat(fixture.requestCount("first_viewed_at is null and reject_reason is null and reject_reason_detail is null"))
                .isEqualTo(3)
            assertThat(fixture.requestCount("confirmed_start_at is null")).isEqualTo(2)
            assertThat(DeploymentSqlSchema.verify(jdbc, RESPONSE_SQL)[3]).hasSize(4)
            // 기존 행은 새 구조에서 그대로 읽힌다.
            assertThat(queries.getDetail(requester, CoffeeChatRequestId(pendingId)).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
            assertThat(queries.getDetail(receiver, CoffeeChatRequestId(confirmedId)).confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        } finally {
            // 실패하더라도 뒤의 테스트가 온전한 구조에서 돌게 한다.
            jdbc.execute("delete from coffee_chat_request_rounds")
            jdbc.execute("delete from coffee_chat_requests")
            fixture.recreateRequestTablesWithoutResponseColumns()
            DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)
            // 신청 테이블을 다시 만들면서 지워진 처리 기록 테이블과 주기 작업용 인덱스도 되돌린다.
            DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)
        }
    }

    @Test
    fun `배포 DDL 의 CHECK 는 확정 일시 없는 확정과 직접 입력이 아닌 사유의 사유 글을 막는다`() {
        val requestId = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW)

        assertCheckViolation("chk_coffee_chat_requests_confirmed_start") {
            jdbc.update("update coffee_chat_requests set status = 'CONFIRMED' where coffee_chat_request_id = ?", requestId)
        }
        assertCheckViolation("chk_coffee_chat_requests_confirmed_start") {
            fixture.request(requesterId = 1, receiverId = 3, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = null)
        }
        assertCheckViolation("chk_coffee_chat_requests_reject_detail") {
            jdbc.update(
                "update coffee_chat_requests set reject_reason = 'NO_CAPACITY', reject_reason_detail = '바빠요' " +
                    "where coffee_chat_request_id = ?",
                requestId,
            )
        }
        // 사유 종류 없이 사유 글만 있는 행도 막는다(NULL 비교는 CHECK 를 통과하므로 따로 건 조건이다).
        assertCheckViolation("chk_coffee_chat_requests_reject_detail") {
            jdbc.update("update coffee_chat_requests set reject_reason_detail = '바빠요' where coffee_chat_request_id = ?", requestId)
        }
        assertThat(fixture.requestRow(requestId)["status"]).isEqualTo("PENDING")
        assertThat(fixture.requestCount("reject_reason is not null or reject_reason_detail is not null")).isZero()

        // 허용되는 조합: 사유만, 직접 입력 사유와 글, 확정 일시가 있는 확정, 확정이 아닌 상태의 확정 일시.
        jdbc.update("update coffee_chat_requests set reject_reason = 'NO_CAPACITY' where coffee_chat_request_id = ?", requestId)
        jdbc.update(
            "update coffee_chat_requests set reject_reason = 'CUSTOM', reject_reason_detail = '바빠요' where coffee_chat_request_id = ?",
            requestId,
        )
        jdbc.update(
            "update coffee_chat_requests set status = 'CONFIRMED', confirmed_start_at = '2027-01-04 10:00:00' " +
                "where coffee_chat_request_id = ?",
            requestId,
        )
        jdbc.update("update coffee_chat_requests set status = 'EXPIRED' where coffee_chat_request_id = ?", requestId)
        assertThat(fixture.requestRow(requestId)["confirmed_start_at"]).isEqualTo("2027-01-04 10:00:00.000000")
    }

    // ---------- 저장소의 조건부 갱신과 조회 ----------

    @Test
    fun `확정은 대기 중이고 기한 안이며 회차가 맞을 때만 한 번 적용되고 UTC 시각으로 저장된다`() {
        val dueAt = NOW.plusSeconds(600)
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt)
        val before = fixture.requestRow(id)
        val at = Instant.parse("2026-12-29T03:00:05.123456Z")

        // 회차가 다르거나 기한이 됐으면 바꾸지 않는다.
        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(id), 2, SECOND_PROPOSED_AT, at) }).isFalse()
        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(id), 1, SECOND_PROPOSED_AT, dueAt) }).isFalse()
        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(999), 1, SECOND_PROPOSED_AT, at) }).isFalse()
        assertThat(fixture.requestRow(id)).isEqualTo(before)

        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(id), 1, SECOND_PROPOSED_AT, at) }).isTrue()

        val row = fixture.requestRow(id)
        assertThat(row["status"]).isEqualTo("CONFIRMED")
        assertThat(row["status_changed_at"]).isEqualTo("2026-12-29 03:00:05.123456")
        assertThat(row["confirmed_start_at"]).isEqualTo("2027-01-04 11:00:00.000000")
        assertThat(row["updated_at"]).isEqualTo("2026-12-29 03:00:05.123456")
        assertThat(row["first_viewed_at"]).isNull()
        assertThat(row["reject_reason"]).isNull()
        // 이미 처리된 신청은 어떤 변경도 다시 적용되지 않는다.
        val later = at.plusSeconds(1)
        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(id), 1, FIRST_PROPOSED_AT, later) }).isFalse()
        assertThat(inTransaction { requestPort.reject(CoffeeChatRequestId(id), 1, rejection(), later) }).isFalse()
        assertThat(inTransaction { requestPort.withdraw(CoffeeChatRequestId(id), later) }).isFalse()
        assertThat(inTransaction { requestPort.markFirstViewed(CoffeeChatRequestId(id), later) }).isFalse()
        assertThat(fixture.requestRow(id)).isEqualTo(row)
    }

    @Test
    fun `응답 기한 직전까지는 조건부 갱신이 적용된다`() {
        val dueAt = NOW.plusSeconds(600)
        val justBefore = dueAt.minusNanos(1_000)
        val ids = (2L..5L).map { fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt) }

        assertThat(inTransaction { requestPort.confirm(CoffeeChatRequestId(ids[0]), 1, FIRST_PROPOSED_AT, justBefore) }).isTrue()
        assertThat(inTransaction { requestPort.reject(CoffeeChatRequestId(ids[1]), 1, rejection(), justBefore) }).isTrue()
        assertThat(inTransaction { requestPort.withdraw(CoffeeChatRequestId(ids[2]), justBefore) }).isTrue()
        assertThat(inTransaction { requestPort.markFirstViewed(CoffeeChatRequestId(ids[3]), justBefore) }).isTrue()
    }

    @Test
    fun `거절은 사유를 함께 저장하고 철회는 상태와 시각만 바꾸며 기한이 지났거나 회차가 다르면 적용되지 않는다`() {
        val dueAt = NOW.plusSeconds(600)
        val rejected = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt)
        val custom = fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt)
        val withdrawn = fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt)
        val at = Instant.parse("2026-12-29T03:00:07.000001Z")

        assertThat(inTransaction { requestPort.reject(CoffeeChatRequestId(rejected), 2, rejection(), at) }).isFalse()
        assertThat(inTransaction { requestPort.reject(CoffeeChatRequestId(rejected), 1, rejection(), dueAt) }).isFalse()
        assertThat(inTransaction { requestPort.withdraw(CoffeeChatRequestId(withdrawn), dueAt) }).isFalse()
        assertThat(fixture.requestCount("status = 'PENDING' and reject_reason is null")).isEqualTo(3)

        assertThat(inTransaction { requestPort.reject(CoffeeChatRequestId(rejected), 1, rejection(), at) }).isTrue()
        val detail = "  이번 달은 어려워요 \uD83D\uDE00 "
        assertThat(
            inTransaction { requestPort.reject(CoffeeChatRequestId(custom), 1, CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, detail), at) },
        ).isTrue()
        assertThat(inTransaction { requestPort.withdraw(CoffeeChatRequestId(withdrawn), at) }).isTrue()

        val rejectedRow = fixture.requestRow(rejected)
        assertThat(rejectedRow["status"]).isEqualTo("REJECTED")
        assertThat(rejectedRow["status_changed_at"]).isEqualTo("2026-12-29 03:00:07.000001")
        assertThat(rejectedRow["updated_at"]).isEqualTo("2026-12-29 03:00:07.000001")
        assertThat(rejectedRow["reject_reason"]).isEqualTo("SCHEDULE_MISMATCH")
        assertThat(rejectedRow["reject_reason_detail"]).isNull()
        assertThat(rejectedRow["confirmed_start_at"]).isNull()
        val customRow = fixture.requestRow(custom)
        assertThat(customRow["reject_reason"]).isEqualTo("CUSTOM")
        // 사유 글은 앞뒤 공백과 이모지까지 받은 그대로다.
        assertThat(customRow["reject_reason_detail"]).isEqualTo(detail)
        val withdrawnRow = fixture.requestRow(withdrawn)
        assertThat(withdrawnRow["status"]).isEqualTo("WITHDRAWN")
        assertThat(withdrawnRow["status_changed_at"]).isEqualTo("2026-12-29 03:00:07.000001")
        assertThat(withdrawnRow["reject_reason"]).isNull()
        assertThat(withdrawnRow["confirmed_start_at"]).isNull()
        // 두 번째 거절·철회는 적용되지 않고 처음 사유가 남는다.
        assertThat(
            inTransaction {
                requestPort.reject(CoffeeChatRequestId(rejected), 1, CoffeeChatRejection.of(CoffeeChatRejectReason.CUSTOM, "다시"), at.plusSeconds(1))
            },
        ).isFalse()
        assertThat(inTransaction { requestPort.withdraw(CoffeeChatRequestId(withdrawn), at.plusSeconds(1)) }).isFalse()
        assertThat(fixture.requestRow(rejected)).isEqualTo(rejectedRow)
        assertThat(fixture.requestRow(withdrawn)).isEqualTo(withdrawnRow)
    }

    @Test
    fun `열람 시각은 기한 안의 대기 신청에 한 번만 남고 다시 기록해도 처음 값이다`() {
        val dueAt = NOW.plusSeconds(600)
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt)
        val before = fixture.requestRow(id)

        assertThat(inTransaction { requestPort.markFirstViewed(CoffeeChatRequestId(id), dueAt) }).isFalse()
        assertThat(fixture.requestRow(id)).isEqualTo(before)

        val first = Instant.parse("2026-12-29T03:00:01.000002Z")
        assertThat(inTransaction { requestPort.markFirstViewed(CoffeeChatRequestId(id), first) }).isTrue()
        assertThat(inTransaction { requestPort.markFirstViewed(CoffeeChatRequestId(id), first.plusSeconds(30)) }).isFalse()

        val row = fixture.requestRow(id)
        assertThat(row["first_viewed_at"]).isEqualTo("2026-12-29 03:00:01.000002")
        // 열람은 상태도 상태 변경 시각도 바꾸지 않는다.
        assertThat(row["status"]).isEqualTo("PENDING")
        assertThat(row["status_changed_at"]).isEqualTo(before["status_changed_at"])
        assertThat(requestPort.findById(CoffeeChatRequestId(id))?.firstViewedAt).isEqualTo(first)
    }

    @Test
    fun `상태를 바꾸는 저장소 메서드는 트랜잭션 밖에서 부르면 실행되지 않는다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
        val before = fixture.requestRow(id.value)

        listOf<() -> Any>(
            { requestPort.confirm(id, 1, FIRST_PROPOSED_AT, NOW) },
            { requestPort.reject(id, 1, rejection(), NOW) },
            { requestPort.withdraw(id, NOW) },
            { requestPort.markFirstViewed(id, NOW) },
        ).forEach { call ->
            assertThatThrownBy { call() }.isInstanceOf(IllegalTransactionStateException::class.java)
        }

        assertThat(fixture.requestRow(id.value)).isEqualTo(before)
    }

    @Test
    fun `확정 약속 조회는 주어진 회원이 신청자였거나 받은 회원이었던 확정 약속만 범위 안에서 읽는다`() {
        val t1 = FIRST_PROPOSED_AT
        val t2 = SECOND_PROPOSED_AT
        // 1 이 신청자로 t1, 받은 회원으로 t2 에 확정. 2 ↔ 3 은 t1 에 확정.
        fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = t1)
        fixture.request(requesterId = 4, receiverId = 1, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = t2)
        fixture.request(requesterId = 2, receiverId = 3, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = t1)
        // 확정이 아닌 신청: 후보가 t1 인 대기 신청, 확정 일시가 남아 있는 다른 상태의 신청.
        fixture.request(requesterId = 5, receiverId = 6, requestedAt = NOW)
        fixture.request(requesterId = 5, receiverId = 4, status = "EXPIRED", requestedAt = NOW, confirmedStartAt = t1)
        val find = { members: List<Long>, from: Instant, to: Instant -> requestPort.findConfirmedStartAts(members.map(::MemberId), from, to) }

        assertThat(find(listOf(1), t1, t1)).containsExactly(t1)
        assertThat(find(listOf(1), t2, t2)).containsExactly(t2)
        assertThat(find(listOf(1), t1, t2)).containsExactlyInAnyOrder(t1, t2)
        assertThat(find(listOf(3), t1, t1)).containsExactly(t1)
        // 범위는 양 끝을 포함하고, 1마이크로초라도 벗어나면 읽지 않는다.
        assertThat(find(listOf(1), t1.plusNanos(1_000), t2.minusNanos(1_000))).isEmpty()
        // 대기·만료 신청만 있는 회원에게는 확정 약속이 없다.
        assertThat(find(listOf(5, 6), t1, t2)).isEmpty()
        // 두 회원을 함께 물으면 둘 중 누구의 약속이든 나온다(같은 약속이 양쪽에서 읽혀도 된다).
        assertThat(find(listOf(5, 3), t1, t1)).containsExactly(t1)
        assertThat(find(listOf(1, 2), t1, t1)).isNotEmpty().containsOnly(t1)
        assertThat(find(emptyList(), t1, t2)).isEmpty()
    }

    @Test
    fun `신청 조회는 최초 회차와 지금 회차와 열람 확정 시각을 함께 읽고 없는 신청은 건너뛴다`() {
        val pending = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60))
        val confirmed = fixture.request(requesterId = 3, receiverId = 2, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = SECOND_PROPOSED_AT)
        jdbc.update(
            "update coffee_chat_requests set first_viewed_at = '2026-12-29 02:59:30.000001' where coffee_chat_request_id = ?",
            confirmed,
        )

        val found = requestPort.findById(CoffeeChatRequestId(confirmed))!!
        assertThat(found.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(found.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(found.firstViewedAt).isEqualTo(Instant.parse("2026-12-29T02:59:30.000001Z"))
        assertThat(found.currentRound.roundNo).isEqualTo(1)
        assertThat(found.currentRound.proposerId).isEqualTo(stranger)
        assertThat(found.currentRound.responderId).isEqualTo(receiver)
        assertThat(found.currentRound.proposedTimes).containsExactly(FIRST_PROPOSED_AT, SECOND_PROPOSED_AT)
        assertThat(found.firstRound.proposedTimes).containsExactly(FIRST_PROPOSED_AT, SECOND_PROPOSED_AT)
        assertThat(requestPort.findById(CoffeeChatRequestId(999))).isNull()

        val all = requestPort.findAllByIds(listOf(pending, 999, confirmed, pending).map(::CoffeeChatRequestId))
        assertThat(all.map { it.requireId().value }).containsExactlyInAnyOrder(pending, confirmed)
        assertThat(all.single { it.requireId().value == pending }.confirmedStartAt).isNull()
        assertThat(all.single { it.requireId().value == pending }.firstViewedAt).isNull()
        assertThat(requestPort.findAllByIds(emptyList())).isEmpty()
    }

    // ---------- 상세 조회 ----------

    @Test
    fun `상세 조회는 당사자에게만 보이고 열람을 기록하지 않으며 아무 행도 바꾸지 않는다`() {
        val id = create()
        val before = fixture.requestRow(id.value)
        val notificationsBefore = fixture.notificationCount()

        val sent = queries.getDetail(requester, id)
        val received = queries.getDetail(receiver, id)

        assertThat(sent.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(sent.currentResponder).isFalse()
        assertThat(sent.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(sent.counterpart.memberId).isEqualTo(2L)
        assertThat(sent.counterpart.name).isEqualTo("디퍼2")
        assertThat(sent.counterpart.businessCard?.memberId).isEqualTo(2L)
        assertThat(received.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(received.currentResponder).isTrue()
        assertThat(received.availableActions).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(received.counterpart.memberId).isEqualTo(1L)
        listOf(sent, received).forEach { detail ->
            assertThat(detail.requestId).isEqualTo(id.value)
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
            assertThat(detail.story).isEqualTo(STORY)
            assertThat(detail.currentRound.roundNo).isEqualTo(1)
            assertThat(detail.currentRound.firstProposedAt).isEqualTo(FIRST_PROPOSED_AT)
            assertThat(detail.currentRound.secondProposedAt).isEqualTo(SECOND_PROPOSED_AT)
            assertThat(detail.currentRound.responseDueAt).isEqualTo(NOW.plus(Duration.ofDays(7)))
            assertThat(detail.requestedAt).isEqualTo(NOW)
            assertThat(detail.confirmedStartAt).isNull()
            assertThat(detail.openChatUrl).isNull()
            assertThat(detail.reapplyAvailableAt).isNull()
            assertThat(mapper.writeValueAsString(detail)).doesNotContain("open.kakao")
        }
        assertCode(NOT_FOUND) { queries.getDetail(stranger, id) }
        assertCode(NOT_FOUND) { queries.getDetail(receiver, CoffeeChatRequestId(999)) }
        assertThat(fixture.requestRow(id.value)).isEqualTo(before)
        assertThat(fixture.notificationCount()).isEqualTo(notificationsBefore)
    }

    @Test
    fun `디퍼 명함 조회로 볼 수 없는 상대의 명함은 빠지고 상세는 그대로 내려간다`() {
        fixture.deeper(7, card = false)
        // 이전 기수에만 소속된 회원. 명함은 있지만 지금은 활동 회원이 아니다.
        fixture.deepers.member(10, part = "DESIGN")
        fixture.deepers.join(10, PREVIOUS_COHORT)
        fixture.deepers.card(10)
        val toNoCard = fixture.request(requesterId = 1, receiverId = 7, requestedAt = NOW.minusSeconds(60))
        val toFormer = fixture.request(requesterId = 1, receiverId = 10, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT)

        val noCard = queries.getDetail(requester, CoffeeChatRequestId(toNoCard))
        val former = queries.getDetail(requester, CoffeeChatRequestId(toFormer))

        assertThat(noCard.counterpart.name).isEqualTo("디퍼7")
        assertThat(noCard.counterpart.businessCard).isNull()
        assertThat(former.counterpart.memberId).isEqualTo(10L)
        assertThat(former.counterpart.name).isEqualTo("디퍼10")
        assertThat(former.counterpart.part?.name).isEqualTo("DESIGN")
        assertThat(former.counterpart.businessCard).isNull()
        // 지금은 활동 회원이 아닌 당사자도 자기 신청은 볼 수 있다. 명함 조회 자격이 없으므로 상대의 명함은 빠진다.
        val seenByFormer = queries.getDetail(MemberId(10), CoffeeChatRequestId(toFormer))
        assertThat(seenByFormer.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(seenByFormer.counterpart.name).isEqualTo("디퍼1")
        assertThat(seenByFormer.counterpart.businessCard).isNull()

        // 비공개로 바꾼 상대와 활성 기수가 없는 때도 예외 없이 명함만 빠진다(읽기 트랜잭션이 롤백 전용이 되지 않는다).
        val toHidden = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
        assertThat(queries.getDetail(requester, toHidden).counterpart.businessCard?.memberId).isEqualTo(2L)
        jdbc.update("update business_cards set is_public = false where member_id = 2")
        assertThat(queries.getDetail(requester, toHidden).counterpart.businessCard).isNull()
        assertThat(queries.getDetail(receiver, toHidden).counterpart.businessCard?.memberId).isEqualTo(1L)
        jdbc.update("update cohorts set is_active = false")
        assertThat(queries.getDetail(receiver, toHidden).counterpart.businessCard).isNull()
    }

    @Test
    fun `응답 기한이 지난 대기 신청은 만료로 보이고 열람 수락 거절 철회가 409-07 로 끝나며 행은 그대로다`() {
        val dueAt = NOW.plusSeconds(600)
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60), responseDueAt = dueAt))
        val before = fixture.requestRow(id.value)
        clock.now = dueAt

        assertCode(EXPIRED) { service.recordFirstView(receiver, id) }
        assertCode(EXPIRED) { service.accept(receiver, id, accept()) }
        assertCode(EXPIRED) { service.reject(receiver, id, reject()) }
        assertCode(EXPIRED) { service.withdraw(requester, id) }

        assertThat(fixture.requestRow(id.value)).isEqualTo(before)
        assertThat(fixture.notificationCount()).isZero()
        val sent = queries.getDetail(requester, id)
        assertThat(sent.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(sent.availableActions).isEmpty()
        assertThat(sent.openChatUrl).isNull()
        // 만료의 재신청 제한은 응답 기한부터 7일이고, 신청 이력 판정과 같은 값이다.
        assertThat(sent.reapplyAvailableAt).isEqualTo(dueAt.plus(Duration.ofDays(7)))
        assertThat(eligibilityChecker.check(requester, receiver).reapplyAvailableAt).isEqualTo(dueAt.plus(Duration.ofDays(7)))
        assertThat(queries.getDetail(receiver, id).reapplyAvailableAt).isNull()
    }

    // ---------- 열람 기록 ----------

    @Test
    fun `받은 회원이 처음 열면 열람 시각이 저장되고 신청자에게 알림이 한 건 생기며 다시 열어도 그대로다`() {
        val id = create()
        clearNotifications()

        // 신청한 회원이 부르면 아무것도 하지 않는다.
        service.recordFirstView(requester, id)
        assertThat(fixture.requestRow(id.value)["first_viewed_at"]).isNull()
        assertThat(fixture.notificationCount()).isZero()

        clock.now = Instant.parse("2026-12-29T03:10:00.123456789Z")
        service.recordFirstView(receiver, id)
        clock.now = NOW.plusSeconds(3600)
        repeat(2) { service.recordFirstView(receiver, id) }

        val row = fixture.requestRow(id.value)
        assertThat(row["first_viewed_at"]).isEqualTo("2026-12-29 03:10:00.123456")
        assertThat(row["status"]).isEqualTo("PENDING")
        assertThat(row["status_changed_at"]).isEqualTo("2026-12-29 03:00:00.000000")
        val notification = notifications().single()
        assertThat(notification["recipient_member_id"]).isEqualTo(1L)
        assertThat(notification["type"]).isEqualTo("REQUEST_VIEWED")
        assertThat(notification["category"]).isEqualTo("SENT")
        assertThat(notification["target_type"]).isEqualTo("COFFEE_CHAT_REQUEST")
        assertThat(notification["target_id"]).isEqualTo(id.value)
        assertThat(notification["dedup_key"]).isEqualTo("coffee-chat:request:${id.value}:viewed")
        assertThat(notification["occurred"]).isEqualTo("2026-12-29 03:10:00.123456")
        assertThat(notification["push_requested"]).isEqualTo(false)
        assertThat(mapper.readTree(notification["payload"].toString())["counterpartMemberId"].asText()).isEqualTo("2")
        assertCode(NOT_FOUND) { service.recordFirstView(stranger, id) }
    }

    // ---------- 수락 ----------

    @Test
    fun `수락하면 확정 일시와 상태가 저장되고 두 당사자에게 알림이 생기며 상세에 링크가 보인다`() {
        val id = create()
        clearNotifications()
        clock.now = Instant.parse("2026-12-29T04:00:00.987654321Z")

        val response = service.accept(receiver, id, accept(MONDAY_20))

        val acceptedAt = Instant.parse("2026-12-29T04:00:00.987654Z")
        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(response.statusChangedAt).isEqualTo(acceptedAt)
        assertThat(response.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(response.availableActions).isEmpty()
        assertThat(mapper.writeValueAsString(response)).doesNotContain("open.kakao", STORY)
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("CONFIRMED")
        assertThat(row["status_changed_at"]).isEqualTo("2026-12-29 04:00:00.987654")
        assertThat(row["confirmed_start_at"]).isEqualTo("2027-01-04 11:00:00.000000")
        assertThat(row["updated_at"]).isEqualTo("2026-12-29 04:00:00.987654")
        // 응답에 담은 값과 다시 읽은 값이 같다.
        assertThat(requestPort.findById(id)?.statusChangedAt).isEqualTo(response.statusChangedAt)

        val rows = notifications()
        assertThat(rows.map { "${it["recipient_member_id"]} ${it["type"]} ${it["category"]}" })
            .containsExactly("1 REQUEST_CONFIRMED SENT", "2 REQUEST_CONFIRMED RECEIVED")
        rows.forEach { notification ->
            assertThat(notification["target_id"]).isEqualTo(id.value)
            assertThat(notification["dedup_key"]).isEqualTo("coffee-chat:request:${id.value}:confirmed")
            assertThat(notification["occurred"]).isEqualTo("2026-12-29 04:00:00.987654")
            // 확정 알림은 OS 푸시도 함께 보낸다.
            assertThat(notification["push_requested"]).isEqualTo(true)
            assertThat(notification.values.joinToString("\n")).doesNotContain("open.kakao", "://", STORY, "이야기 나누고")
        }
        assertThat(rows.map { mapper.readTree(it["payload"].toString())["counterpartMemberId"].asText() }).containsExactly("2", "1")

        listOf(requester, receiver).forEach { viewer ->
            val detail = queries.getDetail(viewer, id)
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
            assertThat(detail.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
            assertThat(detail.openChatUrl).isEqualTo(OPEN_CHAT_URL)
            assertThat(detail.availableActions).isEmpty()
        }
        assertCode(NOT_FOUND) { queries.getDetail(stranger, id) }
        // 같은 후보로 다시 보내면 그대로 돌려주고, 다른 후보면 409 다. 알림은 늘지 않는다.
        clock.now = NOW.plusSeconds(7200)
        assertThat(service.accept(receiver, id, accept("2027-01-04T11:00:00Z"))).isEqualTo(response)
        assertCode(PROCESSED) { service.accept(receiver, id, accept(MONDAY_19)) }
        assertThat(fixture.requestRow(id.value)).isEqualTo(row)
        assertThat(fixture.notificationCount()).isEqualTo(2)
        // 확정된 신청은 보낸 대기 신청 수에서 빠진다.
        assertThat(fixture.sentPendingCount(1)).isZero()
    }

    @Test
    fun `두 당사자 중 한 명에게 같은 시작 시각의 확정 약속이 있으면 수락은 409-12 이고 다른 후보로는 확정된다`() {
        // 받은 회원(2)이 다른 신청의 신청자로, 신청자(1)가 다른 신청의 받은 회원으로 이미 확정한 경우를 각각 본다.
        listOf(Triple(2L, 4L, "응답자가 신청자로 확정"), Triple(4L, 2L, "응답자가 받은 회원으로 확정"), Triple(1L, 5L, "상대가 신청자로 확정"), Triple(5L, 1L, "상대가 받은 회원으로 확정"))
            .forEach { (otherRequester, otherReceiver, description) ->
                clearRequests()
                fixture.request(
                    requesterId = otherRequester,
                    receiverId = otherReceiver,
                    status = "CONFIRMED",
                    requestedAt = NOW.minusSeconds(120),
                    confirmedStartAt = FIRST_PROPOSED_AT,
                )
                val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
                val before = fixture.requestRow(id.value)

                assertCode("COFFEE_CHAT_REQUEST-409-12", description) { service.accept(receiver, id, accept(MONDAY_19)) }
                assertThat(fixture.requestRow(id.value)).describedAs(description).isEqualTo(before)
                assertThat(fixture.notificationCount()).isZero()

                assertThat(service.accept(receiver, id, accept(MONDAY_20)).confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
            }
    }

    @Test
    fun `두 당사자와 무관한 확정 약속과 확정되지 않은 신청과 시작 시각이 다른 약속은 수락을 막지 않는다`() {
        fixture.request(requesterId = 4, receiverId = 5, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = FIRST_PROPOSED_AT)
        fixture.request(requesterId = 3, receiverId = 2, requestedAt = NOW)
        fixture.request(requesterId = 2, receiverId = 6, status = "CONFIRMED", requestedAt = NOW, confirmedStartAt = FIRST_PROPOSED_AT.plusSeconds(1800))
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60)))

        assertThat(service.accept(receiver, id, accept(MONDAY_19)).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `수락은 두 당사자가 지금 현재 기수 활동 회원인지만 다시 보고 신청이 만들어진 기수와 열림 여부는 보지 않는다`() {
        // 이전 기수에 만들어진 신청이라도 두 사람이 지금 활동 회원이면 수락할 수 있다. 받은 회원은 커피챗을 닫아 두었다.
        fixture.deeper(7, open = false)
        val fromPrevious = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 7, requestedAt = NOW.minusSeconds(60), cohortId = PREVIOUS_COHORT))
        assertThat(service.accept(MemberId(7), fromPrevious, accept(MONDAY_19)).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(fixture.requestCount("coffee_chat_request_id = ${fromPrevious.value} and cohort_id = $PREVIOUS_COHORT")).isEqualTo(1)

        // 현재 기수에서 활동 정지된 회원, 이전 기수에만 소속된 회원
        fixture.deepers.member(13, part = "SERVER")
        fixture.deepers.join(13, CURRENT_COHORT, activity = "SUSPENDED")
        fixture.deepers.member(10, part = "SERVER")
        fixture.deepers.join(10, PREVIOUS_COHORT)
        val fromSuspended = CoffeeChatRequestId(fixture.request(requesterId = 13, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
        val toFormer = CoffeeChatRequestId(fixture.request(requesterId = 3, receiverId = 10, requestedAt = NOW.minusSeconds(60)))

        // 상대가 자격이 없으면 409-11, 응답하는 본인이 자격이 없으면 MEMBER-404-04.
        assertCode("COFFEE_CHAT_REQUEST-409-11") { service.accept(receiver, fromSuspended, accept(MONDAY_20)) }
        assertCode("MEMBER-404-04") { service.accept(MemberId(10), toFormer, accept(MONDAY_20)) }
        assertThat(fixture.requestCount("status = 'PENDING'")).isEqualTo(2)
        // 자격을 잃은 당사자도 거절과 철회는 할 수 있다.
        assertThat(service.reject(MemberId(10), toFormer, reject()).status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(service.withdraw(MemberId(13), fromSuspended).status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
    }

    @Test
    fun `활성 기수가 없으면 이전 기수의 활동과 역할이 남아 있어도 수락되지 않고 확정과 알림과 오픈채팅 공개가 생기지 않는다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
        val confirmed = CoffeeChatRequestId(fixture.request(requesterId = 3, receiverId = 4, requestedAt = NOW.minusSeconds(60)))
        val first = service.accept(MemberId(4), confirmed, accept(MONDAY_19))
        clearNotifications()
        val before = fixture.requestRow(id.value)
        // 기수 행과 두 회원의 19기 활동·역할은 그대로 두고 활성 기수만 없앤다. 번호가 가장 큰 기수도 19기다.
        jdbc.update("update cohorts set is_active = false")

        assertCode("COHORT-404-1") { service.accept(receiver, id, accept(MONDAY_19)) }

        assertThat(fixture.requestRow(id.value)).isEqualTo(before)
        assertThat(fixture.notificationCount()).isZero()
        listOf(requester, receiver).forEach { memberId ->
            val detail = queries.getDetail(memberId, id)
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
            assertThat(detail.openChatUrl).isNull()
        }
        // 이미 확정된 신청의 같은 재전송은 그대로 성공하고 알림이 더 생기지 않는다.
        assertThat(service.accept(MemberId(4), confirmed, accept(MONDAY_19))).isEqualTo(first)
        assertThat(fixture.notificationCount()).isZero()

        // 활성 기수가 생기면 같은 신청을 수락할 수 있다.
        fixture.deepers.activateCohort(CURRENT_COHORT)
        assertThat(service.accept(receiver, id, accept(MONDAY_19)).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(fixture.notificationCount()).isEqualTo(2)
    }

    @Test
    fun `후보가 아닌 일시와 지난 후보와 차례가 아닌 회원의 수락은 아무것도 바꾸지 않는다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minusSeconds(60), responseDueAt = SECOND_PROPOSED_AT.plusSeconds(3600)))
        val before = fixture.requestRow(id.value)

        assertCode("COFFEE_CHAT_REQUEST-409-09") { service.accept(receiver, id, accept("2027-01-04T19:30:00+09:00")) }
        assertCode("COFFEE_CHAT_REQUEST-403-01") { service.accept(requester, id, accept()) }
        assertCode("COFFEE_CHAT_REQUEST-403-01") { service.reject(requester, id, reject()) }
        assertCode("COFFEE_CHAT_REQUEST-403-02") { service.withdraw(receiver, id) }
        assertCode(NOT_FOUND) { service.accept(stranger, id, accept()) }
        assertCode(NOT_FOUND) { service.reject(stranger, id, reject()) }
        assertCode(NOT_FOUND) { service.withdraw(stranger, id) }
        clock.now = FIRST_PROPOSED_AT
        assertCode("COFFEE_CHAT_REQUEST-409-10") { service.accept(receiver, id, accept(MONDAY_19)) }

        assertThat(fixture.requestRow(id.value)).isEqualTo(before)
        assertThat(fixture.notificationCount()).isZero()
        // 첫 후보가 지나도 남은 후보로는 확정할 수 있다.
        assertThat(service.accept(receiver, id, accept(MONDAY_20)).confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
    }

    // ---------- 거절 ----------

    @Test
    fun `거절하면 사유가 저장되지만 응답과 상세와 알림 어디에도 나가지 않고 신청자에게 알림이 한 건 생긴다`() {
        val id = create()
        clearNotifications()
        val secret = "개인 사정으로 이번에는 어렵습니다"
        clock.now = NOW.plusSeconds(3 * 3600)

        val response = service.reject(receiver, id, reject(CoffeeChatRejectReason.CUSTOM, secret))

        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
        assertThat(response.statusChangedAt).isEqualTo(NOW.plusSeconds(3 * 3600))
        assertThat(response.confirmedStartAt).isNull()
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("REJECTED")
        assertThat(row["status_changed_at"]).isEqualTo("2026-12-29 06:00:00.000000")
        assertThat(row["reject_reason"]).isEqualTo("CUSTOM")
        assertThat(row["reject_reason_detail"]).isEqualTo(secret)
        assertThat(row["confirmed_start_at"]).isNull()

        val notification = notifications().single()
        assertThat("${notification["recipient_member_id"]} ${notification["type"]} ${notification["category"]}")
            .isEqualTo("1 REQUEST_REJECTED SENT")
        assertThat(notification["dedup_key"]).isEqualTo("coffee-chat:request:${id.value}:rejected")
        // 거절 응답, 두 당사자의 상세, 알림 행, 알림함 목록, 저장소가 돌려주는 신청 어디에도 사유가 없다.
        val exposed =
            listOf(
                mapper.writeValueAsString(response),
                mapper.writeValueAsString(queries.getDetail(requester, id)),
                mapper.writeValueAsString(queries.getDetail(receiver, id)),
                notification.values.joinToString("\n"),
                mapper.writeValueAsString(inbox(requester)),
                mapper.writeValueAsString(inbox(receiver)),
                requestPort.findById(id).toString(),
            )
        exposed.forEach { text -> assertThat(text).doesNotContain(secret, "개인 사정", "CUSTOM", "rejectReason", "open.kakao") }
        assertThat(queries.getDetail(requester, id).openChatUrl).isNull()
        assertCode(PROCESSED) { service.reject(receiver, id, reject()) }
        assertThat(fixture.requestRow(id.value)).isEqualTo(row)
    }

    @Test
    fun `거절된 시각부터 7일 동안 같은 상대에게 다시 신청할 수 없고 상세의 재신청 가능 시각이 같은 값을 준다`() {
        val id = create()
        val rejectedAt = NOW.plusSeconds(3 * 3600)
        clock.now = rejectedAt
        service.reject(receiver, id, reject(CoffeeChatRejectReason.NO_CAPACITY))
        assertThat(fixture.requestRow(id.value)["reject_reason"]).isEqualTo("NO_CAPACITY")
        assertThat(fixture.requestRow(id.value)["reject_reason_detail"]).isNull()

        // 재신청 제한은 신청 시각이 아니라 거절 시각(status_changed_at)부터 센다.
        val reapplyAt = rejectedAt.plus(Duration.ofDays(7))
        val eligibility = eligibilityChecker.check(requester, receiver)
        assertThat(eligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN)
        assertThat(eligibility.reapplyAvailableAt).isEqualTo(reapplyAt)
        assertThat(queries.getDetail(requester, id).reapplyAvailableAt).isEqualTo(reapplyAt)
        assertThat(queries.getDetail(receiver, id).reapplyAvailableAt).isNull()
        // 거절된 신청은 대기 한도에서 빠진다.
        assertThat(fixture.sentPendingCount(1)).isZero()

        // 신청 시각 + 7일은 지났지만 거절 시각 + 7일은 아직이다.
        clock.now = NOW.plus(Duration.ofDays(7)).plusSeconds(60)
        assertCode("COFFEE_CHAT_REQUEST-409-04") { createService.create(requester, nextWeekBody()) }
        clock.now = reapplyAt
        assertThat(createService.create(requester, nextWeekBody()).created).isTrue()
        // 받은 회원이 신청자에게 보내는 방향에는 제한이 없었다.
        assertThat(eligibilityChecker.check(receiver, requester).isRequestable).isTrue()
    }

    @Test
    fun `알림을 받을 상대가 탈퇴했거나 현재 기수 활동 회원이 아니어도 거절과 철회는 처리되고 수락만 409-11 로 막힌다`() {
        // 회원 행이 남아 있는 상대의 세 가지 상태. 영구 삭제된 상대는 신청도 함께 지워지므로 여기에 없다.
        val counterpartStates =
            listOf<Pair<String, (Long) -> Unit>>(
                "탈퇴" to { id -> fixture.markWithdrawn(id, NOW.minusSeconds(30)) },
                "이전 기수에만 소속" to { id ->
                    jdbc.update("delete from member_cohort_activities where member_id = ?", id)
                    jdbc.update("delete from member_roles where member_id = ?", id)
                    jdbc.update("delete from member_cohorts where member_id = ?", id)
                    fixture.deepers.join(id, PREVIOUS_COHORT)
                },
                "현재 기수 활동 정지" to { id ->
                    jdbc.update("update member_cohort_activities set status = 'SUSPENDED' where member_id = ?", id)
                },
            )
        counterpartStates.forEachIndexed { index, (state, change) ->
            clearRequests()
            val gone = 400L + index
            fixture.deeper(gone)
            // 상대가 신청자인 신청(내가 거절·수락), 상대가 받은 회원인 신청(내가 철회)
            val toAccept = CoffeeChatRequestId(fixture.request(requesterId = gone, receiverId = 3, requestedAt = NOW.minusSeconds(60)))
            val toReject = CoffeeChatRequestId(fixture.request(requesterId = gone, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
            val toWithdraw = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = gone, requestedAt = NOW.minusSeconds(60)))
            change(gone)

            assertCode("COFFEE_CHAT_REQUEST-409-11", "$state 수락") { service.accept(stranger, toAccept, accept()) }
            assertThat(fixture.requestRow(toAccept.value)["status"]).describedAs("$state 수락").isEqualTo("PENDING")
            assertThat(fixture.notificationCount()).describedAs("$state 수락 알림").isZero()

            assertThat(service.reject(receiver, toReject, reject()).status).describedAs("$state 거절").isEqualTo(CoffeeChatRequestStatus.REJECTED)
            assertThat(service.withdraw(requester, toWithdraw).status).describedAs("$state 철회").isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)

            assertThat(fixture.requestRow(toReject.value)["status"]).describedAs("$state 거절").isEqualTo("REJECTED")
            assertThat(fixture.requestRow(toWithdraw.value)["status"]).describedAs("$state 철회").isEqualTo("WITHDRAWN")
            // 알림함 기록은 수신자의 회원 행이 있는지만 본다. 탈퇴했거나 활동 회원이 아니어도 행이 남아 있으면 알림이 기록된다.
            assertThat(notifications().map { "${it["recipient_member_id"]} ${it["type"]}" })
                .describedAs("$state 알림")
                .containsExactlyInAnyOrder("$gone REQUEST_REJECTED", "$gone REQUEST_WITHDRAWN")
        }
    }

    @Test
    fun `탈퇴한 회원의 열람 수락 거절 철회는 MEMBER-404-04 로 끝나고 신청과 알림은 그대로다`() {
        val leaving = 410L
        fixture.deeper(leaving)
        val received = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = leaving, requestedAt = NOW.minusSeconds(60)))
        val sent = CoffeeChatRequestId(fixture.request(requesterId = leaving, receiverId = 2, requestedAt = NOW.minusSeconds(60)))
        val before = listOf(received, sent).map { fixture.requestRow(it.value) }
        fixture.markWithdrawn(leaving, NOW.minusSeconds(30))

        assertCode("MEMBER-404-04") { service.recordFirstView(MemberId(leaving), received) }
        assertCode("MEMBER-404-04") { service.accept(MemberId(leaving), received, accept()) }
        assertCode("MEMBER-404-04") { service.reject(MemberId(leaving), received, reject()) }
        assertCode("MEMBER-404-04") { service.withdraw(MemberId(leaving), sent) }

        assertThat(listOf(received, sent).map { fixture.requestRow(it.value) }).isEqualTo(before)
        assertThat(fixture.notificationCount()).isZero()
        // 남은 상대는 그 신청을 그대로 철회하거나 거절할 수 있다.
        assertThat(service.withdraw(requester, received).status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(service.reject(receiver, sent, reject()).status).isEqualTo(CoffeeChatRequestStatus.REJECTED)
    }

    // ---------- 철회 ----------

    @Test
    fun `철회하면 철회 상태가 되고 받은 회원에게 알림이 한 건 생기며 대기 한도에서 빠지고 바로 다시 신청할 수 있다`() {
        val id = create()
        createService.create(requester, body(receiverMemberId = 3))
        createService.create(requester, body(receiverMemberId = 4))
        assertCode("COFFEE_CHAT_REQUEST-409-02") { createService.create(requester, body(receiverMemberId = 5)) }
        clearNotifications()
        clock.now = NOW.plusSeconds(600)

        val response = service.withdraw(requester, id)

        assertThat(response.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(response.statusChangedAt).isEqualTo(NOW.plusSeconds(600))
        assertThat(response.availableActions).isEmpty()
        val row = fixture.requestRow(id.value)
        assertThat(row["status"]).isEqualTo("WITHDRAWN")
        assertThat(row["status_changed_at"]).isEqualTo("2026-12-29 03:10:00.000000")
        assertThat(row["reject_reason"]).isNull()
        assertThat(row["confirmed_start_at"]).isNull()
        val notification = notifications().single()
        assertThat("${notification["recipient_member_id"]} ${notification["type"]} ${notification["category"]}")
            .isEqualTo("2 REQUEST_WITHDRAWN RECEIVED")
        assertThat(notification["dedup_key"]).isEqualTo("coffee-chat:request:${id.value}:withdrawn")
        assertThat(mapper.readTree(notification["payload"].toString())["counterpartMemberId"].asText()).isEqualTo("1")

        // 철회에는 재신청 제한이 없고 대기 한도가 한 자리 빈다.
        assertThat(fixture.sentPendingCount(1)).isEqualTo(2)
        val eligibility = eligibilityChecker.check(requester, receiver)
        assertThat(eligibility.isRequestable).isTrue()
        assertThat(eligibility.reapplyAvailableAt).isNull()
        listOf(requester, receiver).forEach { viewer ->
            val detail = queries.getDetail(viewer, id)
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
            assertThat(detail.availableActions).isEmpty()
            assertThat(detail.openChatUrl).isNull()
            assertThat(detail.reapplyAvailableAt).isNull()
        }
        assertThat(createService.create(requester, body()).created).isTrue()
        assertCode("COFFEE_CHAT_REQUEST-409-02") { createService.create(requester, body(receiverMemberId = 5)) }
        // 철회한 신청은 다시 철회하거나 응답할 수 없다.
        assertCode(PROCESSED) { service.withdraw(requester, id) }
        assertCode(PROCESSED) { service.accept(receiver, id, accept()) }
        assertCode(PROCESSED) { service.reject(receiver, id, reject()) }
        assertThat(fixture.requestRow(id.value)).isEqualTo(row)
    }

    @Test
    fun `철회한 신청과 같은 요청 키로 다시 보내면 철회 상태인 처음 신청을 그대로 돌려준다`() {
        val key = "00000000-0000-4000-8000-000000000859"
        val created = createService.create(requester, body(requestKey = key)).response
        service.withdraw(requester, CoffeeChatRequestId(created.requestId))

        val replayed = createService.create(requester, body(requestKey = key))

        assertThat(replayed.created).isFalse()
        assertThat(replayed.response.requestId).isEqualTo(created.requestId)
        assertThat(replayed.response.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(fixture.requestCount()).isEqualTo(1)
    }

    // ---------- 트랜잭션 ----------

    @Test
    fun `응답을 감싼 트랜잭션이 롤백되면 상태 변경과 열람 시각과 알림이 함께 사라진다`() {
        val id = create()
        val before = fixture.requestRow(id.value)
        val notificationsBefore = fixture.notificationCount()

        listOf<Pair<String, () -> Unit>>(
            "열람" to { service.recordFirstView(receiver, id) },
            "수락" to { service.accept(receiver, id, accept()) },
            "거절" to { service.reject(receiver, id, reject(CoffeeChatRejectReason.CUSTOM, "사유")) },
            "철회" to { service.withdraw(requester, id) },
        ).forEach { (description, action) ->
            assertThatThrownBy {
                readCommitted().executeWithoutResult {
                    action()
                    // 같은 트랜잭션 안에서는 변경과 알림이 보인다.
                    assertThat(fixture.requestRow(id.value)).describedAs(description).isNotEqualTo(before)
                    assertThat(fixture.notificationCount()).describedAs(description).isGreaterThan(notificationsBefore)
                    throw IllegalStateException("$description 후처리 실패")
                }
            }.isInstanceOf(IllegalStateException::class.java)

            assertThat(fixture.requestRow(id.value)).describedAs(description).isEqualTo(before)
            assertThat(fixture.notificationCount()).describedAs(description).isEqualTo(notificationsBefore)
        }
        // 롤백 뒤에는 처음 그대로라 다시 응답할 수 있다.
        assertThat(service.accept(receiver, id, accept()).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    // ---------- 알림함 ----------

    @Test
    fun `알림함 목록에 신청의 지금 상태와 알림함 주인이 할 수 있는 행동이 붙는다`() {
        val id = create()
        val pendingOfReceiver = inbox(receiver).single()
        assertThat(pendingOfReceiver.type).isEqualTo("REQUEST_RECEIVED")
        assertThat(pendingOfReceiver.targetStatus).isEqualTo("PENDING")
        assertThat(pendingOfReceiver.availableActions).containsExactly("ACCEPT", "REJECT")
        assertThat(inbox(requester).single().availableActions).containsExactly("WITHDRAW")

        clock.now = NOW.plusSeconds(60)
        service.recordFirstView(receiver, id)
        clock.now = NOW.plusSeconds(120)
        service.accept(receiver, id, accept())

        // 같은 신청을 가리키는 알림은 모두 지금 상태(확정)를 보여 주고 행동이 없다.
        val ofRequester = inbox(requester)
        assertThat(ofRequester.map { it.type }).containsExactly("REQUEST_CONFIRMED", "REQUEST_VIEWED", "REQUEST_SENT")
        assertThat(ofRequester).allSatisfy {
            assertThat(it.targetStatus).isEqualTo("CONFIRMED")
            assertThat(it.availableActions).isEmpty()
        }
        assertThat(inbox(receiver).map { it.type }).containsExactly("REQUEST_CONFIRMED", "REQUEST_RECEIVED")
        assertThat(inbox(stranger)).isEmpty()

        // 응답 기한이 지난 대기 신청은 만료로 보이고 행동이 없다.
        val overdue = fixture.request(requesterId = 4, receiverId = 5, requestedAt = NOW.minus(Duration.ofDays(8)))
        seedNotification(recipientId = 5, requestId = overdue)
        val expired = inbox(MemberId(5)).single()
        assertThat(expired.targetStatus).isEqualTo("EXPIRED")
        assertThat(expired.availableActions).isEmpty()
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `열람하고 확정하고 거절한 신청이 있는 회원도 영구 삭제되고 상대의 알림은 행동 없이 남는다`() {
        val confirmed = create()
        service.recordFirstView(receiver, confirmed)
        service.accept(receiver, confirmed, accept())
        // 회원 1 과 2 는 월요일 19:00 에 확정된 약속이 있다. 두 사람이 끼는 새 신청은 그 시각을 후보로 쓸 수 없다(409-16).
        val later = { receiverId: Long ->
            body(receiverMemberId = receiverId, firstProposedAt = MONDAY_20, secondProposedAt = "2027-01-04T20:30:00+09:00")
        }
        val rejected = CoffeeChatRequestId(createService.create(stranger, later(2)).response.requestId)
        service.reject(receiver, rejected, reject(CoffeeChatRejectReason.CUSTOM, "어렵습니다"))
        val withdrawn = CoffeeChatRequestId(createService.create(receiver, later(4)).response.requestId)
        service.withdraw(receiver, withdrawn)
        val unrelated = CoffeeChatRequestId(createService.create(requester, later(3)).response.requestId)
        service.accept(stranger, unrelated, accept(MONDAY_20))
        val notificationsOfRequester = fixture.notificationCount("recipient_member_id = 1")

        purgeService.purge(2, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.requestCount("requester_member_id = 2 or receiver_member_id = 2")).isZero()
        assertThat(fixture.notificationCount("recipient_member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()
        // 다른 회원끼리 확정한 신청은 그대로다.
        assertThat(jdbc.queryForList("select coffee_chat_request_id from coffee_chat_requests", Long::class.java))
            .containsExactly(unrelated.value)
        assertThat(fixture.requestRow(unrelated.value)["status"]).isEqualTo("CONFIRMED")
        assertThat(fixture.roundCount()).isEqualTo(1)
        // 상대의 알림은 남지만, 지워진 신청을 가리키는 알림에는 상태도 행동도 없다.
        assertThat(fixture.notificationCount("recipient_member_id = 1")).isEqualTo(notificationsOfRequester)
        val ofRequester = inbox(requester)
        assertThat(ofRequester.filter { it.targetId == confirmed.value }).isNotEmpty().allSatisfy {
            assertThat(it.targetStatus).isNull()
            assertThat(it.availableActions).isEmpty()
        }
        assertThat(ofRequester.filter { it.targetId == unrelated.value }).isNotEmpty().allSatisfy {
            assertThat(it.targetStatus).isEqualTo("CONFIRMED")
        }
        // 지워진 신청은 남은 당사자에게도 없는 신청이다.
        assertCode(NOT_FOUND) { queries.getDetail(requester, confirmed) }
        assertCode(NOT_FOUND) { service.withdraw(requester, confirmed) }
        // 삭제된 회원과의 확정 약속이 사라졌으므로 남은 회원은 그 시각에 다른 약속을 확정할 수 있다.
        val again = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW))
        assertThat(service.accept(MemberId(4), again, accept(MONDAY_19)).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    /** 서비스로 1 → 2 신청을 만든다. */
    private fun create(): CoffeeChatRequestId = CoffeeChatRequestId(createService.create(requester, body()).response.requestId)

    private fun accept(selectedProposedAt: String = MONDAY_19) = CoffeeChatRequestAcceptRequest(selectedProposedAt)

    private fun reject(
        reason: CoffeeChatRejectReason = CoffeeChatRejectReason.SCHEDULE_MISMATCH,
        detail: String? = null,
    ) = CoffeeChatRequestRejectRequest(reason, detail)

    private fun rejection(): CoffeeChatRejection = CoffeeChatRejection.of(CoffeeChatRejectReason.SCHEDULE_MISMATCH, null)

    /** 그다음 주 월요일 19:00, 20:00 KST. 시계를 7일 넘게 옮긴 뒤에도 미래인 후보다. */
    private fun nextWeekBody() = body(firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00")

    private fun inbox(memberId: MemberId) = inboxQueries.getNotifications(memberId, InboxNotificationArea.COFFEE_CHAT, InboxNotificationFilter.ALL, null, 20).notifications

    private fun notifications(): List<Map<String, Any?>> =
        jdbc.queryForList(
            "select recipient_member_id, type, category, target_type, target_id, title, body, payload, dedup_key, " +
                "push_requested, cast(occurred_at as char) as occurred from inbox_notifications order by recipient_member_id",
        )

    /** 서비스를 거치지 않고 신청을 가리키는 알림 한 건을 넣는다. */
    private fun seedNotification(
        recipientId: Long,
        requestId: Long,
    ) {
        readCommitted().executeWithoutResult {
            jdbc.update(
                "insert into inbox_notifications (recipient_member_id, area, type, category, target_type, target_id, title, body, " +
                    "payload, dedup_key, push_requested, occurred_at, created_at) " +
                    "values (?, 'COFFEE_CHAT', 'REQUEST_RECEIVED', 'RECEIVED', 'COFFEE_CHAT_REQUEST', ?, '제목', '본문', '{}', ?, false, ?, ?)",
                recipientId,
                requestId,
                "coffee-chat:request:$requestId:seed",
                fixture.utc(clock.instant()),
                fixture.utc(clock.instant()),
            )
        }
    }

    /** 신청 생성이 만든 알림을 치워, 그 뒤의 응답이 만든 알림만 보이게 한다. */
    private fun clearNotifications() {
        jdbc.execute("delete from inbox_notifications")
    }

    private fun clearRequests() {
        jdbc.execute("delete from coffee_chat_request_rounds")
        jdbc.execute("delete from coffee_chat_requests")
        jdbc.execute("delete from inbox_notifications")
    }

    private fun columnCount(): Int =
        fixture.count(
            "select count(*) from information_schema.COLUMNS where TABLE_SCHEMA = database() and TABLE_NAME = 'coffee_chat_requests'",
        )

    /** 응답용 컬럼이 생기기 전의 구조에 신청 한 건과 1회차를 넣는다. */
    private fun insertBeforeResponseColumns(
        requesterId: Long,
        receiverId: Long,
        status: String,
    ): Long {
        jdbc.update(
            "insert into coffee_chat_requests (cohort_id, requester_member_id, requester_is_test_account, receiver_member_id, " +
                "status, status_changed_at, story, " +
                "place_name, place_address, place_map_url, open_chat_url, current_round_no, response_due_at, requested_at, " +
                "created_at, updated_at) values ($CURRENT_COHORT, ?, false, ?, ?, '2026-12-29 02:00:00', '$SEED_STORY', '카페', '서울', " +
                "'https://naver.me/seed', '$SEED_OPEN_CHAT_URL', 1, '2027-01-05 02:00:00', '2026-12-29 02:00:00', " +
                "'2026-12-29 02:00:00', '2026-12-29 02:00:00')",
            requesterId,
            receiverId,
            status,
        )
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    "select coffee_chat_request_id from coffee_chat_requests where requester_member_id = ? and receiver_member_id = ?",
                    Long::class.java,
                    requesterId,
                    receiverId,
                ),
            )
        jdbc.update(
            "insert into coffee_chat_request_rounds (coffee_chat_request_id, round_no, proposer_member_id, responder_member_id, " +
                "first_proposed_at, second_proposed_at, response_due_at, created_at) " +
                "values (?, 1, ?, ?, '2027-01-04 10:00:00', '2027-01-04 11:00:00', '2027-01-05 02:00:00', '2026-12-29 02:00:00')",
            id,
            requesterId,
            receiverId,
        )
        return id
    }

    /** MySQL 이 돌려주는 CHECK 식에서 백틱·괄호·문자셋 표기를 걷어내 스크립트에 적은 모양과 비교할 수 있게 한다. */
    private fun normalized(checkClause: String): String =
        checkClause
            .replace("`", "")
            .replace("(", "")
            .replace(")", "")
            .replace("_utf8mb4", "")
            .replace("\\'", "'")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun sqlErrorOf(thrown: Throwable): SQLException = generateSequence(thrown) { it.cause }.filterIsInstance<SQLException>().first()

    /** MySQL 이 [constraint] CHECK 위반(오류 3819)으로 거절했는지 확인한다. Spring 은 이 오류를 따로 분류하지 않는다. */
    private fun assertCheckViolation(
        constraint: String,
        block: () -> Unit,
    ) {
        val thrown = catchThrowable { block() }
        assertThat(thrown).describedAs(constraint).isInstanceOf(DataAccessException::class.java)
        val cause = sqlErrorOf(thrown)
        assertThat(cause.errorCode).describedAs(constraint).isEqualTo(ER_CHECK_CONSTRAINT_VIOLATED)
        assertThat(cause.message).contains(constraint)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun <T : Any> inTransaction(action: () -> T): T = readCommitted().execute { action() }!!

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
        private const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        private const val EXPIRED = "COFFEE_CHAT_REQUEST-409-07"
        private const val PROCESSED = "COFFEE_CHAT_REQUEST-409-08"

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
