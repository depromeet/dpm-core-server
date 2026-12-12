package core.it.rollingPaper

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.vo.RollingPaperMemberId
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
 * 롤링페이퍼의 (sender_id, request_key) UNIQUE 가 실제 MySQL 에서 걸리는지, 그리고 받는 사람 집계(참여자→회원 조인)가
 * 엔티티·스키마와 맞물리는지 검증한다. sender_id·receiver_id 는 참여자 id 다. 실행 조건은 결석 사유서 통합 테스트와 같다.
 */
@Tag("mysql-integration")
@EnabledIfEnvironmentVariable(named = AttendanceConcurrencyMySqlIntegrationTest.URL_ENV, matches = ".+")
@SpringBootTest(
    classes = [RollingPaperMySqlIntegrationTestApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.NONE,
)
class RollingPaperMySqlIntegrationTest {
    @Autowired lateinit var rollingPapers: RollingPaperPersistencePort

    @Autowired lateinit var members: RollingPaperMemberPersistencePort

    @Test
    fun `같은 보내는 참여자와 requestKey 는 UNIQUE 로 막고 키가 다르면 같은 사람에게 여러 장 허용한다`() {
        val sp = participant(1_000_000_001L)
        val rp = participant(2_000_000_001L)

        rollingPapers.save(paper(sp, rp, requestKey = "req-A"))

        assertThatThrownBy {
            rollingPapers.save(paper(sp, rp, requestKey = "req-A"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        // 키가 다르면 같은 수신자에게도 여러 장 저장된다(sender-receiver UNIQUE 없음)
        val b = rollingPapers.save(paper(sp, rp, requestKey = "req-B"))
        val c = rollingPapers.save(paper(sp, rp, requestKey = "req-C"))
        assertThat(rollingPapers.findByIdOrNull(b.id!!.value)).isNotNull
        assertThat(rollingPapers.findByIdOrNull(c.id!!.value)).isNotNull
    }

    @Test
    fun `findWrittenReceiverMemberIds 는 받은 회원 id 를 중복 없이 주고 숨김(삭제) 글은 뺀다`() {
        val sp = participant(3_000_000_001L)
        val m1 = 4_000_000_001L
        val m2 = 4_000_000_002L
        val m3 = 4_000_000_003L
        val rp1 = participant(m1)
        val rp2 = participant(m2)
        val rp3 = participant(m3)

        rollingPapers.save(paper(sp, rp1, requestKey = "w-1"))
        rollingPapers.save(paper(sp, rp1, requestKey = "w-2")) // 같은 수신자에게 여러 장이어도 한 번만
        rollingPapers.save(paper(sp, rp2, requestKey = "w-3"))
        rollingPapers.save(paper(sp, rp3, requestKey = "w-4", deletedAt = Instant.now())) // 숨김 글은 제외

        assertThat(rollingPapers.findWrittenReceiverMemberIds(sp.value)).containsExactlyInAnyOrder(m1, m2)
        assertThat(rollingPapers.findWrittenReceiverMemberIds(9_999_999L)).isEmpty()
    }

    private fun participant(memberId: Long): RollingPaperMemberId = members.save(RollingPaperMember.ofMember(MemberId(memberId), slugFor(memberId))).id!!

    // 테스트 간 정리가 없어 slug 가 같은 DB 에 누적된다. 회원 id(테스트마다 유일)에서 유일한 slug 를 만든다.
    private fun slugFor(memberId: Long): String = "s$memberId".padEnd(16, '0').take(16)

    private fun paper(
        sender: RollingPaperMemberId,
        receiver: RollingPaperMemberId,
        requestKey: String,
        deletedAt: Instant? = null,
    ): RollingPaper =
        RollingPaper(
            senderId = sender,
            receiverId = receiver,
            cohortId = CohortId(9_000_000L),
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = "메리 크리스마스",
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
