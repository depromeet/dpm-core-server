package core.it.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant

/**
 * rolling_paper_gifts 의 UNIQUE(sender_id, request_key)·UNIQUE(token) 가 실제 MySQL(JPA save)에서 터지고,
 * SENT·현재 기수 gift 만 작성 시각 내림차순으로 조회되는지 검증한다(물리 FK 없어 id 만으로 저장 — 테이블 범위 격리).
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(classes = [RollingPaperMySqlIntegrationTestApplication::class], webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RollingPaperGiftMySqlIntegrationTest {
    @Autowired lateinit var giftPort: RollingPaperGiftPersistencePort

    @Autowired lateinit var jdbc: JdbcTemplate

    private val cohort = 19L

    @BeforeEach
    fun clean() {
        jdbc.execute("delete from rolling_paper_gifts")
    }

    @Test
    fun `같은 보낸 참여자가 같은 requestKey 로 두 번 저장하면 UNIQUE 충돌이다`() {
        giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "key-1"))

        assertThatThrownBy {
            giftPort.save(gift(sender = 1, token = "b".repeat(16), requestKey = "key-1"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(count()).isEqualTo(1)
    }

    @Test
    fun `같은 token 을 두 번 저장하면 UNIQUE 충돌이다`() {
        giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "key-1"))

        assertThatThrownBy {
            giftPort.save(gift(sender = 2, token = "a".repeat(16), requestKey = "key-2"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        assertThat(count()).isEqualTo(1)
    }

    @Test
    fun `다른 사람·다른 requestKey·다른 token 이면 충돌이 아니다`() {
        assertThatCode {
            giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "key-1"))
            giftPort.save(gift(sender = 2, token = "b".repeat(16), requestKey = "key-1")) // 다른 사람
            giftPort.save(gift(sender = 1, token = "c".repeat(16), requestKey = "key-2")) // 다른 requestKey
        }.doesNotThrowAnyException()

        assertThat(count()).isEqualTo(3)
    }

    @Test
    fun `findSentByParticipant 는 SENT·현재 기수만 작성 시각 내림차순으로 돌려준다`() {
        giftPort.save(
            gift(sender = 1, token = "a".repeat(16), requestKey = "k1", status = RollingPaperGiftStatus.SENT, createdAt = T1),
        )
        giftPort.save(
            gift(sender = 1, token = "b".repeat(16), requestKey = "k2", status = RollingPaperGiftStatus.SENT, createdAt = T2),
        )
        giftPort.save(
            gift(sender = 1, token = "c".repeat(16), requestKey = "k3", status = RollingPaperGiftStatus.DRAFT, createdAt = T3),
        )
        giftPort.save(
            gift(sender = 1, token = "d".repeat(16), requestKey = "k4", status = RollingPaperGiftStatus.SENT, createdAt = T3, cohort = 18),
        )
        giftPort.save(
            gift(sender = 2, token = "e".repeat(16), requestKey = "k5", status = RollingPaperGiftStatus.SENT, createdAt = T3),
        )

        val result = giftPort.findSentByParticipant(senderParticipantId = 1, cohortId = cohort)

        // 참여자 1·현재 기수·SENT 만: T2(b) → T1(a) 순. DRAFT(c)·다른 기수(d)·다른 참여자(e) 제외.
        assertThat(result.map { it.token }).containsExactly("b".repeat(16), "a".repeat(16))
    }

    @Test
    fun `findBySenderIdAndRequestKey 와 findByToken 으로 저장한 gift 를 찾는다`() {
        val saved = giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "key-1"))

        assertThat(giftPort.findBySenderIdAndRequestKey(1, "key-1")?.id).isEqualTo(saved.id)
        assertThat(giftPort.findByToken("a".repeat(16))?.id).isEqualTo(saved.id)
        assertThat(giftPort.findBySenderIdAndRequestKey(1, "none")).isNull()
        assertThat(giftPort.findByToken("z".repeat(16))).isNull()
    }

    @Test
    fun `hide 로 찍은 hidden_at 이 저장되고 다시 읽힌다`() {
        val saved = giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "k1", status = RollingPaperGiftStatus.SENT))
        val loaded = requireNotNull(giftPort.findByToken("a".repeat(16)))
        assertThat(loaded.hiddenAt).isNull()

        loaded.hide(T2)
        giftPort.save(loaded)

        val reloaded = requireNotNull(giftPort.findByToken("a".repeat(16)))
        assertThat(reloaded.id).isEqualTo(saved.id)
        assertThat(reloaded.hiddenAt).isEqualTo(T2)
        assertThat(reloaded.status).isEqualTo(RollingPaperGiftStatus.SENT) // 상태·링크는 그대로
    }

    @Test
    fun `findSentByParticipant 는 숨긴(hidden_at) gift 를 제외한다`() {
        giftPort.save(gift(sender = 1, token = "a".repeat(16), requestKey = "k1", status = RollingPaperGiftStatus.SENT, createdAt = T1))
        giftPort.save(gift(sender = 1, token = "b".repeat(16), requestKey = "k2", status = RollingPaperGiftStatus.SENT, createdAt = T2))
        // b 를 숨긴다
        requireNotNull(giftPort.findByToken("b".repeat(16))).also { it.hide(T3) }.let { giftPort.save(it) }

        val result = giftPort.findSentByParticipant(senderParticipantId = 1, cohortId = cohort)

        assertThat(result.map { it.token }).containsExactly("a".repeat(16)) // 숨긴 b 제외
    }

    private fun count(): Int = requireNotNull(jdbc.queryForObject("select count(*) from rolling_paper_gifts", Int::class.java))

    private fun gift(
        sender: Long,
        token: String,
        requestKey: String,
        status: RollingPaperGiftStatus = RollingPaperGiftStatus.DRAFT,
        createdAt: Instant = T1,
        cohort: Long = this.cohort,
    ): RollingPaperGift =
        RollingPaperGift(
            cohortId = CohortId(cohort),
            senderId = RollingPaperMemberId(sender),
            recipientName = "영희",
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "내용",
            token = token,
            requestKey = requestKey,
            status = status,
            sentAt = if (status == RollingPaperGiftStatus.SENT) createdAt else null,
            createdAt = createdAt,
        )

    companion object {
        private val T1 = Instant.parse("2026-12-20T00:00:00Z")
        private val T2 = Instant.parse("2026-12-21T00:00:00Z")
        private val T3 = Instant.parse("2026-12-22T00:00:00Z")

        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
