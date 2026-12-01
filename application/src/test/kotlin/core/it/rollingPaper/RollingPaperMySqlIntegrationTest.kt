package core.it.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.it.attendance.AttendanceConcurrencyMySqlIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant

/**
 * 롤링페이퍼의 (sender_id, request_key) UNIQUE 가 실제 MySQL 에서 걸리는지, 그리고 그것이 엔티티와 맞물리는지 검증한다.
 * 선조회(existsBy…)를 우회해 저장소에 직접 중복 저장하므로 DB 제약 자체를 확인한다. 실행 조건은 결석 사유서 통합 테스트와 같다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [RollingPaperMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class RollingPaperMySqlIntegrationTest {
    @Autowired lateinit var rollingPapers: RollingPaperPersistencePort

    @Test
    fun `같은 보내는 사람과 requestKey 는 UNIQUE 로 막고 키가 다르면 같은 사람에게 여러 장 허용한다`() {
        val sender = 1_000_000_001L
        val receiver = 2_000_000_001L

        rollingPapers.save(paper(sender, receiver, requestKey = "req-A"))

        // 같은 (sender_id, request_key) 재저장 → DB UNIQUE 위반
        assertThatThrownBy {
            rollingPapers.save(paper(sender, receiver = 2_000_000_002L, requestKey = "req-A"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        // 키가 다르면 같은 사람(발신자-수신자 동일)에게도 여러 장 저장된다 (sender-receiver UNIQUE 없음)
        rollingPapers.save(paper(sender, receiver, requestKey = "req-B"))
        rollingPapers.save(paper(sender, receiver, requestKey = "req-C"))
        assertThat(rollingPapers.findLatestBetween(sender, receiver)).isNotNull
    }

    @Test
    fun `findWrittenReceiverIds 는 보낸 수신자를 중복 없이 주고 숨김(삭제)된 글은 뺀다`() {
        val sender = 3_000_000_001L
        val r1 = 4_000_000_001L
        val r2 = 4_000_000_002L
        val r3 = 4_000_000_003L

        rollingPapers.save(paper(sender, r1, requestKey = "w-1"))
        rollingPapers.save(paper(sender, r1, requestKey = "w-2")) // 같은 수신자에게 여러 장이어도 한 번만
        rollingPapers.save(paper(sender, r2, requestKey = "w-3"))
        rollingPapers.save(paper(sender, r3, requestKey = "w-4", deletedAt = Instant.now())) // 숨김 글은 제외

        assertThat(rollingPapers.findWrittenReceiverIds(sender)).containsExactlyInAnyOrder(r1, r2)
        assertThat(rollingPapers.findWrittenReceiverIds(9_999_999L)).isEmpty()
    }

    private fun paper(
        sender: Long,
        receiver: Long,
        requestKey: String,
        deletedAt: Instant? = null,
    ): RollingPaper =
        RollingPaper(
            senderId = MemberId(sender),
            receiverId = MemberId(receiver),
            cohortId = CohortId(9_000_000L),
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "메리 크리스마스",
            isReply = false,
            requestKey = requestKey,
            createdAt = Instant.now(),
            deletedAt = deletedAt,
        )

    companion object {
        @JvmStatic
        @BeforeAll
        fun requireDisposableLocalDatabase() = AttendanceConcurrencyMySqlIntegrationTest.requireDisposableLocalDatabase()

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = AttendanceConcurrencyMySqlIntegrationTest.mysqlProperties(registry)
    }
}
