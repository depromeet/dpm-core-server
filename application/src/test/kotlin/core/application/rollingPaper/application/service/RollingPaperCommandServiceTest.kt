package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberNotFoundException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.port.outbound.ExternalMemberRefreshTokenPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberStatus
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 작성 세 경로(목록·초대링크·답장)와 참여자 확보/중복/충돌을 Fake 포트 + 실제 서비스로 검증한다.
 * slug 는 소문자+숫자 16자 형식만 유효하다.
 */
class RollingPaperCommandServiceTest {
    private val cohort = 19L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val open = Instant.parse("2026-12-22T00:00:00Z")
    private val validSlug = "a1b2c3d4e5f6g7h8"

    // --- 회원 경로(03 목록) ---

    @Test
    fun `목록 경로 정상 작성은 저장하고 참여자 2명을 만들고 이벤트를 발행하며 답장이 아니다`() {
        val f = fixture(now = open)

        val id = f.service.writeToMember(sender = 1, target = 2)

        assertThat(id).isGreaterThan(0)
        assertThat(f.members.store).hasSize(2) // 보낸·받는 참여자 생성
        val event = f.publisher.events.single() as RollingPaperWrittenEvent
        assertThat(event.senderMemberId).isEqualTo(1L)
        assertThat(event.receiverMemberId).isEqualTo(2L)
        assertThat(event.replyToId).isNull()
        assertThat(event.senderName).isEqualTo("member-1")
        assertThat(event.cohortId).isEqualTo(CohortId(cohort))
    }

    @Test
    fun `목록 경로에서 작성자가 현재 기수 디퍼가 아니면 403 이다`() {
        val f = fixture(now = open, rolesInCohort = setOf(2L)) // 1 은 역할 없음
        assertCode(RollingPaperExceptionCode.NOT_CURRENT_COHORT_DEEPER) { f.service.writeToMember(sender = 1, target = 2) }
    }

    @Test
    fun `목록 경로에서 받는 사람이 현재 기수 대상이 아니면 404 다`() {
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { fixture(now = open).service.writeToMember(sender = 1, target = 3) }

        val withdrawn =
            fixture(now = open, members = mapOf(MemberId(1) to member(1), MemberId(2) to member(2, status = MemberStatus.WITHDRAWN)))
        assertCode(RollingPaperExceptionCode.RECEIVER_NOT_FOUND) { withdrawn.service.writeToMember(sender = 1, target = 2) }
    }

    @Test
    fun `목록 경로에서 본인에게는 작성할 수 없다`() {
        assertCode(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED) { fixture(now = open).service.writeToMember(sender = 1, target = 1) }
    }

    // --- 초대링크 경로 ---

    @Test
    fun `초대링크 경로는 비디퍼 작성자도 slug 주인에게 쓸 수 있다`() {
        // 아무도 디퍼 아님(rolesInCohort 비움). 주인(회원 9)은 존재하는 ACTIVE 회원.
        val f = fixture(now = open, members = mapOf(MemberId(1) to member(1), MemberId(9) to member(9)), rolesInCohort = emptySet())
        f.members.seedMember(memberId = 9, slug = validSlug) // 주인(회원 9)

        val id = f.service.writeViaInvite(sender = 1, slug = validSlug)

        assertThat(id).isGreaterThan(0)
        val event = f.publisher.events.single() as RollingPaperWrittenEvent
        assertThat(event.senderMemberId).isEqualTo(1L)
        assertThat(event.receiverMemberId).isEqualTo(9L)
    }

    @Test
    fun `초대링크 형식 오류나 없는 slug 는 404 다`() {
        assertCode(RollingPaperExceptionCode.INVITE_NOT_FOUND) { fixture(now = open).service.writeViaInvite(sender = 1, slug = "BAD-SLUG") }
        assertCode(RollingPaperExceptionCode.INVITE_NOT_FOUND) { fixture(now = open).service.writeViaInvite(sender = 1, slug = validSlug) }
    }

    @Test
    fun `초대링크 주인이 탈퇴·삭제면 404, PENDING 비디퍼면 받을 수 있다`() {
        val withdrawn = fixture(now = open, members = mapOf(MemberId(1) to member(1), MemberId(9) to member(9, status = MemberStatus.WITHDRAWN)))
        withdrawn.members.seedMember(memberId = 9, slug = validSlug)
        assertCode(RollingPaperExceptionCode.INVITE_NOT_FOUND) { withdrawn.service.writeViaInvite(sender = 1, slug = validSlug) }

        val pending = fixture(now = open, members = mapOf(MemberId(1) to member(1), MemberId(9) to member(9, status = MemberStatus.PENDING)))
        pending.members.seedMember(memberId = 9, slug = validSlug)
        assertThat(pending.service.writeViaInvite(sender = 1, slug = validSlug)).isGreaterThan(0)
    }

    @Test
    fun `초대링크 주인이 본인이면 403 이다`() {
        val f = fixture(now = open)
        f.members.seedMember(memberId = 1, slug = validSlug)
        assertCode(RollingPaperExceptionCode.SELF_WRITE_NOT_ALLOWED) { f.service.writeViaInvite(sender = 1, slug = validSlug) }
    }

    // --- 답장 경로 ---

    @Test
    fun `답장은 원본을 보낸 참여자에게 가고 replyToId 를 싣는다`() {
        val f = fixture(now = open)
        val originalId = f.service.writeToMember(sender = 1, target = 2) // 1 → 2
        f.publisher.events.clear()

        val replyId = f.service.writeReply(sender = 2, rollingPaperId = originalId) // 2 가 받은 글에 답장 → 1 에게

        assertThat(replyId).isGreaterThan(0)
        val event = f.publisher.events.single() as RollingPaperWrittenEvent
        assertThat(event.senderMemberId).isEqualTo(2L)
        assertThat(event.receiverMemberId).isEqualTo(1L)
        assertThat(event.replyToId).isEqualTo(originalId)
    }

    @Test
    fun `받은 적이 없거나 남이 받은 글이나 이전 기수 글에는 답장할 수 없다`() {
        // 받은 적 없음(참여자 행 없음)
        assertCode(RollingPaperExceptionCode.CANNOT_REPLY) { fixture(now = open).service.writeReply(sender = 5, rollingPaperId = 999) }

        // 남이 받은 글: 1→2 글에 3 이 답장(3 은 참여자 있지만 수신자가 아님)
        val other = fixture(now = open)
        val originalId = other.service.writeToMember(sender = 1, target = 2)
        other.members.seedMember(memberId = 3, slug = "z9z9z9z9z9z9z9z9") // 3 참여자 확보
        assertCode(RollingPaperExceptionCode.CANNOT_REPLY) { other.service.writeReply(sender = 3, rollingPaperId = originalId) }

        // 이전 기수 글: 2 가 받았지만 cohort 가 다른 글
        val oldCohort = fixture(now = open)
        val p2 = oldCohort.members.seedMember(memberId = 2, slug = "m2m2m2m2m2m2m2m2")
        val p1 = oldCohort.members.seedMember(memberId = 1, slug = "m1m1m1m1m1m1m1m1")
        oldCohort.papers.seed(
            RollingPaper(
                id = RollingPaperId(777),
                senderId = p1.id!!,
                receiverId = p2.id!!,
                cohortId = CohortId(cohort - 1),
                stationery = RollingPaperStationery.HOLLY,
                visibility = RollingPaperVisibility.PUBLIC,
                content = "작년",
                requestKey = "old",
                createdAt = open,
            ),
        )
        assertCode(RollingPaperExceptionCode.CANNOT_REPLY) { oldCohort.service.writeReply(sender = 2, rollingPaperId = 777) }
    }

    @Test
    fun `원본 보낸 사람이 탈퇴했으면 답장할 수 없다`() {
        // 보낸 사람(1)이 탈퇴 상태. 2 가 1에게서 받은 글에 답장하려 하면 1이 로그인해 못 보므로 막는다.
        val f = fixture(now = open, members = mapOf(MemberId(1) to member(1, status = MemberStatus.WITHDRAWN), MemberId(2) to member(2)))
        val p1 = f.members.seedMember(memberId = 1, slug = "w1w1w1w1w1w1w1w1")
        val p2 = f.members.seedMember(memberId = 2, slug = "w2w2w2w2w2w2w2w2")
        f.papers.seed(
            RollingPaper(
                id = RollingPaperId(888),
                senderId = p1.id!!,
                receiverId = p2.id!!,
                cohortId = CohortId(cohort),
                stationery = RollingPaperStationery.HOLLY,
                visibility = RollingPaperVisibility.PUBLIC,
                content = "안녕",
                requestKey = "orig",
                createdAt = open,
            ),
        )
        assertCode(RollingPaperExceptionCode.CANNOT_REPLY) { f.service.writeReply(sender = 2, rollingPaperId = 888) }
    }

    // --- 읽음 처리 ---

    @Test
    fun `받은 글 한 장 읽음은 성공·멱등이고 아닌 경우는 404 다`() {
        val f = fixture(now = open)
        val originalId = f.service.writeToMember(sender = 1, target = 2) // 2 가 받음

        // 정상: 받은 사람(2)이 읽음 + 멱등(재호출)
        f.service.markRead(RollingPaperPrincipal.Member(MemberId(2)), originalId)
        f.service.markRead(RollingPaperPrincipal.Member(MemberId(2)), originalId)

        // 404: 참여자 행 없는 사람(5)
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) { f.service.markRead(RollingPaperPrincipal.Member(MemberId(5)), originalId) }
        // 404: 보낸 사람(1)이 자기가 보낸 글을 읽기(받는 사람 아님)
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) { f.service.markRead(RollingPaperPrincipal.Member(MemberId(1)), originalId) }
        // 404: 없는 글
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) { f.service.markRead(RollingPaperPrincipal.Member(MemberId(2)), 999_999) }

        // 404: 숨김(deleted) 글 — findByIdOrNull 이 숨김을 제외해 null → 404
        f.papers.seed(
            RollingPaper(
                id = RollingPaperId(700),
                senderId = RollingPaperMemberId(900),
                receiverId = RollingPaperMemberId(901),
                cohortId = CohortId(cohort),
                stationery = RollingPaperStationery.HOLLY,
                visibility = RollingPaperVisibility.PUBLIC,
                content = "숨김",
                requestKey = "hidden",
                createdAt = open,
                deletedAt = open,
            ),
        )
        assertCode(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND) { f.service.markRead(RollingPaperPrincipal.Member(MemberId(2)), 700) }
    }

    // --- 기간·내용 ---

    @Test
    fun `이벤트 기간 경계는 시작 전과 종료 시각은 막고 시작 시각과 종료 직전은 허용한다`() {
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { fixture(now = start.minusNanos(1)).service.writeToMember(sender = 1, target = 2) }
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { fixture(now = end).service.writeToMember(sender = 1, target = 2) }
        assertThat(fixture(now = start).service.writeToMember(sender = 1, target = 2)).isGreaterThan(0)
        assertThat(fixture(now = end.minusNanos(1)).service.writeToMember(sender = 1, target = 2)).isGreaterThan(0)
    }

    @Test
    fun `내용은 공백만이면 막고 200 코드포인트 초과면 막는다(이모지 포함)`() {
        assertCode(RollingPaperExceptionCode.CONTENT_REQUIRED) { fixture(now = open).service.writeToMember(sender = 1, target = 2, content = "   ") }
        assertThat(fixture(now = open).service.writeToMember(sender = 1, target = 2, content = "🎄".repeat(200))).isGreaterThan(0)
        assertCode(RollingPaperExceptionCode.CONTENT_TOO_LONG) { fixture(now = open).service.writeToMember(sender = 1, target = 2, content = "🎄".repeat(201)) }
    }

    @Test
    fun `검증에 실패한 요청은 참여자 행을 만들지 않는다`() {
        // 내용 공백
        val blank = fixture(now = open)
        assertCode(RollingPaperExceptionCode.CONTENT_REQUIRED) { blank.service.writeToMember(sender = 1, target = 2, content = " ") }
        assertThat(blank.members.store).isEmpty()

        // 기간 밖
        val closed = fixture(now = end)
        assertCode(RollingPaperExceptionCode.EVENT_NOT_OPEN) { closed.service.writeToMember(sender = 1, target = 2) }
        assertThat(closed.members.store).isEmpty()

        // 없는 slug
        val badInvite = fixture(now = open)
        assertCode(RollingPaperExceptionCode.INVITE_NOT_FOUND) { badInvite.service.writeViaInvite(sender = 1, slug = validSlug) }
        assertThat(badInvite.members.store).isEmpty()
    }

    // --- 중복·충돌 ---

    @Test
    fun `같은 requestKey 재요청은 409, 다른 requestKey 는 새 글이다`() {
        val f = fixture(now = open)
        f.service.writeToMember(sender = 1, target = 2, requestKey = "dup")
        assertCode(RollingPaperExceptionCode.DUPLICATE_REQUEST) { f.service.writeToMember(sender = 1, target = 2, requestKey = "dup") }
        assertThat(f.service.writeToMember(sender = 1, target = 2, requestKey = "other")).isGreaterThan(0)
    }

    @Test
    fun `참여자 생성이 동시에 겹치면 409 충돌로 끝낸다`() {
        val f =
            fixture(
                now = open,
                members = mapOf(MemberId(1) to member(1), MemberId(9) to member(9)),
                conflictOnMemberIds = setOf(1L),
            )
        f.members.seedMember(memberId = 9, slug = validSlug)
        assertCode(RollingPaperExceptionCode.PARTICIPANT_CONFLICT) { f.service.writeViaInvite(sender = 1, slug = validSlug) }
    }

    // ----------------------------------------------------------------------------
    // fixture · fakes
    // ----------------------------------------------------------------------------

    private class Fixture(
        val service: RollingPaperCommandService,
        val publisher: CapturingPublisher,
        val members: FakeRollingPaperMemberPersistencePort,
        val papers: FakeRollingPaperPersistencePort,
    )

    private fun fixture(
        now: Instant,
        members: Map<MemberId, Member> = mapOf(MemberId(1) to member(1), MemberId(2) to member(2)),
        memberships: Set<Pair<Long, Long>> = setOf(1L to cohort, 2L to cohort),
        rolesInCohort: Set<Long> = members.keys.map { it.value }.toSet(),
        conflictOnMemberIds: Set<Long> = emptySet(),
    ): Fixture {
        val publisher = CapturingPublisher()
        val memberPort = FakeRollingPaperMemberPersistencePort(conflictOnMemberIds)
        val paperPort = FakeRollingPaperPersistencePort()
        val service =
            RollingPaperCommandService(
                rollingPaperPersistencePort = paperPort,
                rollingPaperMemberPersistencePort = memberPort,
                externalMemberPersistencePort = FakeExternalMemberPersistencePort(),
                externalMemberRefreshTokenPersistencePort = FakeExternalMemberRefreshTokenPersistencePort(),
                recipientPersistencePort = FakeRollingPaperRecipientPersistencePort(members, memberships, rolesInCohort, cohort),
                currentMemberResolver = CurrentRollingPaperMemberResolver(memberPort),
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
        return Fixture(service, publisher, memberPort, paperPort)
    }

    private fun RollingPaperCommandService.writeToMember(
        sender: Long,
        target: Long,
        content: String = "메리 크리스마스",
        requestKey: String = "key-1",
    ): Long = writeToMember(MemberId(sender), MemberId(target), RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, content, requestKey)

    private fun RollingPaperCommandService.writeViaInvite(
        sender: Long,
        slug: String,
        content: String = "메리 크리스마스",
        requestKey: String = "key-1",
    ): Long = writeViaInvite(RollingPaperPrincipal.Member(MemberId(sender)), slug, RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, content, requestKey)

    private fun RollingPaperCommandService.writeReply(
        sender: Long,
        rollingPaperId: Long,
        content: String = "답장",
        requestKey: String = "reply-1",
    ): Long = writeReply(RollingPaperPrincipal.Member(MemberId(sender)), rollingPaperId, RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, content, requestKey)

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
    }

    private class FakeRollingPaperPersistencePort : RollingPaperPersistencePort {
        private val store = mutableListOf<RollingPaper>()
        private var seq = 100L

        /** 임의 글(이전 기수 등)을 직접 넣는다. */
        fun seed(paper: RollingPaper) {
            store.add(paper)
        }

        override fun save(rollingPaper: RollingPaper): RollingPaper {
            // id 가 있으면 update(markRead 등) — 자기 자신 교체. 없으면 insert + 중복 검사.
            if (rollingPaper.id != null) {
                store.removeAll { it.id == rollingPaper.id }
                store.add(rollingPaper)
                return rollingPaper
            }
            val duplicate =
                store.any {
                    it.deletedAt == null && it.senderId == rollingPaper.senderId && it.requestKey == rollingPaper.requestKey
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
                    replyToId = rollingPaper.replyToId,
                    requestKey = rollingPaper.requestKey,
                    createdAt = rollingPaper.createdAt ?: Instant.now(),
                )
            store.add(saved)
            return saved
        }

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = store.any { it.deletedAt == null && it.senderId.value == senderParticipantId && it.requestKey == requestKey }

        override fun findByIdOrNull(id: Long): RollingPaper? = store.firstOrNull { it.id?.value == id && it.deletedAt == null }

        override fun findRepliedOriginIds(
            senderParticipantId: Long,
            originIds: Set<Long>,
        ): Set<Long> = throw NotImplementedError("작성 경로 미사용")

        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = throw NotImplementedError("작성 경로 미사용")

        override fun findReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("작성 경로 미사용")

        override fun findSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("작성 경로 미사용")

        override fun countReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("작성 경로 미사용")

        override fun countSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("작성 경로 미사용")

        override fun countNewReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("작성 경로 미사용")
    }

    private class FakeRollingPaperMemberPersistencePort(
        private val conflictOnMemberIds: Set<Long> = emptySet(),
    ) : RollingPaperMemberPersistencePort {
        override fun lockActiveExternalMember(id: core.domain.externalMember.vo.ExternalMemberId): Boolean = true

        val store = mutableListOf<RollingPaperMember>()
        private var seq = 0L

        /** 받는 사람(초대 주인·답장 상대) 참여자를 미리 넣는다. */
        fun seedMember(
            memberId: Long,
            slug: String,
        ): RollingPaperMember = persist(RollingPaperMember.ofMember(MemberId(memberId), slug))

        private fun persist(m: RollingPaperMember): RollingPaperMember {
            val saved =
                RollingPaperMember(
                    id = RollingPaperMemberId(++seq),
                    memberId = m.memberId,
                    externalMemberId = m.externalMemberId,
                    inviteSlug = m.inviteSlug,
                    createdAt = m.createdAt ?: Instant.now(),
                )
            store.add(saved)
            return saved
        }

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember {
            if (rollingPaperMember.memberId?.value in conflictOnMemberIds) {
                throw DataIntegrityViolationException("uk_rolling_paper_members_member")
            }
            if (store.any { it.memberId != null && it.memberId == rollingPaperMember.memberId }) {
                throw DataIntegrityViolationException("uk_rolling_paper_members_member")
            }
            if (store.any { it.inviteSlug == rollingPaperMember.inviteSlug }) {
                throw DataIntegrityViolationException("uk_rolling_paper_members_invite_slug")
            }
            return persist(rollingPaperMember)
        }

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = store.firstOrNull { it.id == id }

        override fun findByMemberId(memberId: MemberId): RollingPaperMember? = store.firstOrNull { it.memberId == memberId }

        override fun findByExternalMemberId(externalMemberId: core.domain.externalMember.vo.ExternalMemberId): RollingPaperMember? = store.firstOrNull { it.externalMemberId == externalMemberId }

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = store.firstOrNull { it.inviteSlug == inviteSlug }

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = store.filter { it.id in ids }
    }

    /** 외부인은 이 테스트에서 참여자로 등장하지 않아 항상 비어 있다(회원 경로만 검증). */
    private class FakeExternalMemberPersistencePort : ExternalMemberPersistencePort {
        override fun save(externalMember: ExternalMember): ExternalMember = throw NotImplementedError("테스트 미사용")

        override fun findById(id: ExternalMemberId): ExternalMember? = null

        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = emptyList()

        override fun findLockedByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ): ExternalMember? = null

        override fun findByIdForShare(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? = findById(id)

        override fun hardDelete(id: ExternalMemberId): Unit = throw NotImplementedError("테스트 미사용")
    }

    private class FakeExternalMemberRefreshTokenPersistencePort : ExternalMemberRefreshTokenPersistencePort {
        override fun save(
            externalMemberId: ExternalMemberId,
            tokenHash: String,
            deviceId: String?,
            issuedAt: java.time.Instant,
            expiresAt: java.time.Instant,
            tokenJti: String,
        ): Unit = throw NotImplementedError("테스트 미사용")

        override fun deleteByExternalMemberIdAndDeviceId(
            externalMemberId: ExternalMemberId,
            deviceId: String,
        ): Unit = throw NotImplementedError("테스트 미사용")

        override fun deleteByExternalMemberId(externalMemberId: ExternalMemberId): Unit = Unit

        override fun countActiveByExternalMemberId(externalMemberId: ExternalMemberId): Long = 0

        override fun deleteOldestActiveExcept(
            externalMemberId: ExternalMemberId,
            keep: Int,
        ): Unit = Unit

        override fun deleteByTokenHashIfExternal(tokenHash: String): ExternalMemberId? = null

        override fun findExternalMemberIdByTokenHashIfNotRotated(
            tokenHash: String,
            now: java.time.Instant,
        ): ExternalMemberId? = null
    }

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
            return memberId.value in rolesInCohort
        }

        override fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient> = throw NotImplementedError("작성 경로 미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ): Int? = throw NotImplementedError("작성 경로 미사용")

        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = throw NotImplementedError("작성 경로 미사용")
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
