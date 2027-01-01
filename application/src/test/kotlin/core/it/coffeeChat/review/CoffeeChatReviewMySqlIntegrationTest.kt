package core.it.coffeeChat.review

import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewQueryService
import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
import core.application.coffeeChat.review.presentation.response.CoffeeChatReviewStatusResponse
import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberPurgeService
import core.application.support.CoffeeChatReviewTestFixture.Companion.met
import core.application.support.CoffeeChatReviewTestFixture.Companion.noShow
import core.application.support.MutableClock
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.port.outbound.CoffeeChatReviewPersistencePort
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.member.vo.MemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import core.it.coffeeChat.review.CoffeeChatReviewMySqlFixture.Companion.CLOSES_AT
import core.it.coffeeChat.review.CoffeeChatReviewMySqlFixture.Companion.OPENS_AT
import core.it.coffeeChat.review.CoffeeChatReviewMySqlFixture.Companion.REVIEW_SQL
import core.it.coffeeChat.review.CoffeeChatReviewMySqlIntegrationTestApplication.Companion.PURGE_ACTOR
import core.it.support.DeploymentSqlSchema
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.jooq.exception.IntegrityConstraintViolationException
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
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 커피챗 후기 작성·노쇼 접수와 작성 상태 조회, 회원 영구 삭제를 실제 MySQL 에서 검증한다.
 * 후기·후기 키워드·신청·회차 테이블은 배포 SQL(db/pending)의 DDL 로 다시 만든 것이다.
 *
 * Fake 로는 볼 수 없는 것
 * - 배포 DDL 의 유니크·외래키(RESTRICT)·CHECK 가 실제로 걸리는지, 엔티티(jOOQ 코드)와 컬럼이 일치하는지
 * - (신청, 작성자) 유니크 키에 걸린 저장이 오류 없이 null 로 끝나고 트랜잭션이 깨지지 않는지
 * - 후기와 키워드가 한 트랜잭션에서 함께 저장되고 함께 되돌아가는지, 시각이 UTC 마이크로초로 저장되는지
 * - 회원 영구 삭제가 외래키에 막히지 않고 그 회원의 신청에 딸린 후기만 지우는지
 *
 * 동시 요청의 순서는 [CoffeeChatReviewConcurrencyMySqlIntegrationTest] 가 본다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [CoffeeChatReviewMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
// 통합 테스트 클래스마다 연결 풀(최대 30)을 따로 연다. 이 클래스가 끝나면 풀을 닫아, 같은 묶음의 뒤 클래스가 쓸 연결을 남긴다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CoffeeChatReviewMySqlIntegrationTest {
    @Autowired lateinit var commandService: CoffeeChatReviewCommandService

    @Autowired lateinit var queryService: CoffeeChatReviewQueryService

    @Autowired lateinit var purgeService: MemberPurgeService

    @Autowired lateinit var reviewPort: CoffeeChatReviewPersistencePort

    @Autowired lateinit var clock: MutableClock

    @Autowired lateinit var transactionManager: PlatformTransactionManager

    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var fixture: CoffeeChatReviewMySqlFixture

    private val requester = MemberId(1)
    private val receiver = MemberId(2)
    private val stranger = MemberId(3)

    @BeforeEach
    fun setUp() {
        fixture = CoffeeChatReviewMySqlFixture(jdbc)
        if (!deploymentTablesReady) {
            fixture.recreateDeploymentTables()
            deploymentTablesReady = true
        }
        fixture.reset()
        clock.now = NOW
        (1L..5L).forEach { fixture.deeper(it) }
    }

    // ---------- 스키마 ----------

    @Test
    fun `테스트 스키마의 후기 테이블은 배포 DDL 의 외래키와 유니크와 CHECK 를 갖는다`() {
        val foreignKeys =
            jdbc.queryForList(
                "select rc.CONSTRAINT_NAME, rc.TABLE_NAME, rc.REFERENCED_TABLE_NAME, rc.DELETE_RULE " +
                    "from information_schema.REFERENTIAL_CONSTRAINTS rc where rc.CONSTRAINT_SCHEMA = database() " +
                    "and rc.TABLE_NAME in ('coffee_chat_reviews', 'coffee_chat_review_keywords')",
            )
        assertThat(foreignKeys.map { row -> listOf("CONSTRAINT_NAME", "TABLE_NAME", "REFERENCED_TABLE_NAME").map { row[it].toString() } })
            .containsExactlyInAnyOrder(
                listOf("fk_coffee_chat_reviews_request", "coffee_chat_reviews", "coffee_chat_requests"),
                listOf("fk_coffee_chat_review_keywords_review", "coffee_chat_review_keywords", "coffee_chat_reviews"),
            )
        // 신청·회차와 같이 CASCADE 가 아니다. 후기가 남은 신청은 지워지지 않는다.
        assertThat(foreignKeys.map { it["DELETE_RULE"].toString() }).doesNotContain("CASCADE").hasSize(2)

        val uniqueIndexes =
            jdbc.queryForList(
                "select concat(INDEX_NAME, '(', group_concat(COLUMN_NAME order by SEQ_IN_INDEX), ')') " +
                    "from information_schema.STATISTICS where TABLE_SCHEMA = database() and NON_UNIQUE = 0 " +
                    "and TABLE_NAME in ('coffee_chat_reviews', 'coffee_chat_review_keywords') " +
                    "and INDEX_NAME <> 'PRIMARY' group by TABLE_NAME, INDEX_NAME",
                String::class.java,
            )
        assertThat(uniqueIndexes)
            .containsExactlyInAnyOrder(
                "uk_coffee_chat_reviews_request_writer(coffee_chat_request_id,writer_member_id)",
                "uk_coffee_chat_review_keywords_review_keyword(coffee_chat_review_id,keyword)",
            )
        // 후기는 회원을 외래키로 가리키지 않는다.
        assertThat(
            fixture.count(
                "select count(*) from information_schema.REFERENTIAL_CONSTRAINTS where CONSTRAINT_SCHEMA = database() " +
                    "and TABLE_NAME in ('coffee_chat_reviews', 'coffee_chat_review_keywords') " +
                    "and REFERENCED_TABLE_NAME = 'members'",
            ),
        ).isZero()
    }

    @Test
    fun `배포 SQL 의 VERIFY 조회 결과가 스크립트에 적어 둔 기대값과 같다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(listOf(COMFORTABLE, NEW_PERSPECTIVE), "좋았어요"))
        write(receiver, requestId, noShow())

        val verified = DeploymentSqlSchema.verify(jdbc, REVIEW_SQL)

        assertThat(verified).hasSize(7)
        val (tables, columns, indexes, foreignKeys, checks) = verified
        assertThat(tables.map { it["TABLE_NAME"] }).containsExactly("coffee_chat_review_keywords", "coffee_chat_reviews")
        val columnsByTable = columns.groupBy({ it["TABLE_NAME"].toString() }) { it }
        val described = { table: String ->
            columnsByTable.getValue(table).map {
                Triple(it["COLUMN_NAME"], it["COLUMN_TYPE"].toString().lowercase(), it["IS_NULLABLE"])
            }
        }
        assertThat(described("coffee_chat_review_keywords"))
            .containsExactly(
                Triple("coffee_chat_review_keyword_id", "bigint", "NO"),
                Triple("coffee_chat_review_id", "bigint", "NO"),
                Triple("keyword", "varchar(30)", "NO"),
            )
        assertThat(described("coffee_chat_reviews"))
            .containsExactly(
                Triple("coffee_chat_review_id", "bigint", "NO"),
                Triple("coffee_chat_request_id", "bigint", "NO"),
                Triple("writer_member_id", "bigint", "NO"),
                Triple("writer_is_test_account", "bit(1)", "NO"),
                Triple("review_type", "varchar(20)", "NO"),
                Triple("comment_text", "varchar(300)", "YES"),
                Triple("created_at", "datetime(6)", "NO"),
            )
        assertThat(indexes.map { "${it["INDEX_NAME"]} ${it["NON_UNIQUE"]} ${it["index_columns"]}" })
            .containsExactlyInAnyOrder(
                "PRIMARY 0 coffee_chat_review_keyword_id",
                "uk_coffee_chat_review_keywords_review_keyword 0 coffee_chat_review_id,keyword",
                "PRIMARY 0 coffee_chat_review_id",
                "uk_coffee_chat_reviews_request_writer 0 coffee_chat_request_id,writer_member_id",
            )
        assertThat(
            foreignKeys.map {
                "${it["CONSTRAINT_NAME"]} ${it["COLUMN_NAME"]} ${it["REFERENCED_TABLE_NAME"]}.${it["REFERENCED_COLUMN_NAME"]}"
            },
        ).containsExactly(
            "fk_coffee_chat_review_keywords_review coffee_chat_review_id coffee_chat_reviews.coffee_chat_review_id",
            "fk_coffee_chat_reviews_request coffee_chat_request_id coffee_chat_requests.coffee_chat_request_id",
        )
        assertThat(foreignKeys.map { it["DELETE_RULE"].toString() }).allMatch { it == "NO ACTION" || it == "RESTRICT" }
        assertThat(checks.map { "${it["CONSTRAINT_NAME"]} ${it["ENFORCED"]}" })
            .containsExactly("chk_coffee_chat_reviews_no_show_comment YES")
        assertThat(checks.single()["CHECK_CLAUSE"].toString()).contains("review_type", "NO_SHOW", "comment_text")
        // 서비스가 만든 데이터에서는 두 점검 조회가 모두 0 이다.
        assertThat(verified[5].single().values.single().toString()).isEqualTo("0")
        assertThat(verified[6].single().values.single().toString()).isEqualTo("0")
    }

    @Test
    fun `VERIFY 의 점검 조회는 당사자가 아닌 작성자와 확정되지 않은 신청의 후기와 키워드가 붙은 노쇼를 센다`() {
        val confirmed = fixture.appointment(1, 2)
        val pending = fixture.appointment(1, 2, status = "PENDING")
        // 서비스로는 만들 수 없는 행을 직접 넣는다.
        fixture.review(confirmed, writerId = 3)
        fixture.review(pending, writerId = 1)
        fixture.review(confirmed, writerId = 2, type = "NO_SHOW", keywords = listOf("COMFORTABLE", "WELL_PREPARED"))
        // 확정 일시가 남은 채 상태만 바뀐 신청의 후기도 센다.
        val noLongerConfirmed = fixture.appointment(1, 2)
        fixture.review(noLongerConfirmed, writerId = 1)
        jdbc.update(
            "update coffee_chat_requests set status = 'WITHDRAWN' where coffee_chat_request_id = ?",
            noLongerConfirmed,
        )

        val verified = DeploymentSqlSchema.verify(jdbc, REVIEW_SQL)

        assertThat(verified[5].single().values.single().toString()).isEqualTo("3")
        assertThat(verified[6].single().values.single().toString()).isEqualTo("2")
    }

    @Test
    fun `배포 SQL 을 다시 실행해도 구조와 데이터가 그대로다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(listOf(COMFORTABLE), "좋았어요"))
        val before = DeploymentSqlSchema.verify(jdbc, REVIEW_SQL)
        val rows = fixture.reviewRows()

        fixture.reapplyDeploymentSql()

        assertThat(DeploymentSqlSchema.verify(jdbc, REVIEW_SQL)).isEqualTo(before)
        assertThat(fixture.reviewRows()).isEqualTo(rows)
    }

    @Test
    fun `같은 신청과 작성자의 후기는 유니크 키가 한 건으로 막는다`() {
        val first = fixture.appointment(1, 2)
        val second = fixture.appointment(1, 2)
        val reviewId = fixture.review(first, writerId = 1)

        assertThatThrownBy { fixture.review(first, writerId = 1, type = "NO_SHOW") }.isInstanceOf(DuplicateKeyException::class.java)
        // 같은 후기에 같은 키워드도 두 번 들어가지 않는다.
        assertThatThrownBy { fixture.keyword(reviewId, "COMFORTABLE") }.isInstanceOf(DuplicateKeyException::class.java)

        // 상대의 후기와 다른 약속의 후기는 따로다.
        fixture.review(first, writerId = 2)
        fixture.review(second, writerId = 1)
        fixture.keyword(reviewId, "WELL_PREPARED")
        assertThat(fixture.reviewRows())
            .containsExactly("$first 1 MET [COMFORTABLE,WELL_PREPARED] null", "$first 2 MET [COMFORTABLE] null", "$second 1 MET [COMFORTABLE] null")
    }

    @Test
    fun `후기는 있는 신청만 가리킬 수 있고 후기가 남은 신청과 키워드가 남은 후기는 지워지지 않는다`() {
        val requestId = fixture.appointment(1, 2)
        val reviewId = fixture.review(requestId, writerId = 1)

        assertThatThrownBy { fixture.review(999_999, writerId = 1) }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy { fixture.keyword(999_999, "COMFORTABLE") }.isInstanceOf(DataIntegrityViolationException::class.java)
        // ON DELETE CASCADE 가 아니다. 자식이 남아 있으면 부모를 지울 수 없다.
        // 회차를 먼저 지워, 신청 삭제를 막는 것이 후기의 외래키임을 드러낸다.
        jdbc.update("delete from coffee_chat_request_rounds where coffee_chat_request_id = ?", requestId)
        assertThatThrownBy { jdbc.update("delete from coffee_chat_requests where coffee_chat_request_id = ?", requestId) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("fk_coffee_chat_reviews_request")
        assertThatThrownBy { jdbc.update("delete from coffee_chat_reviews where coffee_chat_review_id = ?", reviewId) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
            .hasMessageContaining("fk_coffee_chat_review_keywords_review")

        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] null")
        assertThat(fixture.requests.requestCount()).isEqualTo(1)
    }

    @Test
    fun `노쇼 접수 행에는 한 줄 후기를 넣을 수 없다`() {
        val requestId = fixture.appointment(1, 2)

        assertThatThrownBy { fixture.review(requestId, writerId = 1, type = "NO_SHOW", comment = "오지 않았어요") }
            .isInstanceOf(DataAccessException::class.java)
            .hasMessageContaining("chk_coffee_chat_reviews_no_show_comment")
        assertThatThrownBy { fixture.review(requestId, writerId = 1, type = "NO_SHOW", comment = "") }
            .isInstanceOf(DataAccessException::class.java)

        fixture.review(requestId, writerId = 1, type = "NO_SHOW")
        fixture.review(requestId, writerId = 2, type = "MET", comment = "좋았어요")
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 NO_SHOW [] null", "$requestId 2 MET [COMFORTABLE] 좋았어요")
    }

    // ---------- 저장소 ----------

    @Test
    fun `저장소의 저장은 트랜잭션 없이는 실행되지 않는다`() {
        val requestId = fixture.appointment(1, 2)

        // 서비스 밖에서 저장소를 직접 불러 회원 행 잠금 없이 후기를 넣는 경로를 막는다.
        assertThatThrownBy { reviewPort.save(review(requestId, requester)) }.isInstanceOf(IllegalTransactionStateException::class.java)

        assertThat(fixture.reviewCount()).isZero()
    }

    @Test
    fun `유니크 키에 걸린 저장은 null 로 끝나고 같은 트랜잭션의 다른 쓰기는 그대로 커밋된다`() {
        val first = fixture.appointment(1, 2)
        val second = fixture.appointment(1, 2)

        val results =
            readCommitted().execute {
                val saved = reviewPort.save(review(first, requester, "처음 쓴 글"))
                val duplicated = reviewPort.save(review(first, requester, "두 번째 글"))
                // 중복 키 오류 뒤에도 트랜잭션은 살아 있다.
                val other = reviewPort.save(review(second, requester, "다른 약속의 글"))
                listOf(saved, duplicated, other)
            }!!

        assertThat(results[0]?.id).isNotNull()
        assertThat(results[1]).isNull()
        assertThat(results[2]?.id).isNotNull()
        // 두 번째 저장의 키워드도 들어가지 않았다.
        assertThat(fixture.reviewRows()).containsExactly("$first 1 MET [COMFORTABLE] 처음 쓴 글", "$second 1 MET [COMFORTABLE] 다른 약속의 글")
        assertThat(fixture.keywordCount()).isEqualTo(2)
    }

    @Test
    fun `없는 신청을 가리키는 저장은 중복으로 삼키지 않고 무결성 오류로 실패한다`() {
        assertThatThrownBy {
            readCommitted().executeWithoutResult { reviewPort.save(review(999_999, requester)) }
        }.isInstanceOf(IntegrityConstraintViolationException::class.java)

        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
    }

    @Test
    fun `저장한 후기를 다시 읽으면 종류와 키워드와 한 줄 후기와 작성 시각이 그대로다`() {
        val requestId = fixture.appointment(1, 2)
        val other = fixture.appointment(1, 3)
        val writtenAt = Instant.parse("2027-01-05T03:00:00.123456Z")
        readCommitted().executeWithoutResult {
            reviewPort.save(
                CoffeeChatReview.write(
                    CoffeeChatRequestId(requestId),
                    requester,
                    true,
                    CoffeeChatReviewContent.of(CoffeeChatReviewType.MET, listOf(INDUSTRY_INSIGHT, NEW_PERSPECTIVE, COMFORTABLE), "좋았어요"),
                    writtenAt,
                ),
            )
            reviewPort.save(CoffeeChatReview.write(CoffeeChatRequestId(requestId), receiver, false, CoffeeChatReviewContent.of(CoffeeChatReviewType.NO_SHOW, null, null), writtenAt.plusSeconds(1)))
            reviewPort.save(review(other, requester, "다른 약속의 글"))
        }

        val reviews = reviewPort.findAllByRequestId(CoffeeChatRequestId(requestId)).associateBy { it.writerId }

        assertThat(reviews.keys).containsExactlyInAnyOrder(requester, receiver)
        val mine = reviews.getValue(requester)
        assertThat(mine.id).isNotNull()
        assertThat(mine.requestId).isEqualTo(CoffeeChatRequestId(requestId))
        assertThat(mine.writerIsTestAccount).isTrue()
        assertThat(reviews.getValue(receiver).writerIsTestAccount).isFalse()
        assertThat(mine.content.type).isEqualTo(CoffeeChatReviewType.MET)
        // 저장 순서와 무관하게 정해진 키워드 순서로 읽힌다.
        assertThat(mine.content.keywords).containsExactly(NEW_PERSPECTIVE, COMFORTABLE, INDUSTRY_INSIGHT)
        assertThat(mine.content.comment).isEqualTo("좋았어요")
        assertThat(mine.writtenAt).isEqualTo(writtenAt)
        val theirs = reviews.getValue(receiver)
        assertThat(theirs.content.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(theirs.content.keywords).isEmpty()
        assertThat(theirs.content.comment).isNull()
        assertThat(theirs.writtenAt).isEqualTo(writtenAt.plusSeconds(1))
        assertThat(reviewPort.findAllByRequestId(CoffeeChatRequestId(999_999))).isEmpty()
    }

    // ---------- 작성 ----------

    @Test
    fun `만난 후기를 쓰면 후기 한 행과 키워드 행이 UTC 마이크로초 시각으로 저장된다`() {
        val requestId = fixture.appointment(1, 2)
        clock.now = Instant.parse("2027-01-05T03:00:00.123456789Z")

        val response = write(requester, requestId, met(listOf(INDUSTRY_INSIGHT, COMFORTABLE), "포트폴리오 이야기가 도움이 됐어요"))

        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE,INDUSTRY_INSIGHT] 포트폴리오 이야기가 도움이 됐어요")
        assertThat(fixture.writtenAt(requestId, 1)).isEqualTo("2027-01-05 03:00:00.123456")
        assertThat(response.myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(response.myReview.keywords).containsExactly(COMFORTABLE, INDUSTRY_INSIGHT)
        assertThat(response.myReview.writtenAt).isEqualTo(Instant.parse("2027-01-05T03:00:00.123456Z"))
        assertThat(response.writableFrom).isEqualTo(OPENS_AT)
        assertThat(response.writableUntil).isEqualTo(CLOSES_AT)
        // 다시 읽어도 같은 값이다.
        val read = status(requester, requestId)
        assertThat(read.myReview).isEqualTo(response.myReview)
        // 알림은 만들지 않는다.
        assertThat(fixture.requests.notificationCount()).isZero()
    }

    @Test
    fun `작성자의 QA 여부는 쓸 때의 가입 이메일로 저장되고 표시용 이메일과 상대의 QA 여부는 보지 않는다`() {
        val requestId = fixture.appointment(1, 2)
        // 1번은 가입 이메일만 QA 주소(대문자), 2번은 표시용 이메일만 QA 주소다.
        jdbc.update("update members set signup_email = 'QA1@DPM.TEST', email = 'one@example.com' where member_id = 1")
        jdbc.update("update members set signup_email = 'two@example.com', email = 'qa2@dpm.test' where member_id = 2")

        write(requester, requestId, met())
        write(receiver, requestId, met())

        assertThat(fixture.reviewCount("writer_member_id = 1 and writer_is_test_account = true")).isEqualTo(1)
        assertThat(fixture.reviewCount("writer_member_id = 2 and writer_is_test_account = false")).isEqualTo(1)

        // 가입 이메일이 바뀐 뒤 다시 써도 처음 저장한 값이 남는다.
        jdbc.update("update members set signup_email = 'one@example.com' where member_id = 1")
        assertCode("COFFEE_CHAT_REVIEW-409-04") { write(requester, requestId, met()) }
        assertThat(fixture.reviewCount("writer_member_id = 1 and writer_is_test_account = true")).isEqualTo(1)
    }

    @Test
    fun `이모지 300자 한 줄 후기와 다섯 키워드가 그대로 저장된다`() {
        val requestId = fixture.appointment(1, 2)
        val comment = "\uD83D\uDE00".repeat(300)

        write(requester, requestId, met(listOf(INDUSTRY_INSIGHT, CLEAR_EXPLANATION, COMFORTABLE, WELL_PREPARED, NEW_PERSPECTIVE), comment))

        val mine = status(requester, requestId).myReview
        assertThat(mine.comment).isEqualTo(comment)
        assertThat(mine.keywords).containsExactly(NEW_PERSPECTIVE, WELL_PREPARED, COMFORTABLE, CLEAR_EXPLANATION, INDUSTRY_INSIGHT)
        assertThat(fixture.count("select char_length(comment_text) from coffee_chat_reviews")).isEqualTo(300)
        assertThat(fixture.keywordCount()).isEqualTo(5)
    }

    @Test
    fun `노쇼 접수는 한 줄 후기와 키워드 없이 한 행만 남고 신청은 바뀌지 않는다`() {
        val requestId = fixture.appointment(1, 2)
        val before = fixture.requests.requestRow(requestId)

        val response = write(receiver, requestId, noShow())

        assertThat(fixture.reviewRows()).containsExactly("$requestId 2 NO_SHOW [] null")
        assertThat(fixture.keywordCount()).isZero()
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(response.myReview.keywords).isEmpty()
        assertThat(response.myReview.comment).isNull()
        // 접수만 한다. 신청의 상태·확정 일시·수정 시각이 그대로다.
        assertThat(fixture.requests.requestRow(requestId)).isEqualTo(before)
        assertThat(fixture.requests.notificationCount()).isZero()
    }

    @Test
    fun `두 당사자가 각각 한 건씩 쓰고 각자 자기 내용만 본다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(listOf(CLEAR_EXPLANATION), "신청자의 글"))
        clock.now = NOW.plusSeconds(60)
        val written = write(receiver, requestId, met(listOf(WELL_PREPARED), "받은 회원의 글"))

        assertThat(fixture.reviewRows())
            .containsExactly("$requestId 1 MET [CLEAR_EXPLANATION] 신청자의 글", "$requestId 2 MET [WELL_PREPARED] 받은 회원의 글")
        // 받은 회원의 작성 응답과 조회에는 자기 것만 있다.
        listOf(written, status(receiver, requestId)).forEach { response ->
            assertThat(response.myReview.comment).isEqualTo("받은 회원의 글")
            assertThat(response.myReview.keywords).containsExactly(WELL_PREPARED)
            assertThat(response.myReview.writtenAt).isEqualTo(NOW.plusSeconds(60))
            assertThat(response.writable).isFalse()
        }
        val asRequester = status(requester, requestId)
        assertThat(asRequester.myReview.comment).isEqualTo("신청자의 글")
        assertThat(asRequester.myReview.keywords).containsExactly(CLEAR_EXPLANATION)
        assertThat(asRequester.myReview.writtenAt).isEqualTo(NOW)
    }

    @Test
    fun `상대가 만남 후기를 썼든 노쇼를 접수했든 쓰지 않았든 조회 응답이 같다`() {
        val times = listOf(NOW, CLOSES_AT.minus(1, ChronoUnit.MICROS), CLOSES_AT, CLOSES_AT.plusSeconds(86_400))
        val seen =
            listOf(null, met(listOf(CLEAR_EXPLANATION), "상대의 글"), noShow()).map { theirs ->
                val requestId = fixture.appointment(1, 2)
                clock.now = NOW
                theirs?.let { write(requester, requestId, it) }
                // 신청 ID 만 다르다. 나머지는 통째로 비교한다.
                times.map { now ->
                    clock.now = now
                    status(receiver, requestId).copy(requestId = 0)
                }
            }

        assertThat(fixture.reviewCount()).isEqualTo(2)
        assertThat(seen.distinct()).hasSize(1)
        assertThat(seen.first().map { it.myReview.status })
            .containsExactly(
                CoffeeChatReviewStatus.NOT_WRITTEN,
                CoffeeChatReviewStatus.NOT_WRITTEN,
                CoffeeChatReviewStatus.EXPIRED,
                CoffeeChatReviewStatus.EXPIRED,
            )
    }

    @Test
    fun `같은 작성자가 다시 쓰면 409-04 이고 처음 쓴 행이 그대로 남는다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(listOf(COMFORTABLE), "처음 쓴 글"))
        val writtenAt = fixture.writtenAt(requestId, 1)
        clock.now = NOW.plusSeconds(600)

        listOf(met(listOf(COMFORTABLE), "처음 쓴 글"), met(listOf(WELL_PREPARED), "고친 글"), noShow()).forEach { body ->
            assertCode("COFFEE_CHAT_REVIEW-409-04") { write(requester, requestId, body) }
        }
        // 기한이 지난 뒤의 재전송도 이미 작성으로 답한다.
        clock.now = CLOSES_AT.plusSeconds(1)
        assertCode("COFFEE_CHAT_REVIEW-409-04") { write(requester, requestId, met()) }

        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 처음 쓴 글")
        assertThat(fixture.writtenAt(requestId, 1)).isEqualTo(writtenAt)
    }

    @Test
    fun `같은 두 사람의 다른 약속과 다른 사람과의 약속의 후기는 섞이지 않는다`() {
        val first = fixture.appointment(1, 2)
        val second = fixture.appointment(2, 1)
        val withOther = fixture.appointment(1, 3)
        write(requester, first, met(comment = "첫 약속"))
        write(requester, second, noShow())
        write(stranger, withOther, met(comment = "다른 사람과의 약속"))

        assertThat(fixture.reviewRows())
            .containsExactly("$first 1 MET [COMFORTABLE] 첫 약속", "$second 1 NO_SHOW [] null", "$withOther 3 MET [COMFORTABLE] 다른 사람과의 약속")
        assertThat(status(receiver, first).myReview.status).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
        assertThat(status(requester, second).myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        // 나는 다른 사람과의 약속에는 아직 쓰지 않았다.
        val mineWithOther = status(requester, withOther)
        assertThat(mineWithOther.myReview.status).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
        assertThat(mineWithOther.myReview.comment).isNull()
    }

    @Test
    fun `당사자가 아닌 회원은 쓸 수도 볼 수도 없고 없는 신청과 같은 오류다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(comment = "신청자의 글"))

        assertCode("COFFEE_CHAT_REQUEST-404-02") { write(stranger, requestId, met()) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { write(stranger, requestId, noShow()) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { status(stranger, requestId) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { write(requester, 999_999, met()) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { status(requester, 999_999) }

        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 신청자의 글")
    }

    @Test
    fun `확정되지 않은 신청은 쓰기도 조회도 409-01 이다`() {
        listOf("PENDING", "REJECTED", "EXPIRED", "WITHDRAWN").forEach { status ->
            val requestId = fixture.appointment(1, 2, status = status)

            assertCode("COFFEE_CHAT_REVIEW-409-01") { write(requester, requestId, met()) }
            assertCode("COFFEE_CHAT_REVIEW-409-01") { write(receiver, requestId, noShow()) }
            assertCode("COFFEE_CHAT_REVIEW-409-01") { status(requester, requestId) }
            assertCode("COFFEE_CHAT_REVIEW-409-01") { status(receiver, requestId) }
        }
        assertThat(fixture.reviewCount()).isZero()
    }

    @Test
    fun `확정이 풀린 신청에는 남아 있던 후기가 있어도 쓰기와 조회가 409-01 이다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met())
        // 확정된 약속의 취소는 아직 없다. 상태만 직접 바꾼다.
        fixture.requests.changeStatus(requestId, "WITHDRAWN", NOW)

        assertCode("COFFEE_CHAT_REVIEW-409-01") { write(receiver, requestId, met()) }
        assertCode("COFFEE_CHAT_REVIEW-409-01") { status(requester, requestId) }

        assertThat(fixture.reviewCount()).isEqualTo(1)
    }

    @Test
    fun `작성 기간의 경계는 저장된 확정 일시의 KST 날짜로 판정한다`() {
        // 2027-01-04 23:30 KST 와 2027-01-05 00:00 KST. UTC 로는 같은 날(01-04)이다.
        val beforeMidnight = fixture.appointment(1, 2, meetingAt = Instant.parse("2027-01-04T14:30:00Z"))
        val atMidnight = fixture.appointment(1, 2, meetingAt = Instant.parse("2027-01-04T15:00:00Z"))

        // 2027-01-05 00:00 KST 직전: 둘 다 아직이다.
        clock.now = OPENS_AT.minus(1, ChronoUnit.MICROS)
        assertCode("COFFEE_CHAT_REVIEW-409-02") { write(requester, beforeMidnight, met()) }
        assertThat(status(requester, beforeMidnight).writable).isFalse()
        // 정각: 앞 약속만 열린다.
        clock.now = OPENS_AT
        assertThat(status(requester, beforeMidnight).writable).isTrue()
        write(requester, beforeMidnight, met())
        assertCode("COFFEE_CHAT_REVIEW-409-02") { write(requester, atMidnight, met()) }
        assertThat(status(requester, atMidnight).writableFrom).isEqualTo(Instant.parse("2027-01-05T15:00:00Z"))

        // 2027-01-07 00:00 KST 직전: 앞 약속의 마지막 순간이다.
        clock.now = CLOSES_AT.minus(1, ChronoUnit.MICROS)
        write(receiver, beforeMidnight, noShow())
        assertThat(fixture.writtenAt(beforeMidnight, 2)).isEqualTo("2027-01-06 14:59:59.999999")
        // 정각: 앞 약속은 닫혔고 뒤 약속은 하루 남았다.
        clock.now = CLOSES_AT
        val third = fixture.appointment(3, 4, meetingAt = Instant.parse("2027-01-04T14:30:00Z"))
        assertCode("COFFEE_CHAT_REVIEW-409-03") { write(stranger, third, met()) }
        assertCode("COFFEE_CHAT_REVIEW-409-03") { write(MemberId(4), third, noShow()) }
        assertThat(status(stranger, third).myReview.status).isEqualTo(CoffeeChatReviewStatus.EXPIRED)
        write(receiver, atMidnight, met())
        clock.now = Instant.parse("2027-01-07T15:00:00Z")
        assertCode("COFFEE_CHAT_REVIEW-409-03") { write(requester, atMidnight, met()) }
        assertThat(status(requester, atMidnight).myReview.status).isEqualTo(CoffeeChatReviewStatus.EXPIRED)

        assertThat(fixture.reviewRows())
            .containsExactly("$beforeMidnight 1 MET [COMFORTABLE] null", "$beforeMidnight 2 NO_SHOW [] null", "$atMidnight 2 MET [COMFORTABLE] null")
    }

    @Test
    fun `입력이 틀린 요청은 아무것도 저장하지 않는다`() {
        val requestId = fixture.appointment(1, 2)

        assertCode("COFFEE_CHAT_REVIEW-400-01") { write(requester, requestId, met(keywords = emptyList())) }
        assertCode("COFFEE_CHAT_REVIEW-400-01") { write(requester, requestId, met(keywords = listOf(COMFORTABLE, COMFORTABLE))) }
        assertCode("COFFEE_CHAT_REVIEW-400-02") { write(requester, requestId, met(comment = "가".repeat(301))) }
        assertCode("COFFEE_CHAT_REVIEW-400-02") { write(requester, requestId, met(comment = " ")) }
        assertCode("COFFEE_CHAT_REVIEW-400-03") { write(requester, requestId, noShow(keywords = listOf(COMFORTABLE))) }
        assertCode("COFFEE_CHAT_REVIEW-400-03") { write(requester, requestId, noShow(comment = "오지 않았어요")) }

        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
    }

    @Test
    fun `작성 도중 실패하면 후기와 키워드가 함께 되돌아간다`() {
        val requestId = fixture.appointment(1, 2)

        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                write(requester, requestId, met(listOf(COMFORTABLE, WELL_PREPARED), "되돌아갈 글"))
                // 같은 트랜잭션 안에서는 저장된 것으로 보인다.
                assertThat(fixture.reviewCount()).isEqualTo(1)
                assertThat(fixture.keywordCount()).isEqualTo(2)
                throw IllegalStateException("작성 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.reviewCount()).isZero()
        assertThat(fixture.keywordCount()).isZero()
        // 되돌아간 뒤에는 다시 쓸 수 있다.
        write(requester, requestId, met(comment = "다시 쓴 글"))
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 다시 쓴 글")
    }

    @Test
    fun `탈퇴한 회원의 요청은 아무것도 저장하지 않고 상대는 계속 쓸 수 있다`() {
        val requestId = fixture.appointment(1, 2)
        fixture.requests.markWithdrawn(2, NOW)

        assertCode("MEMBER-404-04") { write(receiver, requestId, met()) }
        assertCode("MEMBER-404-04") { write(receiver, requestId, noShow()) }
        assertThat(fixture.reviewCount()).isZero()

        val response = write(requester, requestId, met(comment = "남은 회원의 글"))
        assertThat(response.myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(fixture.reviewRows()).containsExactly("$requestId 1 MET [COMFORTABLE] 남은 회원의 글")
    }

    // ---------- 회원 영구 삭제 ----------

    @Test
    fun `회원을 영구 삭제하면 그 회원의 약속에 남은 두 참여자의 후기가 지워지고 다른 약속의 후기는 남는다`() {
        val purgedSent = fixture.appointment(2, 1)
        val purgedReceived = fixture.appointment(3, 2)
        val unrelated = fixture.appointment(1, 3)
        val other = fixture.appointment(4, 5)
        write(MemberId(2), purgedSent, met(listOf(COMFORTABLE, WELL_PREPARED), "지워질 회원의 글"))
        write(MemberId(1), purgedSent, met(listOf(NEW_PERSPECTIVE), "지워질 회원에 대한 글"))
        write(MemberId(2), purgedReceived, noShow())
        write(MemberId(3), purgedReceived, met(listOf(INDUSTRY_INSIGHT)))
        write(MemberId(1), unrelated, met(listOf(CLEAR_EXPLANATION), "남는 글"))
        write(MemberId(3), unrelated, noShow())
        write(MemberId(4), other, met(listOf(COMFORTABLE, INDUSTRY_INSIGHT)))
        assertThat(fixture.reviewCount()).isEqualTo(7)
        assertThat(fixture.keywordCount()).isEqualTo(7)

        purgeService.purge(2, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id = 2")).isZero()
        assertThat(fixture.requests.requestCount("requester_member_id = 2 or receiver_member_id = 2")).isZero()
        assertThat(fixture.reviewCount("writer_member_id = 2")).isZero()
        assertThat(fixture.reviewCount("coffee_chat_request_id in ($purgedSent, $purgedReceived)")).isZero()
        // 남은 회원끼리의 약속과 그 후기는 키워드까지 그대로다.
        assertThat(fixture.reviewRows())
            .containsExactly("$unrelated 1 MET [CLEAR_EXPLANATION] 남는 글", "$unrelated 3 NO_SHOW [] null", "$other 4 MET [COMFORTABLE,INDUSTRY_INSIGHT] null")
        assertThat(fixture.keywordCount()).isEqualTo(3)
        assertThat(fixture.requests.requestCount()).isEqualTo(2)
        assertThat(fixture.requests.roundCount()).isEqualTo(2)
        assertThat(fixture.count("select count(*) from members")).isEqualTo(4)
        assertThat(fixture.orphanRows()).isZero()
        // 남은 회원은 남은 약속을 계속 쓴다. 지워진 약속은 없는 신청이다.
        assertThat(status(requester, unrelated).myReview.comment).isEqualTo("남는 글")
        assertThat(write(MemberId(5), other, met()).myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertCode("COFFEE_CHAT_REQUEST-404-02") { status(requester, purgedSent) }
        assertCode("COFFEE_CHAT_REQUEST-404-02") { write(stranger, purgedReceived, met()) }
    }

    @Test
    fun `영구 삭제가 롤백되면 후기와 키워드와 신청이 모두 그대로 남는다`() {
        val requestId = fixture.appointment(1, 2)
        write(requester, requestId, met(listOf(COMFORTABLE, WELL_PREPARED), "신청자의 글"))
        write(receiver, requestId, noShow())
        val before = fixture.reviewRows()

        assertThatThrownBy {
            readCommitted().executeWithoutResult {
                purgeService.purge(2, PURGE_ACTOR)
                // 같은 트랜잭션 안에서는 지워진 것으로 보인다.
                assertThat(fixture.reviewCount()).isZero()
                assertThat(fixture.keywordCount()).isZero()
                throw IllegalStateException("삭제 후처리 실패")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(fixture.reviewRows()).isEqualTo(before)
        assertThat(fixture.keywordCount()).isEqualTo(2)
        assertThat(fixture.requests.requestCount()).isEqualTo(1)
        assertThat(fixture.count("select count(*) from members where member_id = 2")).isEqualTo(1)
        assertThat(status(receiver, requestId).myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
    }

    @Test
    fun `후기가 없는 회원과 약속이 없는 회원도 영구 삭제된다`() {
        fixture.appointment(1, 2)
        fixture.appointment(2, 3, status = "PENDING")

        purgeService.purge(2, PURGE_ACTOR)
        purgeService.purge(5, PURGE_ACTOR)

        assertThat(fixture.count("select count(*) from members where member_id in (2, 5)")).isZero()
        assertThat(fixture.requests.requestCount()).isZero()
        assertThat(fixture.orphanRows()).isZero()
    }

    // ---------- 도우미 ----------

    private fun write(
        memberId: MemberId,
        requestId: Long,
        body: CoffeeChatReviewWriteRequest,
    ): CoffeeChatReviewStatusResponse = commandService.write(memberId, CoffeeChatRequestId(requestId), body)

    private fun status(
        memberId: MemberId,
        requestId: Long,
    ): CoffeeChatReviewStatusResponse = queryService.getStatus(memberId, CoffeeChatRequestId(requestId))

    private fun review(
        requestId: Long,
        writerId: MemberId,
        comment: String? = null,
    ): CoffeeChatReview =
        CoffeeChatReview.write(
            CoffeeChatRequestId(requestId),
            writerId,
            false,
            CoffeeChatReviewContent.of(CoffeeChatReviewType.MET, listOf(COMFORTABLE), comment),
            NOW,
        )

    private fun assertCode(
        expected: String,
        action: () -> Unit,
    ) {
        val thrown = catchThrowable { action() }
        assertThat(thrown).describedAs(expected).isInstanceOf(BusinessException::class.java)
        assertThat((thrown as BusinessException).getCode().getCode()).isEqualTo(expected)
    }

    private fun readCommitted(): TransactionTemplate = TransactionTemplate(transactionManager).apply { isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED }

    companion object {
        /** 2027-01-05(화) 12:00 KST. 기본 약속(2027-01-04 19:00 KST)의 작성 기간 안이다. */
        private val NOW: Instant = Instant.parse("2027-01-05T03:00:00Z")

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
            CoffeeChatReviewMySqlFixture.cleanUp(jdbc)
        }

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
