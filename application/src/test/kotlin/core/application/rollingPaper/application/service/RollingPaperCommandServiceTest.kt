package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberStatus
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class RollingPaperCommandServiceTest {
    private val cohort = 19L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val open = Instant.parse("2026-12-22T00:00:00Z")

    // --- 정상 경로 ---

    @Test
    fun `정상 작성은 저장하고 이벤트를 발행하며 첫 글은 답장이 아니다`() {
        val (service, publisher) = fixture(now = open)

        val id = service.writeDefault()

        assertThat(id).isGreaterThan(0)
        assertThat(publisher.events).hasSize(1)
        val event = publisher.events.single() as RollingPaperWrittenEvent
        assertThat(event.isReply).isFalse()
        assertThat(event.receiverId).isEqualTo(MemberId(2))
        assertThat(event.cohortId).isEqualTo(CohortId(cohort))
    }

    // --- 이벤트 기간 경계 ---

    @Test
    fun `이벤트 기간 경계는 시작 전과 종료 시각은 막고 시작 시각과 종료 직전은 허용한다`() {
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { fixture(now = start.minusNanos(1)).first.writeDefault() }
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { fixture(now = end).first.writeDefault() }

        assertThat(fixture(now = start).first.writeDefault()).isGreaterThan(0)
        assertThat(fixture(now = end.minusNanos(1)).first.writeDefault()).isGreaterThan(0)
    }

    // --- 내용 ---

    @Test
    fun `내용은 공백만이면 막고 200 코드포인트 초과면 막는다(이모지 포함)`() {
        assertCode(RollingPaperExceptionCode.CONTENT_REQUIRED) { fixture(now = open).first.writeDefault(content = "   ") }

        // 이모지는 UTF-16 길이 2지만 코드포인트 1로 세므로 200개까지 허용된다.
        assertThat(fixture(now = open).first.writeDefault(content = "🎄".repeat(200))).isGreaterThan(0)
        assertCode(RollingPaperExceptionCode.CONTENT_TOO_LONG) {
            fixture(now = open).first.writeDefault(content = "🎄".repeat(201))
        }
    }

    // --- 받는 사람 ---

    @Test
    fun `받는 사람이 없거나 탈퇴했거나 현재 기수 소속이 아니면 404 다`() {
        // 존재하지 않음
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { fixture(now = open).first.writeDefault(receiver = 3) }

        // 탈퇴한 회원에게 작성 시 404
        val withdrawn =
            fixture(
                now = open,
                members = mapOf(MemberId(1) to member(1), MemberId(2) to member(2, status = MemberStatus.WITHDRAWN)),
            )
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { withdrawn.first.writeDefault() }

        // 소프트 삭제된 회원(deletedAt != null)에게 작성 시 404
        val softDeleted =
            fixture(
                now = open,
                members = mapOf(MemberId(1) to member(1), MemberId(2) to member(2, deletedAt = Instant.parse("2026-12-21T00:00:00Z"))),
            )
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { softDeleted.first.writeDefault() }

        // 현재 기수 미소속
        val notInCohort = fixture(now = open, memberships = setOf(1L to cohort))
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { notInCohort.first.writeDefault() }

        // 기수 소속은 있지만 현재 기수 역할이 없음(타입 미배정) → read:member 가 없어 받은 롤페를 못 보므로 404
        val noRole = fixture(now = open, rolesInCohort = setOf(1L))
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { noRole.first.writeDefault() }
    }

    @Test
    fun `QA 계정(@dpm_test)도 현재 기수 ACTIVE 소속이면 받을 수 있다(QA 숨김은 목록 표시용이라 수신 자격엔 영향 없음)`() {
        val qa =
            fixture(
                now = open,
                members = mapOf(MemberId(1) to member(1), MemberId(2) to member(2, signupEmail = "qa@dpm.test")),
            )
        assertThat(qa.first.writeDefault()).isGreaterThan(0)
    }

    // --- 본인 금지 ---

    @Test
    fun `본인에게는 작성할 수 없다`() {
        assertCode(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED) {
            fixture(now = open).first.writeDefault(sender = 1, receiver = 1)
        }
    }

    // --- 중복 전송 ---

    @Test
    fun `같은 requestKey 재요청은 409 다`() {
        val (service, _) = fixture(now = open)
        service.writeDefault(requestKey = "dup")
        assertCode(RollingPaperExceptionCode.DUPLICATE_REQUEST) { service.writeDefault(requestKey = "dup") }
    }

    // --- 답장 판정 ---

    @Test
    fun `번갈아 쓰면 답장으로, 연달아 같은 방향이면 답장이 아니게 판정한다`() {
        val (alternating, altPublisher) = fixture(now = open)
        alternating.write(MemberId(1), MemberId(2), content = "a", requestKey = "a1")
        alternating.write(MemberId(2), MemberId(1), content = "b", requestKey = "b1")
        alternating.write(MemberId(1), MemberId(2), content = "c", requestKey = "c1")
        assertThat(altPublisher.replies()).containsExactly(false, true, true)

        val (consecutive, consPublisher) = fixture(now = open)
        consecutive.write(MemberId(1), MemberId(2), content = "a", requestKey = "a2")
        consecutive.write(MemberId(1), MemberId(2), content = "b", requestKey = "b2")
        assertThat(consPublisher.replies()).containsExactly(false, false)
    }

    // ----------------------------------------------------------------------------
    // fixture · fakes
    // ----------------------------------------------------------------------------

    private fun fixture(
        now: Instant,
        members: Map<MemberId, Member> = mapOf(MemberId(1) to member(1), MemberId(2) to member(2)),
        memberships: Set<Pair<Long, Long>> = setOf(1L to cohort, 2L to cohort),
        // 현재 기수 역할(DEEPER/ORGANIZER/CORE)을 가진 회원 id. 기본값은 모두 보유(기존 테스트 영향 없음).
        rolesInCohort: Set<Long> = members.keys.map { it.value }.toSet(),
    ): Pair<RollingPaperCommandService, CapturingPublisher> {
        val publisher = CapturingPublisher()
        val service =
            RollingPaperCommandService(
                rollingPaperPersistencePort = FakeRollingPaperPersistencePort(),
                recipientPersistencePort = FakeRollingPaperRecipientPersistencePort(members, memberships, rolesInCohort, cohort),
                memberQueryUseCase = FakeMemberQueryUseCase(members),
                cohortQueryUseCase = FakeCohortQueryUseCase(cohort),
                eventProperties =
                    RollingPaperEventProperties(
                        OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
                        OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
                    ),
                eventPublisher = publisher,
                clock = MutableClock(now),
            )
        return service to publisher
    }

    private fun RollingPaperCommandService.writeDefault(
        sender: Long = 1,
        receiver: Long = 2,
        content: String = "메리 크리스마스",
        requestKey: String = "key-1",
    ): Long =
        write(
            senderId = MemberId(sender),
            receiverId = MemberId(receiver),
            stationery = RollingPaperStationery.HOLLY,
            visibility = RollingPaperVisibility.PUBLIC,
            content = content,
            requestKey = requestKey,
        )

    private fun RollingPaperCommandService.write(
        sender: MemberId,
        receiver: MemberId,
        content: String,
        requestKey: String,
    ): Long = write(sender, receiver, RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, content, requestKey)

    private fun assertCode(
        expected: RollingPaperExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode().getCode()).isEqualTo(expected.code)
            }
    }

    private fun member(
        id: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: Instant? = null,
        signupEmail: String = "member-$id@dpm.io",
    ): Member =
        Member(
            id = MemberId(id),
            name = "member-$id",
            signupEmail = signupEmail,
            status = status,
            deletedAt = deletedAt,
        )

    private class CapturingPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events.add(event)
        }

        fun replies(): List<Boolean> = events.filterIsInstance<RollingPaperWrittenEvent>().map { it.isReply }
    }

    private class FakeRollingPaperPersistencePort : RollingPaperPersistencePort {
        private val store = mutableListOf<RollingPaper>()
        private var seq = 0L

        override fun save(rollingPaper: RollingPaper): RollingPaper {
            val duplicate =
                store.any {
                    it.deletedAt == null &&
                        it.senderId == rollingPaper.senderId &&
                        it.requestKey == rollingPaper.requestKey
                }
            if (duplicate) throw DataIntegrityViolationException("uk_rolling_papers_sender_request")

            val saved =
                RollingPaper(
                    id = RollingPaperId(++seq),
                    senderId = rollingPaper.senderId,
                    receiverId = rollingPaper.receiverId,
                    cohortId = rollingPaper.cohortId,
                    stationery = rollingPaper.stationery,
                    visibility = rollingPaper.visibility,
                    content = rollingPaper.content,
                    isReply = rollingPaper.isReply,
                    requestKey = rollingPaper.requestKey,
                    readAt = rollingPaper.readAt,
                    createdAt = rollingPaper.createdAt ?: Instant.now(),
                    updatedAt = rollingPaper.updatedAt,
                    deletedAt = rollingPaper.deletedAt,
                )
            store.add(saved)
            return saved
        }

        override fun existsBySenderIdAndRequestKey(
            senderId: Long,
            requestKey: String,
        ): Boolean = store.any { it.deletedAt == null && it.senderId.value == senderId && it.requestKey == requestKey }

        override fun findByIdOrNull(id: Long): RollingPaper? = store.firstOrNull { it.id?.value == id && it.deletedAt == null }

        override fun findLatestBetween(
            memberAId: Long,
            memberBId: Long,
        ): RollingPaper? =
            store
                .filter {
                    it.deletedAt == null &&
                        (
                            (it.senderId.value == memberAId && it.receiverId.value == memberBId) ||
                                (it.senderId.value == memberBId && it.receiverId.value == memberAId)
                        )
                }
                .sortedWith(compareByDescending<RollingPaper> { it.createdAt }.thenByDescending { it.id?.value })
                .firstOrNull()

        override fun findWrittenReceiverIds(senderId: Long): Set<Long> = store.filter { it.deletedAt == null && it.senderId.value == senderId }.map { it.receiverId.value }.toSet()
    }

    /**
     * 현재 기수 롤페 대상 '자격'(ACTIVE·현재 기수 소속·삭제 아님)을 fake 로 재현한다.
     * QA(@dpm.test) 제외는 목록 표시용 필터라 수신 자격(isRecipient)엔 넣지 않는다(실제 RollingPaperRecipientRepository.eligibleCondition 과 일치).
     */
    private class FakeRollingPaperRecipientPersistencePort(
        private val members: Map<MemberId, Member>,
        private val memberships: Set<Pair<Long, Long>>,
        private val rolesInCohort: Set<Long>,
        private val cohort: Long,
    ) : RollingPaperRecipientPersistencePort {
        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean {
            val member = members[memberId] ?: return false
            if (member.deletedAt != null || member.status != MemberStatus.ACTIVE) return false
            if (cohortId.value != cohort) return false
            if ((memberId.value to cohortId.value) !in memberships) return false
            // 현재 기수 역할이 없으면(타입 미배정) 제외
            return memberId.value in rolesInCohort
        }

        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> = throw NotImplementedError("작성 경로 미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ): Int? = throw NotImplementedError("작성 경로 미사용")
    }

    private class FakeMemberQueryUseCase(
        private val members: Map<MemberId, Member>,
    ) : MemberQueryUseCase {
        override fun getMemberById(memberId: MemberId): Member = members[memberId] ?: throw MemberNotFoundException()

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("테스트 미사용")

        override fun getMembersByIds(memberIds: List<MemberId>) = throw NotImplementedError("테스트 미사용")

        override fun getAll() = throw NotImplementedError("테스트 미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("테스트 미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("테스트 미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("테스트 미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("테스트 미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("테스트 미사용")
    }

    private class FakeCohortQueryUseCase(
        private val active: Long,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = CohortId(active)

        override fun getActiveCohortValue(): String = active.toString()

        override fun findActiveCohortId(): CohortId = CohortId(active)
    }
}
