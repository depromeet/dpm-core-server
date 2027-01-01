package core.it.coffeeChat.request

import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleProcessor
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.push.application.service.InboxPushRecoveryService
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.application.support.FakeInboxPushProvider
import core.application.support.MutableClock
import core.domain.coffeeChat.request.enums.CoffeeChatRejectReason
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.port.outbound.NotificationPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.FIRST_PROPOSED_AT
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.REMINDER_SQL
import core.it.coffeeChat.request.CoffeeChatRequestMySqlFixture.Companion.RESPONSE_SQL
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
import java.time.temporal.ChronoUnit

/**
 * 만료 전환, 24시간 무응답 안내, 직접 콕 찌르기, 48시간 자동 응답 리마인드, 약속 전날·당일 리마인드와 OS 푸시 연결을
 * 실제 MySQL 에서 검증한다. 신청·회차·처리 기록·푸시 발송 작업 테이블은 배포 SQL 로 만든 구조다.
 *
 * Fake 로는 볼 수 없는 것
 * - 처리 기록 스크립트가 기존 구조 위에 적용되고, 적어 둔 VERIFY 기대값과 맞으며, 유니크·외래키·CHECK 가 실제로 막는지
 * - 후보 조회가 DB 의 마이크로초 정밀도에서 경계(기한 시각, 정확히 24시간·48시간, 찌른 뒤 24시간)를 지키는지
 * - 만료 전환이 조건부 갱신으로 한 번만 일어나고 만료 시각이 응답 기한으로 저장되는지
 * - 상태 변경·처리 기록·알림·푸시 발송 작업이 한 트랜잭션으로 묶여 함께 롤백되는지
 * - 실제 발송 경로(가짜 공급자)에서 발송 직전 재검사가 의미 없어진 푸시를 걸러 내는지
 * - 회원 영구 삭제가 처리 기록과 발송 작업까지 지우는지
 *
 * 동시 실행의 순서와 교착은 [CoffeeChatRequestScheduleConcurrencyMySqlIntegrationTest] 가 본다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatRequestMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatRequestScheduleMySqlIntegrationTest {
    @Autowired lateinit var schedule: CoffeeChatRequestScheduleService

    @Autowired lateinit var processor: CoffeeChatRequestScheduleProcessor

    @Autowired lateinit var nudgeService: CoffeeChatRequestNudgeService

    @Autowired lateinit var responseService: CoffeeChatRequestResponseService

    @Autowired lateinit var createService: CoffeeChatRequestCommandService

    @Autowired lateinit var queries: CoffeeChatRequestQueryService

    @Autowired lateinit var inboxQueries: InboxNotificationQueryService

    @Autowired lateinit var reminderPort: CoffeeChatRequestReminderPersistencePort

    @Autowired lateinit var recovery: InboxPushRecoveryService

    @Autowired lateinit var provider: FakeInboxPushProvider

    @Autowired lateinit var dispatch: RecordedImmediateDispatch

    @Autowired lateinit var tokens: NotificationPersistencePort

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatRequestMySqlFixture

    private val requester = MemberId(1)
    private val receiver = MemberId(2)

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
        provider.reset()
        dispatch.requested.clear()
        dispatch.onRequested = {}
    }

    // ---------- 스키마 ----------

    @Test
    fun `처리 기록 스크립트의 VERIFY 조회는 스크립트에 적어 둔 기대값을 돌려준다`() {
        val results = DeploymentSqlSchema.verify(jdbc, REMINDER_SQL)

        assertThat(results).hasSize(5)
        assertThat(results[0].map { "${it["COLUMN_NAME"]} ${it["COLUMN_TYPE"]} ${it["IS_NULLABLE"]}" })
            .containsExactly(
                "coffee_chat_request_reminder_id bigint NO",
                "coffee_chat_request_id bigint NO",
                "round_no int NO",
                "kind varchar(30) NO",
                "processed_at datetime(6) NO",
            )
        assertThat(results[1].map { "${it["TABLE_NAME"]} ${it["INDEX_NAME"]} ${it["NON_UNIQUE"]} ${it["index_columns"]}" })
            .containsExactly(
                "coffee_chat_request_reminders PRIMARY 0 coffee_chat_request_reminder_id",
                "coffee_chat_request_reminders uk_coffee_chat_request_reminders_request_round_kind 0 " +
                    "coffee_chat_request_id,round_no,kind",
                "coffee_chat_requests idx_coffee_chat_requests_status_confirmed_start 1 status,confirmed_start_at",
                "coffee_chat_requests idx_coffee_chat_requests_status_response_due 1 status,response_due_at",
            )
        val foreignKey = results[2].single()
        assertThat(
            listOf("CONSTRAINT_NAME", "COLUMN_NAME", "REFERENCED_TABLE_NAME", "REFERENCED_COLUMN_NAME").map { foreignKey[it].toString() },
        ).containsExactly(
            "fk_coffee_chat_request_reminders_request",
            "coffee_chat_request_id",
            "coffee_chat_requests",
            "coffee_chat_request_id",
        )
        // 신청을 지울 때 처리 기록이 조용히 함께 지워지지 않는다.
        assertThat(foreignKey["DELETE_RULE"].toString()).isIn("NO ACTION", "RESTRICT")
        val check = results[3].single()
        assertThat("${check["CONSTRAINT_NAME"]} ${check["ENFORCED"]}").isEqualTo("chk_coffee_chat_request_reminders_round_no YES")
        assertThat(check["CHECK_CLAUSE"].toString().replace("`", "").replace("(", "").replace(")", "").trim())
            .isEqualTo("round_no >= 1")
        assertThat(results[4].single()["reminder_without_request"].toString()).isEqualTo("0")
    }

    @Test
    fun `처리 기록 스크립트는 응답 기능까지만 배포된 구조에 적용되고 다시 실행해도 그대로이며 그 전에 만든 신청도 대상이 된다`() {
        try {
            fixture.recreateRequestTablesWithoutResponseColumns()
            DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)
            assertThat(tableExists("coffee_chat_request_reminders")).isFalse()
            assertThat(requestIndexes()).noneMatch { it.startsWith("idx_coffee_chat_requests_status_") }
            // 스크립트를 적용하기 전에 만들어진 신청: 기한이 지난 것, 50시간째 응답이 없는 것.
            val overdue = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofDays(8)))
            val waiting = fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW.minus(Duration.ofHours(50)))
            val before = listOf(overdue, waiting).map { fixture.requestRow(it) }

            DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)

            assertThat(tableExists("coffee_chat_request_reminders")).isTrue()
            assertThat(requestIndexes())
                .contains("idx_coffee_chat_requests_status_response_due", "idx_coffee_chat_requests_status_confirmed_start")
            // 기존 행은 바뀌지 않고 처리 기록은 비어 있다.
            assertThat(listOf(overdue, waiting).map { fixture.requestRow(it) }).isEqualTo(before)
            assertThat(fixture.reminderCount()).isZero()

            // 미리 만들어 두는 예약 행이 없으므로 기존 신청이 그대로 대상이 된다.
            assertThat(schedule.expireOverdue()).isEqualTo(1)
            assertThat(schedule.noticeNoResponse()).isEqualTo(1)
            assertThat(schedule.remindResponse()).isEqualTo(1)
            assertThat(fixture.requestRow(overdue)["status"]).isEqualTo("EXPIRED")
            assertThat(reminders()).containsExactly(
                "$waiting 1 NO_RESPONSE_NOTICE ${at(NOW)}",
                "$waiting 1 RESPONSE_REMINDER ${at(NOW)}",
            )

            // 다시 실행하면 테이블과 인덱스는 건너뛰고 행도 그대로다.
            DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)
            assertThat(fixture.reminderCount()).isEqualTo(2)
            assertThat(DeploymentSqlSchema.verify(jdbc, REMINDER_SQL)[1]).hasSize(4)
            assertThat(DeploymentSqlSchema.verify(jdbc, REMINDER_SQL)[0]).hasSize(5)
        } finally {
            // 실패하더라도 뒤의 테스트가 온전한 구조에서 돌게 한다.
            fixture.recreateRequestTablesWithoutResponseColumns()
            DeploymentSqlSchema.apply(jdbc, RESPONSE_SQL)
            DeploymentSqlSchema.apply(jdbc, REMINDER_SQL)
        }
    }

    @Test
    fun `처리 기록은 신청과 회차와 종류마다 한 행이고 없는 신청과 0 회차는 막히며 기록이 남은 신청은 지워지지 않는다`() {
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW)
        fixture.reminder(id, "NUDGE", NOW)

        assertSqlError(ER_DUP_ENTRY, "uk_coffee_chat_request_reminders_request_round_kind") {
            fixture.reminder(id, "NUDGE", NOW.plusSeconds(1))
        }
        // 회차가 다르거나 종류가 다르면 따로 남는다.
        fixture.reminder(id, "NUDGE", NOW, roundNo = 2)
        fixture.reminder(id, "RESPONSE_REMINDER", NOW)
        assertSqlError(ER_NO_REFERENCED_ROW, "fk_coffee_chat_request_reminders_request") { fixture.reminder(999_999, "NUDGE", NOW) }
        assertSqlError(ER_CHECK_CONSTRAINT_VIOLATED, "chk_coffee_chat_request_reminders_round_no") {
            fixture.reminder(id, "MEETING_EVE", NOW, roundNo = 0)
        }
        jdbc.update("delete from coffee_chat_request_rounds where coffee_chat_request_id = ?", id)
        assertSqlError(ER_ROW_IS_REFERENCED, "fk_coffee_chat_request_reminders_request") {
            jdbc.update("delete from coffee_chat_requests where coffee_chat_request_id = ?", id)
        }
        assertThat(fixture.reminderCount()).isEqualTo(3)

        // 저장소는 이미 있으면 넣지 않고 false 를 돌려준다.
        val requestId = CoffeeChatRequestId(id)
        assertThat(inTransaction { reminderPort.recordIfAbsent(requestId, 1, CoffeeChatReminderKind.NUDGE, NOW.plusSeconds(5)) }).isFalse()
        assertThat(inTransaction { reminderPort.recordIfAbsent(requestId, 1, CoffeeChatReminderKind.MEETING_DAY, NOW.plusSeconds(5)) }).isTrue()
        assertThat(reminderPort.findRecords(listOf(requestId)).map { "${it.roundNo} ${it.kind} ${it.processedAt}" })
            .containsExactlyInAnyOrder(
                "1 NUDGE $NOW",
                "2 NUDGE $NOW",
                "1 RESPONSE_REMINDER $NOW",
                "1 MEETING_DAY ${NOW.plusSeconds(5)}",
            )
        // 쓰기는 트랜잭션 없이는 실행되지 않는다.
        assertThatThrownBy { reminderPort.recordIfAbsent(requestId, 3, CoffeeChatReminderKind.NUDGE, NOW) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
        assertThatThrownBy { reminderPort.expire(requestId, NOW) }
            .isInstanceOf(IllegalTransactionStateException::class.java)
    }

    // ---------- 만료 전환 ----------

    @Test
    fun `응답 기한이 된 대기 신청만 만료로 바꾸고 만료 시각은 응답 기한으로 남기며 신청자에게 푸시와 함께 알린다`() {
        val week = Duration.ofDays(7)
        val overdue = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(week).minusSeconds(3600))
        // 응답 기한이 정확히 지금인 신청과, 1마이크로초 남은 신청.
        val dueNow = fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW.minus(week))
        val almost = fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW.minus(week).plus(MICRO))
        val closed =
            listOf("CONFIRMED", "REJECTED", "WITHDRAWN", "EXPIRED").mapIndexed { index, status ->
                fixture.request(requesterId = 5, receiverId = 1L + index, status = status, requestedAt = NOW.minus(Duration.ofDays(9)))
            }
        val untouched = (closed + almost).associateWith { fixture.requestRow(it) }

        assertThat(schedule.expireOverdue()).isEqualTo(2)

        val expired = fixture.requestRow(overdue)
        assertThat(expired["status"]).isEqualTo("EXPIRED")
        // 만료 시각은 작업이 실행된 시각이 아니라 응답 기한이다.
        assertThat(expired["status_changed_at"]).isEqualTo(at(NOW.minusSeconds(3600)))
        assertThat(expired["updated_at"]).isEqualTo(at(NOW))
        assertThat(fixture.requestRow(dueNow)["status"]).isEqualTo("EXPIRED")
        assertThat(fixture.requestRow(dueNow)["status_changed_at"]).isEqualTo(at(NOW))
        untouched.forEach { (id, row) -> assertThat(fixture.requestRow(id)).describedAs("신청 $id").isEqualTo(row) }
        // 신청한 회원에게만 한 건씩, 푸시 발송 작업은 응답 기한에서 24시간 뒤까지 유효하다.
        assertThat(notifications()).containsExactly("1 REQUEST_EXPIRED $overdue PUSH", "1 REQUEST_EXPIRED $dueNow PUSH")
        assertThat(deliveries()).containsExactly(
            "1 REQUEST_EXPIRED PENDING ${at(NOW.minusSeconds(3600).plus(Duration.ofHours(24)))}",
            "1 REQUEST_EXPIRED PENDING ${at(NOW.plus(Duration.ofHours(24)))}",
        )
        assertThat(notificationRow(overdue, "REQUEST_EXPIRED")).containsExactly(
            "COFFEE_CHAT",
            "SENT",
            "COFFEE_CHAT_REQUEST",
            "coffee-chat:request:$overdue:expired",
            at(NOW),
        )
        // 만료는 처리 기록을 따로 남기지 않는다.
        assertThat(fixture.reminderCount()).isZero()

        // 다시 실행해도 바뀌는 것이 없다.
        assertThat(schedule.expireOverdue()).isZero()
        assertThat(fixture.notificationCount()).isEqualTo(2)
        assertThat(fixture.pushDeliveryCount()).isEqualTo(2)

        // 1마이크로초 뒤에는 남은 한 건도 만료된다.
        clock.now = NOW.plus(MICRO)
        assertThat(schedule.expireOverdue()).isEqualTo(1)
        assertThat(fixture.requestRow(almost)["status_changed_at"]).isEqualTo(at(NOW.plus(MICRO)))
    }

    @Test
    fun `만료 작업이 늦게 돌아도 재신청 제한은 응답 기한부터 7일이고 화면에 보이던 값과 같다`() {
        // 응답 기한이 이틀 전에 지났는데 아직 상태를 바꾸지 못한 신청.
        val dueAt = NOW.minus(Duration.ofDays(2))
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = dueAt.minus(Duration.ofDays(7))))
        val before = queries.getDetail(requester, id)
        assertThat(before.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(before.reapplyAvailableAt).isEqualTo(dueAt.plus(Duration.ofDays(7)))

        assertThat(schedule.expireOverdue()).isEqualTo(1)

        val after = queries.getDetail(requester, id)
        assertThat(after.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
        assertThat(after.reapplyAvailableAt).isEqualTo(before.reapplyAvailableAt)
        assertThat(after.availableActions).isEmpty()
        // 제한이 끝나기 직전까지는 같은 상대에게 다시 신청할 수 없고, 끝난 순간부터 할 수 있다.
        clock.now = dueAt.plus(Duration.ofDays(7)).minus(MICRO)
        assertCode(catchThrowable { createService.create(requester, body()) }, "COFFEE_CHAT_REQUEST-409-04")
        clock.now = dueAt.plus(Duration.ofDays(7))
        assertThat(createService.create(requester, body()).created).isTrue()
    }

    @Test
    fun `만료 갱신은 대기 중이고 기한이 된 신청에만 적용되고 한 번만 적용된다`() {
        val week = Duration.ofDays(7)
        val notDue = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(week).plus(MICRO))
        val confirmed = fixture.request(requesterId = 1, receiverId = 3, status = "CONFIRMED", requestedAt = NOW.minus(Duration.ofDays(9)))
        val rejected = fixture.request(requesterId = 1, receiverId = 4, status = "REJECTED", requestedAt = NOW.minus(Duration.ofDays(9)))
        val due = fixture.request(requesterId = 1, receiverId = 5, requestedAt = NOW.minus(week))
        val untouched = listOf(notDue, confirmed, rejected)
        val before = untouched.map { fixture.requestRow(it) }

        // 처리기의 재확인을 거치지 않고 저장소만 불러, 조건이 갱신문 자체에 걸려 있는지 본다.
        untouched.forEach { id ->
            assertThat(inTransaction { reminderPort.expire(CoffeeChatRequestId(id), NOW) }).describedAs("신청 $id").isFalse()
        }
        assertThat(untouched.map { fixture.requestRow(it) }).isEqualTo(before)

        assertThat(inTransaction { reminderPort.expire(CoffeeChatRequestId(due), NOW.plusSeconds(5)) }).isTrue()
        assertThat(fixture.requestRow(due)["status"]).isEqualTo("EXPIRED")
        assertThat(fixture.requestRow(due)["status_changed_at"]).isEqualTo(at(NOW))
        assertThat(fixture.requestRow(due)["updated_at"]).isEqualTo(at(NOW.plusSeconds(5)))
        assertThat(inTransaction { reminderPort.expire(CoffeeChatRequestId(due), NOW.plusSeconds(9)) }).isFalse()
        assertThat(fixture.requestRow(due)["updated_at"]).isEqualTo(at(NOW.plusSeconds(5)))
    }

    @Test
    fun `후보 조회는 신청 ID 순으로 묶음 크기만큼 읽고 다음 묶음은 마지막 ID 뒤부터 읽는다`() {
        val ids = (2L..6L).map { fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minus(Duration.ofDays(7))) }

        val first = reminderPort.findExpiryCandidates(NOW, null, 2)
        val second = reminderPort.findExpiryCandidates(NOW, first.last().requestId, 2)
        val third = reminderPort.findExpiryCandidates(NOW, second.last().requestId, 2)

        assertThat(first.map { it.requestId.value }).containsExactly(ids[0], ids[1])
        assertThat(first.map { "${it.requesterId.value} ${it.receiverId.value}" }).containsExactly("1 2", "1 3")
        assertThat(second.map { it.requestId.value }).containsExactly(ids[2], ids[3])
        assertThat(third.map { it.requestId.value }).containsExactly(ids[4])
        assertThat(reminderPort.findExpiryCandidates(NOW, third.last().requestId, 2)).isEmpty()
    }

    @Test
    fun `안내와 리마인드 후보는 기한 안의 대기 신청 가운데 이번 회차에 그 종류를 아직 처리하지 않은 것이다`() {
        val old = NOW.minus(Duration.ofHours(48))
        val fresh = fixture.request(requesterId = 1, receiverId = 2, requestedAt = old)
        val done = fixture.request(requesterId = 1, receiverId = 3, requestedAt = old)
        val otherKind = fixture.request(requesterId = 1, receiverId = 4, requestedAt = old)
        val otherRound = fixture.request(requesterId = 1, receiverId = 5, requestedAt = old)
        fixture.request(requesterId = 2, receiverId = 3, status = "CONFIRMED", requestedAt = old)
        fixture.request(requesterId = 2, receiverId = 4, status = "REJECTED", requestedAt = old)
        fixture.request(requesterId = 2, receiverId = 5, status = "WITHDRAWN", requestedAt = old)
        // 응답 기한이 바로 지금인 신청은 만료 대상이지 리마인드 대상이 아니다.
        fixture.request(requesterId = 3, receiverId = 4, requestedAt = NOW.minus(Duration.ofDays(7)))
        val lastMoment = fixture.request(requesterId = 3, receiverId = 5, requestedAt = NOW.minus(Duration.ofDays(7)).plus(MICRO))
        fixture.reminder(done, "RESPONSE_REMINDER", NOW.minusSeconds(60))
        fixture.reminder(otherKind, "NO_RESPONSE_NOTICE", NOW.minusSeconds(60))
        // 다른 회차의 기록은 이번 회차의 처리를 막지 않는다.
        fixture.reminder(otherRound, "RESPONSE_REMINDER", NOW.minusSeconds(60), roundNo = 2)

        assertThat(responseReminderCandidates()).containsExactly(fresh, otherKind, otherRound, lastMoment)
        val noticeCandidates =
            reminderPort
                .findPendingCandidates(
                    kind = CoffeeChatReminderKind.NO_RESPONSE_NOTICE,
                    requestedUntil = NOW.minus(Duration.ofHours(24)),
                    nudgedAfter = null,
                    now = NOW,
                    afterId = null,
                    limit = 10,
                ).map { it.requestId.value }
        assertThat(noticeCandidates).containsExactly(fresh, done, otherRound, lastMoment)
    }

    @Test
    fun `만남 리마인드 후보에 확정이 아닌 신청은 들어가지 않는다`() {
        val confirmed = fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)
        fixture.request(requesterId = 3, receiverId = 4, requestedAt = NOW)
        fixture.request(requesterId = 3, receiverId = 5, status = "REJECTED", requestedAt = NOW)
        // 확정이 풀렸는데 약속 시각이 남아 있는 행도 읽지 않는다.
        val released = fixture.request(requesterId = 4, receiverId = 5, status = "CONFIRMED", requestedAt = NOW)
        jdbc.update("update coffee_chat_requests set status = 'WITHDRAWN' where coffee_chat_request_id = ?", released)
        val now = FIRST_PROPOSED_AT.minus(Duration.ofHours(2))

        val found = reminderPort.findMeetingCandidates(now, now.plus(Duration.ofHours(28)), null, 10)

        assertThat(found.map { it.party.requestId.value }).containsExactly(confirmed)
    }

    @Test
    fun `만남 리마인드 후보는 약속이 지금보다 뒤이고 28시간 안인 확정 신청이다`() {
        val id =
            fixture.request(
                requesterId = 1,
                receiverId = 2,
                status = "CONFIRMED",
                requestedAt = NOW,
                statusChangedAt = NOW.plusSeconds(60),
            )
        fixture.request(requesterId = 3, receiverId = 4, requestedAt = NOW)
        val lookahead = Duration.ofHours(28)

        fun candidates(now: Instant) = reminderPort.findMeetingCandidates(now, now.plus(lookahead), null, 10)

        assertThat(candidates(FIRST_PROPOSED_AT.minus(lookahead).minus(MICRO))).isEmpty()
        val found = candidates(FIRST_PROPOSED_AT.minus(lookahead)).single()
        assertThat(found.party).isEqualTo(candidate(id, 1, 2))
        assertThat(found.roundNo).isEqualTo(1)
        assertThat(found.confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
        // 확정한 시각은 상태가 바뀐 시각이다. 확정할 때 이미 지난 리마인드를 가려내는 기준이다.
        assertThat(found.confirmedAt).isEqualTo(NOW.plusSeconds(60))
        assertThat(candidates(FIRST_PROPOSED_AT.minus(MICRO))).hasSize(1)
        assertThat(candidates(FIRST_PROPOSED_AT)).isEmpty()
    }

    // ---------- 24시간 무응답 안내 ----------

    @Test
    fun `신청 후 정확히 24시간이 된 신청부터 신청자에게 알림함으로만 한 번 안내한다`() {
        val day = Duration.ofHours(24)
        val exact = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(day))
        val young = fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW.minus(day).plus(MICRO))
        // 응답이 끝난 신청과 기한이 지난 신청은 대상이 아니다.
        fixture.request(requesterId = 1, receiverId = 4, status = "REJECTED", requestedAt = NOW.minus(Duration.ofDays(2)))
        fixture.request(requesterId = 1, receiverId = 5, requestedAt = NOW.minus(Duration.ofDays(7)))

        assertThat(schedule.noticeNoResponse()).isEqualTo(1)

        assertThat(reminders()).containsExactly("$exact 1 NO_RESPONSE_NOTICE ${at(NOW)}")
        assertThat(notifications()).containsExactly("1 REQUEST_NO_RESPONSE $exact INBOX")
        assertThat(notificationRow(exact, "REQUEST_NO_RESPONSE")).containsExactly(
            "COFFEE_CHAT",
            "SENT",
            "COFFEE_CHAT_REQUEST",
            "coffee-chat:request:$exact:round:1:no-response",
            at(NOW),
        )
        assertThat(fixture.pushDeliveryCount()).isZero()
        assertThat(dispatch.requested).isEmpty()
        assertThat(fixture.requestRow(exact)["status"]).isEqualTo("PENDING")

        assertThat(schedule.noticeNoResponse()).isZero()
        clock.now = NOW.plus(MICRO)
        assertThat(schedule.noticeNoResponse()).isEqualTo(1)
        assertThat(notifications()).containsExactly("1 REQUEST_NO_RESPONSE $exact INBOX", "1 REQUEST_NO_RESPONSE $young INBOX")
    }

    // ---------- 48시간 자동 응답 리마인드 ----------

    @Test
    fun `신청 후 정확히 48시간이 된 신청부터 응답할 회원에게 푸시와 함께 한 번 리마인드한다`() {
        val twoDays = Duration.ofHours(48)
        val exact = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(twoDays))
        val young = fixture.request(requesterId = 3, receiverId = 2, requestedAt = NOW.minus(twoDays).plus(MICRO))
        // 받은 회원이 이미 열어 본 신청도 응답이 없으면 대상이다.
        val viewed = fixture.request(requesterId = 4, receiverId = 5, requestedAt = NOW.minus(Duration.ofHours(60)))
        jdbc.update("update coffee_chat_requests set first_viewed_at = ? where coffee_chat_request_id = ?", at(NOW.minusSeconds(60)), viewed)

        assertThat(schedule.remindResponse()).isEqualTo(2)

        assertThat(reminders()).containsExactly("$exact 1 RESPONSE_REMINDER ${at(NOW)}", "$viewed 1 RESPONSE_REMINDER ${at(NOW)}")
        assertThat(notifications()).containsExactly(
            "2 REQUEST_RESPONSE_REMINDER $exact PUSH",
            "5 REQUEST_RESPONSE_REMINDER $viewed PUSH",
        )
        assertThat(notificationRow(exact, "REQUEST_RESPONSE_REMINDER")).containsExactly(
            "COFFEE_CHAT",
            "REMINDER",
            "COFFEE_CHAT_REQUEST",
            "coffee-chat:request:$exact:round:1:response-reminder",
            at(NOW),
        )
        // 푸시는 응답 기한까지만 유효하다.
        assertThat(deliveries()).containsExactly(
            "2 REQUEST_RESPONSE_REMINDER PENDING ${at(NOW.minus(twoDays).plus(Duration.ofDays(7)))}",
            "5 REQUEST_RESPONSE_REMINDER PENDING ${at(NOW.minus(Duration.ofHours(60)).plus(Duration.ofDays(7)))}",
        )
        assertThat(dispatch.requested).hasSize(2)

        assertThat(schedule.remindResponse()).isZero()
        clock.now = NOW.plus(MICRO)
        assertThat(schedule.remindResponse()).isEqualTo(1)
        assertThat(fixture.reminderCount("coffee_chat_request_id = $young")).isEqualTo(1)
        assertThat(fixture.pushDeliveryCount()).isEqualTo(3)
    }

    @Test
    fun `직접 찌른 뒤 24시간 동안은 후보에서 빠지고 정확히 24시간이 된 순간부터 한 번 리마인드한다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48))))
        nudgeService.nudge(requester, id)

        assertThat(responseReminderCandidates()).isEmpty()
        assertThat(schedule.remindResponse()).isZero()
        clock.now = NOW.plus(Duration.ofHours(24)).minus(MICRO)
        assertThat(responseReminderCandidates()).isEmpty()
        assertThat(schedule.remindResponse()).isZero()
        assertThat(fixture.pushDeliveryCount()).isZero()

        clock.now = NOW.plus(Duration.ofHours(24))
        assertThat(responseReminderCandidates()).containsExactly(id.value)
        assertThat(schedule.remindResponse()).isEqualTo(1)
        assertThat(schedule.remindResponse()).isZero()

        assertThat(reminders()).containsExactly(
            "${id.value} 1 NUDGE ${at(NOW)}",
            "${id.value} 1 RESPONSE_REMINDER ${at(NOW.plus(Duration.ofHours(24)))}",
        )
        assertThat(notifications()).containsExactly(
            "2 REQUEST_NUDGED ${id.value} INBOX",
            "2 REQUEST_RESPONSE_REMINDER ${id.value} PUSH",
        )
        // 받은 회원에게 가는 푸시는 한 건뿐이다.
        assertThat(fixture.pushDeliveryCount()).isEqualTo(1)
    }

    @Test
    fun `후보로 읽힌 뒤에 찔린 신청은 처리 직전의 재확인에서 걸러진다`() {
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)))
        val candidate = candidate(id, 1, 2)
        assertThat(responseReminderCandidates()).containsExactly(id)

        // 후보 조회와 처리 사이에 콕 찌르기가 끝났다.
        nudgeService.nudge(requester, CoffeeChatRequestId(id))

        assertThat(processor.remindResponse(candidate)).isFalse()
        assertThat(reminders()).containsExactly("$id 1 NUDGE ${at(NOW)}")
        assertThat(fixture.pushDeliveryCount()).isZero()
    }

    // ---------- 직접 콕 찌르기 ----------

    @Test
    fun `콕 찌르면 처리 기록과 받은 회원의 알림이 한 건씩 생기고 상세와 알림함의 행동에서 빠지며 다시 찌를 수 없다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48))))
        schedule.noticeNoResponse()
        assertThat(queries.getDetail(requester, id).availableActions)
            .containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
        assertThat(queries.getDetail(receiver, id).availableActions)
            .containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(inbox(requester).single().availableActions).containsExactly("WITHDRAW", "NUDGE")

        val state = nudgeService.nudge(requester, id)

        assertThat(state.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(state.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(reminders()).containsExactly("${id.value} 1 NO_RESPONSE_NOTICE ${at(NOW)}", "${id.value} 1 NUDGE ${at(NOW)}")
        assertThat(notifications()).containsExactly("1 REQUEST_NO_RESPONSE ${id.value} INBOX", "2 REQUEST_NUDGED ${id.value} INBOX")
        assertThat(notificationRow(id.value, "REQUEST_NUDGED")).containsExactly(
            "COFFEE_CHAT",
            "REMINDER",
            "COFFEE_CHAT_REQUEST",
            "coffee-chat:request:${id.value}:round:1:nudged",
            at(NOW),
        )
        // 직접 콕 찌르기는 OS 푸시를 만들지 않는다.
        assertThat(fixture.pushDeliveryCount()).isZero()
        assertThat(dispatch.requested).isEmpty()
        // 신청 행은 그대로다.
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("PENDING")
        assertThat(fixture.requestRow(id.value)["updated_at"]).isEqualTo(at(NOW.minus(Duration.ofHours(48))))
        assertThat(queries.getDetail(requester, id).availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(inbox(requester).single().availableActions).containsExactly("WITHDRAW")
        val nudged = inbox(receiver).single()
        assertThat(nudged.type).isEqualTo("REQUEST_NUDGED")
        assertThat(nudged.availableActions).containsExactly("ACCEPT", "REJECT")

        clock.now = NOW.plus(Duration.ofHours(30))
        assertCode(catchThrowable { nudgeService.nudge(requester, id) }, "COFFEE_CHAT_REQUEST-409-14")
        assertThat(fixture.reminderCount("kind = 'NUDGE'")).isEqualTo(1)
        assertThat(fixture.notificationCount("type = 'REQUEST_NUDGED'")).isEqualTo(1)
    }

    @Test
    fun `48시간이 되기 전과 응답 기한이 된 뒤와 받은 회원의 콕 찌르기는 아무것도 남기지 않는다`() {
        val id = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48)).plus(MICRO)))

        assertCode(catchThrowable { nudgeService.nudge(requester, id) }, "COFFEE_CHAT_REQUEST-409-13")
        clock.now = NOW.plus(MICRO)
        assertCode(catchThrowable { nudgeService.nudge(receiver, id) }, "COFFEE_CHAT_REQUEST-403-03")
        assertCode(catchThrowable { nudgeService.nudge(MemberId(3), id) }, "COFFEE_CHAT_REQUEST-404-02")
        clock.now = NOW.minus(Duration.ofHours(48)).plus(MICRO).plus(Duration.ofDays(7))
        assertCode(catchThrowable { nudgeService.nudge(requester, id) }, "COFFEE_CHAT_REQUEST-409-07")

        assertThat(fixture.reminderCount()).isZero()
        assertThat(fixture.notificationCount()).isZero()
    }

    // ---------- 만남 리마인드 ----------

    @Test
    fun `약속 전날 20시 KST 와 2시간 전에 두 당사자에게 푸시와 함께 한 번씩 리마인드한다`() {
        // 2027-01-04(월) 19:00 KST 약속
        val id = fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)

        clock.now = EVE_AT.minus(MICRO)
        assertThat(schedule.remindMeeting()).isZero()
        clock.now = EVE_AT
        assertThat(schedule.remindMeeting()).isEqualTo(1)
        assertThat(schedule.remindMeeting()).isZero()

        assertThat(reminders()).containsExactly("$id 1 MEETING_EVE ${at(EVE_AT)}")
        assertThat(notifications()).containsExactly("1 MEETING_EVE_REMINDER $id PUSH", "2 MEETING_EVE_REMINDER $id PUSH")
        assertThat(notificationRow(id, "MEETING_EVE_REMINDER", recipientId = 2)).containsExactly(
            "COFFEE_CHAT",
            "REMINDER",
            "COFFEE_CHAT_REQUEST",
            "coffee-chat:request:$id:round:1:meeting-eve",
            at(EVE_AT),
        )
        // 전날 리마인드의 푸시는 약속 날짜(KST)가 시작될 때까지만 유효하다.
        val midnight = Instant.parse("2027-01-03T15:00:00Z")
        assertThat(deliveries()).containsExactly(
            "1 MEETING_EVE_REMINDER PENDING ${at(midnight)}",
            "2 MEETING_EVE_REMINDER PENDING ${at(midnight)}",
        )

        clock.now = DAY_AT.minus(MICRO)
        assertThat(schedule.remindMeeting()).isZero()
        clock.now = DAY_AT
        assertThat(schedule.remindMeeting()).isEqualTo(1)
        assertThat(schedule.remindMeeting()).isZero()

        assertThat(reminders()).containsExactly("$id 1 MEETING_DAY ${at(DAY_AT)}", "$id 1 MEETING_EVE ${at(EVE_AT)}")
        assertThat(deliveries()).containsExactly(
            "1 MEETING_DAY_REMINDER PENDING ${at(FIRST_PROPOSED_AT)}",
            "1 MEETING_EVE_REMINDER PENDING ${at(midnight)}",
            "2 MEETING_DAY_REMINDER PENDING ${at(FIRST_PROPOSED_AT)}",
            "2 MEETING_EVE_REMINDER PENDING ${at(midnight)}",
        )
        // 약속이 시작된 뒤에는 대상에서 빠진다.
        clock.now = FIRST_PROPOSED_AT
        assertThat(schedule.remindMeeting()).isZero()
    }

    @Test
    fun `확정할 때 이미 지난 리마인드와 약속이 지난 리마인드와 확정이 아닌 신청의 리마인드는 보내지 않는다`() {
        // 전날 20시 뒤에 확정한 약속: 전날 리마인드는 없고 당일 리마인드만 있다.
        val lateConfirmed =
            fixture.request(
                requesterId = 1,
                receiverId = 2,
                status = "CONFIRMED",
                requestedAt = NOW,
                statusChangedAt = EVE_AT.plusSeconds(60),
            )
        // 약속 2시간 전보다 늦게 확정한 약속: 리마인드가 없다.
        fixture.request(requesterId = 3, receiverId = 4, status = "CONFIRMED", requestedAt = NOW, statusChangedAt = DAY_AT.plusSeconds(60))
        // 확정이 아닌 신청
        fixture.request(requesterId = 5, receiverId = 6, status = "WITHDRAWN", requestedAt = NOW)

        clock.now = EVE_AT.plusSeconds(120)
        assertThat(schedule.remindMeeting()).isZero()
        clock.now = DAY_AT.plusSeconds(120)
        assertThat(schedule.remindMeeting()).isEqualTo(1)

        assertThat(reminders()).containsExactly("$lateConfirmed 1 MEETING_DAY ${at(DAY_AT.plusSeconds(120))}")
        assertThat(notifications()).containsExactly(
            "1 MEETING_DAY_REMINDER $lateConfirmed PUSH",
            "2 MEETING_DAY_REMINDER $lateConfirmed PUSH",
        )
    }

    @Test
    fun `약속 10분 전에 뒤늦게 보낸 당일 리마인드도 약속 일시를 적고 알림함과 공급자로 나간 푸시의 문구가 같다`() {
        registerDevices(1, 2)
        val id = fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)
        clock.now = FIRST_PROPOSED_AT.minus(Duration.ofMinutes(10))

        assertThat(schedule.remindMeeting()).isEqualTo(1)
        assertThat(schedule.remindMeeting()).isZero()
        assertThat(recovery.processDue()).isEqualTo(2)
        assertThat(recovery.processDue()).isZero()

        val title = "커피챗 약속을 확인해 주세요"
        val body = "1월 4일 오후 7시에 커피챗이 예정되어 있어요."
        assertThat(
            jdbc.queryForList("select concat(recipient_member_id, '|', title, '|', body) from inbox_notifications where target_id = ? order by 1", String::class.java, id),
        ).containsExactly("1|$title|$body", "2|$title|$body")
        assertThat(provider.sendRequests.flatten().map { "${it.token}|${it.title}|${it.body}" })
            .containsExactlyInAnyOrder("device-1|$title|$body", "device-2|$title|$body")
    }

    @Test
    fun `서버가 멈췄다 켜지면 아직 의미 있는 알림만 뒤늦게 한 번씩 보낸다`() {
        // 주기 작업이 한 번도 돌지 못한 채 시간이 흐른 상황.
        val waiting = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofDays(4)))
        val answered =
            fixture.request(requesterId = 1, receiverId = 3, status = "REJECTED", requestedAt = NOW.minus(Duration.ofDays(4)))
        val overdue = fixture.request(requesterId = 1, receiverId = 4, requestedAt = NOW.minus(Duration.ofDays(8)))
        // 약속 당일(2시간 전을 지난 시각)에 켜졌다: 전날 리마인드는 버리고 당일 리마인드만 보낸다.
        val meeting = fixture.request(requesterId = 5, receiverId = 6, status = "CONFIRMED", requestedAt = NOW.minus(Duration.ofDays(4)))
        // 약속이 이미 지난 확정 신청
        fixture.request(
            requesterId = 3,
            receiverId = 4,
            status = "CONFIRMED",
            requestedAt = NOW.minus(Duration.ofDays(9)),
            firstProposedAt = NOW.minus(Duration.ofDays(1)),
            secondProposedAt = NOW.minus(Duration.ofDays(1)).plusSeconds(3600),
        )
        clock.now = DAY_AT.plusSeconds(1800)
        // 이 시각에는 waiting 도 기한(신청 + 7일)이 지나 만료 대상이다.
        assertThat(schedule.expireOverdue()).isEqualTo(2)
        assertThat(schedule.noticeNoResponse()).isZero()
        assertThat(schedule.remindResponse()).isZero()
        assertThat(schedule.remindMeeting()).isEqualTo(1)

        assertThat(notifications()).containsExactly(
            "1 REQUEST_EXPIRED $waiting PUSH",
            "1 REQUEST_EXPIRED $overdue PUSH",
            "5 MEETING_DAY_REMINDER $meeting PUSH",
            "6 MEETING_DAY_REMINDER $meeting PUSH",
        )
        assertThat(fixture.requestRow(answered)["status"]).isEqualTo("REJECTED")
        // 다시 켜져도 같은 알림은 생기지 않는다.
        assertThat(schedule.expireOverdue() + schedule.noticeNoResponse() + schedule.remindResponse() + schedule.remindMeeting()).isZero()
        assertThat(fixture.notificationCount()).isEqualTo(4)
    }

    @Test
    fun `멈춰 있던 동안 응답 없이 기한 안에 있는 신청은 안내와 리마인드를 뒤늦게 한 번씩 받는다`() {
        val waiting = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofDays(4)))

        assertThat(schedule.noticeNoResponse()).isEqualTo(1)
        assertThat(schedule.remindResponse()).isEqualTo(1)
        assertThat(schedule.noticeNoResponse() + schedule.remindResponse()).isZero()

        assertThat(notifications()).containsExactly("1 REQUEST_NO_RESPONSE $waiting INBOX", "2 REQUEST_RESPONSE_REMINDER $waiting PUSH")
    }

    @Test
    fun `처리 기록이 사라져 같은 신청이 다시 대상이 돼도 알림과 푸시 발송 작업은 늘지 않는다`() {
        val waiting = fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofDays(4)))
        schedule.noticeNoResponse()
        schedule.remindResponse()
        // 스크립트의 ROLLBACK 안내대로 테이블을 지웠다가 다시 배포한 상황과 같다.
        jdbc.execute("delete from coffee_chat_request_reminders")

        clock.now = NOW.plusSeconds(600)
        assertThat(schedule.noticeNoResponse()).isEqualTo(1)
        assertThat(schedule.remindResponse()).isEqualTo(1)

        assertThat(notifications()).containsExactly("1 REQUEST_NO_RESPONSE $waiting INBOX", "2 REQUEST_RESPONSE_REMINDER $waiting PUSH")
        assertThat(fixture.pushDeliveryCount()).isEqualTo(1)
    }

    // ---------- 실행 시간 상한 ----------

    @Test
    fun `만료 작업이 묶음 중간에 시간 상한에 닿으면 처리 중이던 신청까지만 커밋하고 남은 신청은 다음 실행에서 한 번씩 처리한다`() {
        val ids = (2L..6L).map { fixture.request(requesterId = 1, receiverId = it, requestedAt = NOW.minus(Duration.ofDays(8))) }
        val before = ids.associateWith { fixture.requestRow(it) }
        val budget = CoffeeChatRequestScheduleService.TIME_BUDGET
        // 두 번째 신청의 트랜잭션 안에서(만료 알림의 발송 작업을 남긴 직후) 시작한 지 30초가 된다.
        dispatch.onRequested = { if (dispatch.requested.size == 2) clock.now = NOW.plus(budget) }

        assertThat(schedule.expireOverdue()).isEqualTo(2)

        // 처리 중이던 두 번째 신청은 끝까지 커밋되고, 세 번째부터는 건드리지 않은 그대로다.
        assertThat(ids.take(2).map { fixture.requestRow(it)["status"] }).containsOnly("EXPIRED")
        ids.drop(2).forEach { assertThat(fixture.requestRow(it)).describedAs("신청 $it").isEqualTo(before[it]) }
        assertThat(notifications()).containsExactlyElementsOf(ids.take(2).map { "1 REQUEST_EXPIRED $it PUSH" })
        assertThat(fixture.pushDeliveryCount()).isEqualTo(2)

        // 다음 실행은 남은 세 건만 읽어 처리한다.
        dispatch.onRequested = {}
        assertThat(schedule.expireOverdue()).isEqualTo(3)

        assertThat(ids.map { fixture.requestRow(it)["status"] }).containsOnly("EXPIRED")
        assertThat(ids.map { fixture.requestRow(it)["updated_at"] }).containsExactly(
            at(NOW),
            at(NOW),
            at(NOW.plus(budget)),
            at(NOW.plus(budget)),
            at(NOW.plus(budget)),
        )
        assertThat(notifications()).containsExactlyElementsOf(ids.map { "1 REQUEST_EXPIRED $it PUSH" })
        assertThat(fixture.pushDeliveryCount()).isEqualTo(5)
        assertThat(schedule.expireOverdue()).isZero()
        assertThat(fixture.notificationCount()).isEqualTo(5)
    }

    @Test
    fun `만남 리마인드가 묶음 중간에 시간 상한에 닿으면 남은 약속은 기록 없이 남고 다음 실행에서 한 번씩 리마인드한다`() {
        val first = fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)
        val second = fixture.request(requesterId = 3, receiverId = 4, status = "CONFIRMED", requestedAt = NOW)
        val third = fixture.request(requesterId = 5, receiverId = 6, status = "CONFIRMED", requestedAt = NOW)
        val budget = CoffeeChatRequestScheduleService.TIME_BUDGET
        clock.now = EVE_AT
        // 첫 약속의 트랜잭션 안에서 시작한 지 30초가 된다.
        dispatch.onRequested = { clock.now = EVE_AT.plus(budget) }

        assertThat(schedule.remindMeeting()).isEqualTo(1)

        assertThat(reminders()).containsExactly("$first 1 MEETING_EVE ${at(EVE_AT)}")
        assertThat(notifications()).containsExactly("1 MEETING_EVE_REMINDER $first PUSH", "2 MEETING_EVE_REMINDER $first PUSH")
        assertThat(fixture.pushDeliveryCount()).isEqualTo(2)

        dispatch.onRequested = {}
        assertThat(schedule.remindMeeting()).isEqualTo(2)

        assertThat(reminders()).containsExactly(
            "$first 1 MEETING_EVE ${at(EVE_AT)}",
            "$second 1 MEETING_EVE ${at(EVE_AT.plus(budget))}",
            "$third 1 MEETING_EVE ${at(EVE_AT.plus(budget))}",
        )
        assertThat(notifications()).containsExactly(
            "1 MEETING_EVE_REMINDER $first PUSH",
            "2 MEETING_EVE_REMINDER $first PUSH",
            "3 MEETING_EVE_REMINDER $second PUSH",
            "4 MEETING_EVE_REMINDER $second PUSH",
            "5 MEETING_EVE_REMINDER $third PUSH",
            "6 MEETING_EVE_REMINDER $third PUSH",
        )
        assertThat(fixture.pushDeliveryCount()).isEqualTo(6)
        assertThat(schedule.remindMeeting()).isZero()
        assertThat(fixture.notificationCount()).isEqualTo(6)
    }

    // ---------- 트랜잭션 ----------

    @Test
    fun `처리를 감싼 트랜잭션이 롤백되면 상태 변경과 처리 기록과 알림과 푸시 발송 작업이 함께 사라진다`() {
        clock.now = EVE_AT
        val overdue = fixture.request(requesterId = 1, receiverId = 2, requestedAt = EVE_AT.minus(Duration.ofDays(8)))
        val waiting = fixture.request(requesterId = 1, receiverId = 3, requestedAt = EVE_AT.minus(Duration.ofHours(50)))
        val confirmed = fixture.request(requesterId = 4, receiverId = 5, status = "CONFIRMED", requestedAt = EVE_AT.minus(Duration.ofDays(3)))
        val before = listOf(overdue, waiting, confirmed).map { fixture.requestRow(it) }

        listOf<Triple<String, Boolean, () -> Boolean>>(
            Triple("만료", true) { processor.expire(candidate(overdue, 1, 2)) },
            Triple("무응답 안내", false) { processor.noticeNoResponse(candidate(waiting, 1, 3)) },
            Triple("응답 리마인드", true) { processor.remindResponse(candidate(waiting, 1, 3)) },
            Triple("전날 리마인드", true) { processor.remindMeeting(candidate(confirmed, 4, 5), CoffeeChatReminderKind.MEETING_EVE) },
            Triple("콕 찌르기", false) {
                nudgeService.nudge(requester, CoffeeChatRequestId(waiting))
                true
            },
        ).forEach { (description, withPush, action) ->
            assertThatThrownBy {
                readCommitted().executeWithoutResult {
                    assertThat(action()).describedAs(description).isTrue()
                    // 같은 트랜잭션 안에서는 알림과 발송 작업이 보인다.
                    assertThat(fixture.notificationCount()).describedAs(description).isGreaterThan(0)
                    assertThat(fixture.pushDeliveryCount() > 0).describedAs("$description 발송 작업").isEqualTo(withPush)
                    throw IllegalStateException("$description 후처리 실패")
                }
            }.isInstanceOf(IllegalStateException::class.java)

            assertThat(listOf(overdue, waiting, confirmed).map { fixture.requestRow(it) }).describedAs(description).isEqualTo(before)
            assertThat(fixture.reminderCount()).describedAs("$description 처리 기록").isZero()
            assertThat(fixture.notificationCount()).describedAs("$description 알림").isZero()
            assertThat(fixture.pushDeliveryCount()).describedAs("$description 발송 작업").isZero()
        }
        // 롤백 뒤에는 처음 그대로라 다음 주기에 다시 처리된다.
        assertThat(schedule.expireOverdue()).isEqualTo(1)
        assertThat(schedule.remindResponse()).isEqualTo(1)
        // 롤백된 처리의 발송 작업은 없으므로 복구 주기가 보낼 것도 그만큼만 있다.
        assertThat(fixture.pushDeliveryCount()).isEqualTo(2)
    }

    // ---------- OS 푸시 발송 ----------

    @Test
    fun `신청 도착과 확정과 거절은 알림과 같은 트랜잭션에서 발송 작업이 생기고 가짜 공급자로 나간다`() {
        registerDevices(1, 2, 3)
        val accepted = create(receiverId = 2)
        val rejected = create(receiverId = 3)
        // 신청 도착: 받은 회원에게만, 응답 기한까지 유효. 신청 완료(REQUEST_SENT)는 알림함에만 남는다.
        assertThat(deliveries()).containsExactly(
            "2 REQUEST_RECEIVED PENDING ${at(NOW.plus(Duration.ofDays(7)))}",
            "3 REQUEST_RECEIVED PENDING ${at(NOW.plus(Duration.ofDays(7)))}",
        )
        assertThat(dispatch.requested).hasSize(2)
        assertThat(provider.sentTokens).isEmpty()

        assertThat(recovery.processDue()).isEqualTo(2)
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("device-2", "device-3")

        provider.reset()
        clock.now = NOW.plusSeconds(60)
        responseService.accept(receiver, accepted, CoffeeChatRequestAcceptRequest(MONDAY_19))
        responseService.reject(
            MemberId(3),
            rejected,
            CoffeeChatRequestRejectRequest(CoffeeChatRejectReason.NO_CAPACITY, null),
        )
        // 확정: 두 당사자에게, 약속 시작까지 유효. 거절: 신청자에게, 거절한 시각부터 24시간 유효.
        assertThat(deliveries()).containsExactly(
            "1 REQUEST_CONFIRMED PENDING ${at(FIRST_PROPOSED_AT)}",
            "1 REQUEST_REJECTED PENDING ${at(NOW.plusSeconds(60).plus(Duration.ofHours(24)))}",
            "2 REQUEST_CONFIRMED PENDING ${at(FIRST_PROPOSED_AT)}",
            "2 REQUEST_RECEIVED COMPLETED ${at(NOW.plus(Duration.ofDays(7)))}",
            "3 REQUEST_RECEIVED COMPLETED ${at(NOW.plus(Duration.ofDays(7)))}",
        )

        assertThat(recovery.processDue()).isEqualTo(3)
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("device-1", "device-1", "device-2")
        assertThat(fixture.pushDeliveryCount("d.status = 'COMPLETED'")).isEqualTo(5)
        // 최초 열람과 철회는 발송 작업을 만들지 않는다.
        val other = create(receiverId = 4, firstProposedAt = "2027-01-11T19:00:00+09:00", secondProposedAt = "2027-01-11T20:00:00+09:00")
        responseService.recordFirstView(MemberId(4), other)
        responseService.withdraw(requester, other)
        assertThat(fixture.pushDeliveryCount("n.type in ('REQUEST_SENT', 'REQUEST_VIEWED', 'REQUEST_WITHDRAWN')")).isZero()
    }

    @Test
    fun `발송 전에 철회되거나 응답된 신청의 도착 푸시와 리마인드 푸시는 보내지 않는다`() {
        registerDevices(1, 2, 3)
        val withdrawn = create(receiverId = 2)
        responseService.withdraw(requester, withdrawn)
        // 48시간째 응답이 없어 리마인드가 기록된 뒤, 발송 전에 수락됐다.
        val reminded = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 3, requestedAt = NOW.minus(Duration.ofHours(48))))
        assertThat(schedule.remindResponse()).isEqualTo(1)
        responseService.accept(MemberId(3), reminded, CoffeeChatRequestAcceptRequest(MONDAY_19))

        assertThat(recovery.processDue()).isEqualTo(4)

        // 확정 푸시만 두 당사자에게 나간다.
        assertThat(provider.sentTokens).containsExactlyInAnyOrder("device-1", "device-3")
        assertThat(deliveryStatuses()).containsExactly(
            "1 REQUEST_CONFIRMED COMPLETED",
            "2 REQUEST_RECEIVED CANCELLED",
            "3 REQUEST_CONFIRMED COMPLETED",
            "3 REQUEST_RESPONSE_REMINDER CANCELLED",
        )
        // 알림함의 알림은 그대로 남는다.
        assertThat(fixture.notificationCount("type in ('REQUEST_RECEIVED', 'REQUEST_RESPONSE_REMINDER')")).isEqualTo(2)
    }

    @Test
    fun `발송 전에 응답 기한이 지난 도착 푸시와 리마인드 푸시는 보내지 않고 만료 푸시는 신청자에게 나간다`() {
        registerDevices(1, 2)
        val id = create(receiverId = 2)
        clock.now = NOW.plus(Duration.ofHours(48))
        assertThat(schedule.remindResponse()).isEqualTo(1)

        // 발송이 응답 기한까지 밀렸다.
        clock.now = NOW.plus(Duration.ofDays(7))
        assertThat(schedule.expireOverdue()).isEqualTo(1)
        recovery.processDue()

        assertThat(provider.sentTokens).containsExactly("device-1")
        assertThat(deliveryStatuses()).containsExactly(
            "1 REQUEST_EXPIRED COMPLETED",
            "2 REQUEST_RECEIVED EXPIRED",
            "2 REQUEST_RESPONSE_REMINDER EXPIRED",
        )
        assertThat(fixture.requestRow(id.value)["status"]).isEqualTo("EXPIRED")
    }

    @Test
    fun `만료 작업이 하루 넘게 늦으면 만료 알림은 남기되 푸시는 보내지 않는다`() {
        registerDevices(1, 2)
        val dueAt = NOW.minus(Duration.ofHours(24))
        val id = fixture.request(requesterId = 1, receiverId = 2, requestedAt = dueAt.minus(Duration.ofDays(7)))

        assertThat(schedule.expireOverdue()).isEqualTo(1)
        recovery.processDue()

        assertThat(notifications()).containsExactly("1 REQUEST_EXPIRED $id PUSH")
        assertThat(provider.sentTokens).isEmpty()
        assertThat(deliveryStatuses()).containsExactly("1 REQUEST_EXPIRED EXPIRED")
    }

    @Test
    fun `발송 전에 확정이 아니게 됐거나 유효 시각이 지난 만남 리마인드 푸시는 보내지 않는다`() {
        registerDevices(1, 2, 3, 4, 5, 6)
        val kept = fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)
        val cancelled = fixture.request(requesterId = 3, receiverId = 4, status = "CONFIRMED", requestedAt = NOW)
        clock.now = EVE_AT
        assertThat(schedule.remindMeeting()).isEqualTo(2)
        // 확정을 되돌리는 기능은 아직 없으므로 상태를 직접 바꿔, 발송 직전에 확정이 아닌 상황을 만든다.
        fixture.changeStatus(cancelled, "WITHDRAWN", EVE_AT)

        assertThat(recovery.processDue()).isEqualTo(4)

        assertThat(provider.sentTokens).containsExactlyInAnyOrder("device-1", "device-2")
        assertThat(deliveryStatuses()).containsExactly(
            "1 MEETING_EVE_REMINDER COMPLETED",
            "2 MEETING_EVE_REMINDER COMPLETED",
            "3 MEETING_EVE_REMINDER CANCELLED",
            "4 MEETING_EVE_REMINDER CANCELLED",
        )

        // 당일 리마인드는 기록됐지만 발송이 약속 시작까지 밀리면 나가지 않는다.
        provider.reset()
        clock.now = DAY_AT
        assertThat(schedule.remindMeeting()).isEqualTo(1)
        clock.now = FIRST_PROPOSED_AT
        recovery.processDue()
        assertThat(provider.sentTokens).isEmpty()
        assertThat(deliveryStatuses()).contains("1 MEETING_DAY_REMINDER EXPIRED", "2 MEETING_DAY_REMINDER EXPIRED")
        assertThat(fixture.requestRow(kept)["status"]).isEqualTo("CONFIRMED")
    }

    @Test
    fun `탈퇴한 회원에게 가는 리마인드 푸시는 보내지 않고 상대에게는 보낸다`() {
        registerDevices(1, 2)
        fixture.request(requesterId = 1, receiverId = 2, status = "CONFIRMED", requestedAt = NOW)
        clock.now = EVE_AT
        assertThat(schedule.remindMeeting()).isEqualTo(1)
        fixture.markWithdrawn(2, EVE_AT)

        recovery.processDue()

        assertThat(provider.sentTokens).containsExactly("device-1")
        assertThat(deliveryStatuses()).containsExactly("1 MEETING_EVE_REMINDER COMPLETED", "2 MEETING_EVE_REMINDER CANCELLED")
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `회원을 영구 삭제하면 그 회원의 신청에 딸린 처리 기록과 푸시 발송 작업까지 지워진다`() {
        val waiting = CoffeeChatRequestId(fixture.request(requesterId = 1, receiverId = 2, requestedAt = NOW.minus(Duration.ofHours(48))))
        schedule.noticeNoResponse()
        schedule.remindResponse()
        nudgeService.nudge(requester, waiting)
        val confirmed = fixture.request(requesterId = 2, receiverId = 3, status = "CONFIRMED", requestedAt = NOW.minus(Duration.ofDays(3)))
        fixture.reminder(confirmed, "MEETING_EVE", NOW)
        // 회원 2 와 무관한 신청의 처리 기록과 발송 작업은 남아야 한다.
        val unrelated = fixture.request(requesterId = 4, receiverId = 5, requestedAt = NOW.minus(Duration.ofHours(48)))
        schedule.remindResponse()
        assertThat(fixture.reminderCount()).isEqualTo(5)
        assertThat(fixture.pushDeliveryCount()).isEqualTo(2)

        purgeService.purge(2, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.requestCount("requester_member_id = 2 or receiver_member_id = 2")).isZero()
        assertThat(reminders()).containsExactly("$unrelated 1 RESPONSE_REMINDER ${at(NOW)}")
        assertThat(deliveries()).containsExactly("5 REQUEST_RESPONSE_REMINDER PENDING ${at(NOW.plus(Duration.ofDays(5)))}")
        assertThat(fixture.notificationCount("recipient_member_id = 2")).isZero()
        assertThat(fixture.orphanRows()).isZero()
        // 남은 상대의 알림은 지워진 신청을 가리키므로 상태도 행동도 없다.
        val left = inbox(requester).single()
        assertThat(left.type).isEqualTo("REQUEST_NO_RESPONSE")
        assertThat(left.targetStatus).isNull()
        assertThat(left.availableActions).isEmpty()
        // 지워진 신청은 주기 작업의 대상에서도 사라진다.
        clock.now = EVE_AT
        assertThat(schedule.remindMeeting()).isZero()
        assertThat(fixture.notificationCount("recipient_member_id = 3")).isZero()
    }

    /** 회원 1 이 서비스로 신청한다. 기본 후보 일시는 2027-01-04(월) 19:00, 20:00 KST 다. */
    private fun create(
        receiverId: Long,
        firstProposedAt: String = MONDAY_19,
        secondProposedAt: String = MONDAY_20,
    ): CoffeeChatRequestId =
        CoffeeChatRequestId(
            createService
                .create(
                    requester,
                    body(receiverMemberId = receiverId, firstProposedAt = firstProposedAt, secondProposedAt = secondProposedAt),
                ).response.requestId,
        )

    private fun candidate(
        requestId: Long,
        requesterId: Long,
        receiverId: Long,
    ) = CoffeeChatReminderCandidate(CoffeeChatRequestId(requestId), MemberId(requesterId), MemberId(receiverId))

    /** 주기 작업이 지금 시각에 자동 응답 리마인드 후보로 읽는 신청 ID. */
    private fun responseReminderCandidates(): List<Long> =
        reminderPort
            .findPendingCandidates(
                kind = CoffeeChatReminderKind.RESPONSE_REMINDER,
                requestedUntil = clock.now.minus(Duration.ofHours(48)),
                nudgedAfter = clock.now.minus(Duration.ofHours(24)),
                now = clock.now,
                afterId = null,
                limit = 10,
            ).map { it.requestId.value }

    /** 회원마다 기기 하나("device-회원ID")를 등록한다. */
    private fun registerDevices(vararg memberIds: Long) {
        memberIds.forEach { tokens.save(NotificationToken.create(MemberId(it), "device-$it")) }
    }

    private fun inbox(memberId: MemberId) = inboxQueries.getNotifications(memberId, InboxNotificationArea.COFFEE_CHAT, InboxNotificationFilter.ALL, null, 20).notifications

    /** 알림마다 "수신자 유형 신청ID PUSH|INBOX". */
    private fun notifications(): List<String> =
        jdbc.queryForList(
            "select concat(recipient_member_id, ' ', type, ' ', target_id, ' ', if(push_requested, 'PUSH', 'INBOX')) " +
                "from inbox_notifications order by recipient_member_id, type, target_id",
            String::class.java,
        )

    /** 알림 한 건의 영역, 분류, 원본 종류, 중복 방지 키, 발생 시각. */
    private fun notificationRow(
        requestId: Long,
        type: String,
        recipientId: Long? = null,
    ): List<String> =
        jdbc
            .queryForMap(
                "select area, category, target_type, dedup_key, date_format(occurred_at, '%Y-%m-%d %H:%i:%s.%f') as occurred " +
                    "from inbox_notifications where target_id = ? and type = ? " +
                    (recipientId?.let { "and recipient_member_id = $it " } ?: "") +
                    "limit 1",
                requestId,
                type,
            ).values
            .map { it.toString() }

    /** 발송 작업마다 "수신자 유형 상태 유효시각". */
    private fun deliveries(): List<String> =
        jdbc.queryForList(
            "select concat(n.recipient_member_id, ' ', n.type, ' ', d.status, ' ', date_format(d.valid_until, '%Y-%m-%d %H:%i:%s.%f')) " +
                "from inbox_push_deliveries d join inbox_notifications n on n.inbox_notification_id = d.inbox_notification_id " +
                "order by n.recipient_member_id, n.type, n.target_id",
            String::class.java,
        )

    /** 발송 작업마다 "수신자 유형 상태". */
    private fun deliveryStatuses(): List<String> = deliveries().map { it.split(" ").take(3).joinToString(" ") }

    /** 처리 기록마다 "신청ID 회차 종류 처리시각". */
    private fun reminders(): List<String> =
        jdbc.queryForList(
            "select concat(coffee_chat_request_id, ' ', round_no, ' ', kind, ' ', date_format(processed_at, '%Y-%m-%d %H:%i:%s.%f')) " +
                "from coffee_chat_request_reminders order by coffee_chat_request_id, kind, round_no",
            String::class.java,
        )

    private fun at(instant: Instant): String = fixture.utc(instant)

    private fun tableExists(table: String): Boolean = fixture.count("select count(*) from information_schema.TABLES where TABLE_SCHEMA = database() and TABLE_NAME = ?", table) == 1

    private fun requestIndexes(): List<String> =
        jdbc.queryForList(
            "select distinct INDEX_NAME from information_schema.STATISTICS " +
                "where TABLE_SCHEMA = database() and TABLE_NAME = 'coffee_chat_requests'",
            String::class.java,
        )

    private fun assertSqlError(
        errorCode: Int,
        constraint: String,
        action: () -> Unit,
    ) {
        val thrown = catchThrowable { action() }
        assertThat(thrown).describedAs(constraint).isInstanceOf(DataAccessException::class.java)
        val sqlError = generateSequence(thrown) { it.cause }.filterIsInstance<SQLException>().first()
        assertThat(sqlError.errorCode).describedAs(constraint).isEqualTo(errorCode)
        assertThat(sqlError.message).contains(constraint)
    }

    private fun assertCode(
        failure: Throwable?,
        expected: String,
    ) {
        assertThat(failure).isInstanceOf(BusinessException::class.java)
        assertThat((failure as BusinessException).getCode().getCode()).isEqualTo(expected)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    private fun <T : Any> inTransaction(action: () -> T): T = readCommitted().execute { action() }!!

    companion object {
        /** 2026-12-29(화) 12:00 KST. 직접 넣는 신청의 약속 후보는 2027-01-04(월) 19:00, 20:00 KST 다. */
        private val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        private val MICRO: Duration = Duration.of(1, ChronoUnit.MICROS)

        /** 2027-01-03(일) 20:00 KST. 월요일 19:00 약속의 전날 리마인드 시각. */
        private val EVE_AT: Instant = Instant.parse("2027-01-03T11:00:00Z")

        /** 2027-01-04(월) 17:00 KST. 월요일 19:00 약속의 2시간 전. */
        private val DAY_AT: Instant = Instant.parse("2027-01-04T08:00:00Z")

        private const val ER_DUP_ENTRY = 1062
        private const val ER_ROW_IS_REFERENCED = 1451
        private const val ER_NO_REFERENCED_ROW = 1452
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
