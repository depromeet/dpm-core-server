package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.vo.RollingPaperGiftId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 만들기·확정의 실제 동작을 Fake 포트 + 실제 서비스로 검증한다(#836, 보내는 쪽).
 * 미리보기·받기는 아직 Mock 이라 여기서 다루지 않는다.
 */
class RollingPaperGiftServiceTest {
    private val cohort = 19L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val open = Instant.parse("2026-12-22T00:00:00Z")
    private val closed = Instant.parse("2026-12-27T00:00:00Z")

    // --- 만들기 ---

    @Test
    fun `만들기는 DRAFT 로 저장하고 16자 token 과 giftId 를 돌려준다`() {
        val f = fixture(now = open)

        val response = f.service.create(member(1), "영희", "메리 크리스마스", requestKey = "key-1")

        assertThat(response.giftId).isGreaterThan(0)
        assertThat(response.token).matches("[a-z0-9]{16}")
        val saved = f.gifts.store.single()
        assertThat(saved.status).isEqualTo(RollingPaperGiftStatus.DRAFT)
        assertThat(saved.recipientName).isEqualTo("영희")
        assertThat(saved.sentAt).isNull()
    }

    @Test
    fun `같은 requestKey 재요청이면 새로 저장하지 않고 같은 giftId·token 을 돌려준다`() {
        val f = fixture(now = open)

        val first = f.service.create(member(1), "영희", "내용", requestKey = "key-1")
        val second = f.service.create(member(1), "영희", "내용", requestKey = "key-1")

        assertThat(second.giftId).isEqualTo(first.giftId)
        assertThat(second.token).isEqualTo(first.token)
        assertThat(f.gifts.store).hasSize(1)
    }

    @Test
    fun `같은 사람이 gift 를 여러 개 만들면 token 이 각각 다르다`() {
        val f = fixture(now = open)

        val a = f.service.create(member(1), "영희", "내용", requestKey = "key-1")
        val b = f.service.create(member(1), "민수", "내용", requestKey = "key-2")

        assertThat(a.token).isNotEqualTo(b.token)
        assertThat(f.gifts.store).hasSize(2)
    }

    @Test
    fun `받는 사람 이름이 형식에 맞지 않으면 400-07 이다`() {
        val f = fixture(now = open)

        assertThatThrownBy { f.service.create(member(1), "   ", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.RECIPIENT_NAME_INVALID) }
    }

    @Test
    fun `작성 기간이 아니면 400-03 이고 저장하지 않는다`() {
        val f = fixture(now = closed)

        assertThatThrownBy { f.service.create(member(1), "영희", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.EVENT_NOT_OPEN) }
        assertThat(f.gifts.store).isEmpty()
    }

    @Test
    fun `저장 중 다른 UNIQUE 충돌이 나고 requestKey 로도 못 찾으면 409-02 다`() {
        val f = fixture(now = open, failSaveWithIntegrity = true)

        assertThatThrownBy { f.service.create(member(1), "영희", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.PARTICIPANT_CONFLICT) }
    }

    // --- 확정 ---

    @Test
    fun `확정은 DRAFT 를 SENT 로 바꾸고 sent_at 을 채운다`() {
        val f = fixture(now = open)
        val token = f.service.create(member(1), "영희", "내용", requestKey = "key-1").token

        f.service.confirm(member(1), token)

        val gift = requireNotNull(f.gifts.findByToken(token))
        assertThat(gift.status).isEqualTo(RollingPaperGiftStatus.SENT)
        assertThat(gift.sentAt).isEqualTo(open)
    }

    @Test
    fun `이미 SENT 인 gift 를 다시 확정해도 상태와 sent_at 이 그대로다`() {
        val f = fixture(now = open)
        val token = f.service.create(member(1), "영희", "내용", requestKey = "key-1").token
        f.service.confirm(member(1), token)
        val sentAtAfterFirst = requireNotNull(f.gifts.findByToken(token)).sentAt

        f.service.confirm(member(1), token)

        val gift = requireNotNull(f.gifts.findByToken(token))
        assertThat(gift.status).isEqualTo(RollingPaperGiftStatus.SENT)
        assertThat(gift.sentAt).isEqualTo(sentAtAfterFirst)
    }

    @Test
    fun `남의 token 을 확정하려 하면 404-06 이다`() {
        val f = fixture(now = open)
        f.members.seed(memberId = 2) // 확정 시도자(참여자는 있으나 보낸 본인이 아님)
        val token = f.service.create(member(1), "영희", "내용", requestKey = "key-1").token

        assertThatThrownBy { f.service.confirm(member(2), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND) }
    }

    @Test
    fun `참여자 행이 없는 사용자가 확정하면 404-06 이다`() {
        val f = fixture(now = open)
        val token = f.service.create(member(1), "영희", "내용", requestKey = "key-1").token

        assertThatThrownBy { f.service.confirm(member(99), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND) }
    }

    @Test
    fun `token 형식이 아니면 확정은 404-06 이다`() {
        val f = fixture(now = open)

        assertThatThrownBy { f.service.confirm(member(1), "SHORT") }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND) }
    }

    // --- 헬퍼 ---

    private fun member(id: Long): RollingPaperPrincipal = RollingPaperPrincipal.Member(MemberId(id))

    private fun RollingPaperGiftService.create(
        principal: RollingPaperPrincipal,
        name: String,
        content: String,
        requestKey: String,
    ) = create(principal, name, content, RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, requestKey)

    private class Fixture(
        val service: RollingPaperGiftService,
        val members: FakeMemberPort,
        val gifts: FakeGiftPort,
    )

    private fun fixture(
        now: Instant,
        failSaveWithIntegrity: Boolean = false,
    ): Fixture {
        val members = FakeMemberPort()
        val gifts = FakeGiftPort(failSaveWithIntegrity)
        val service =
            RollingPaperGiftService(
                rollingPaperGiftPersistencePort = gifts,
                currentMemberResolver = CurrentRollingPaperMemberResolver(members),
                cohortQueryUseCase = FakeCohortQueryUseCase(CohortId(cohort)),
                eventProperties =
                    RollingPaperEventProperties(
                        OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
                        OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
                    ),
                clock = MutableClock(now),
            )
        return Fixture(service, members, gifts)
    }

    private class FakeCohortQueryUseCase(
        private val active: CohortId,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = active

        override fun getActiveCohortValue(): String = active.value.toString()

        override fun findActiveCohortId(): CohortId = active
    }

    /** 회원 참여자만 다루는 조회·생성 fake. getOrCreate 는 없으면 새 id 를 부여해 저장한다. */
    private class FakeMemberPort : RollingPaperMemberPersistencePort {
        val store = mutableListOf<RollingPaperMember>()
        private var seq = 0L

        fun seed(memberId: Long): RollingPaperMember =
            RollingPaperMember(id = RollingPaperMemberId(++seq), memberId = MemberId(memberId), inviteSlug = "a".repeat(16))
                .also { store.add(it) }

        override fun findByMemberId(memberId: MemberId): RollingPaperMember? = store.firstOrNull { it.memberId == memberId }

        override fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember =
            RollingPaperMember(
                id = RollingPaperMemberId(++seq),
                memberId = rollingPaperMember.memberId,
                externalMemberId = rollingPaperMember.externalMemberId,
                inviteSlug = rollingPaperMember.inviteSlug,
            ).also { store.add(it) }

        override fun lockActiveExternalMember(id: ExternalMemberId): Boolean = true

        override fun findById(id: RollingPaperMemberId): RollingPaperMember? = store.firstOrNull { it.id == id }

        override fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember> = store.filter { it.id in ids }

        override fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember? = store.firstOrNull { it.externalMemberId == externalMemberId }

        override fun findByInviteSlug(inviteSlug: String): RollingPaperMember? = store.firstOrNull { it.inviteSlug == inviteSlug }
    }

    /** 인메모리 gift 저장소. (sender, requestKey)·token UNIQUE 를 흉내 내 중복 저장 시 DataIntegrityViolationException 을 던진다. */
    private class FakeGiftPort(
        private val failSaveWithIntegrity: Boolean = false,
    ) : RollingPaperGiftPersistencePort {
        val store = mutableListOf<RollingPaperGift>()
        private var seq = 0L

        override fun save(gift: RollingPaperGift): RollingPaperGift {
            if (failSaveWithIntegrity) throw DataIntegrityViolationException("forced")
            if (gift.id != null) {
                store.removeAll { it.id == gift.id }
                store.add(gift)
                return gift
            }
            val duplicate =
                store.any {
                    (it.senderId == gift.senderId && it.requestKey == gift.requestKey) || it.token == gift.token
                }
            if (duplicate) throw DataIntegrityViolationException("uk_rolling_paper_gifts")
            val saved =
                RollingPaperGift(
                    id = RollingPaperGiftId(++seq),
                    cohortId = gift.cohortId,
                    senderId = gift.senderId,
                    recipientName = gift.recipientName,
                    stationery = gift.stationery,
                    visibility = gift.visibility,
                    content = gift.content,
                    token = gift.token,
                    requestKey = gift.requestKey,
                    status = gift.status,
                    sentAt = gift.sentAt,
                    createdAt = gift.createdAt,
                )
            store.add(saved)
            return saved
        }

        override fun findBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): RollingPaperGift? = store.firstOrNull { it.senderId.value == senderParticipantId && it.requestKey == requestKey }

        override fun findByToken(token: String): RollingPaperGift? = store.firstOrNull { it.token == token }

        override fun findByTokenForUpdate(token: String): RollingPaperGift? = findByToken(token)

        override fun findSentByParticipant(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaperGift> = throw NotImplementedError("만들기·확정 경로 미사용")
    }
}
