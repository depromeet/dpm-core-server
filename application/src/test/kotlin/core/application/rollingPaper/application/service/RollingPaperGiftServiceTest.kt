package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.support.MutableClock
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.AuthorityId
import core.domain.cohort.vo.CohortId
import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.port.outbound.ExternalMemberPersistencePort
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.aggregate.Member
import core.domain.member.enums.OAuthProvider
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperGiftPreviewStatus
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import core.domain.rollingPaper.vo.RollingPaperGiftId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * 만들기·확정·미리보기·받기의 실제 동작을 Fake 포트 + 실제 서비스로 검증한다(#836, 받는 쪽 #832).
 * 보낸 사람 이름·도달 판정은 실제 [RollingPaperParticipantAssembler] 를 Fake 포트로 조립해 받은·보낸 목록과 같은 기준을 쓴다.
 */
class RollingPaperGiftServiceTest {
    private val cohort = 19L
    private val otherCohort = 18L
    private val start = Instant.parse("2026-12-20T00:00:00Z")
    private val end = Instant.parse("2026-12-26T00:00:00Z")
    private val open = Instant.parse("2026-12-22T00:00:00Z")
    private val closed = Instant.parse("2026-12-27T00:00:00Z")

    // 외부인 보낸 사람(참여자 id 10, 외부인 id 100). 미리보기·받기 테스트의 gift 주인.
    private val senderParticipantId = 10L
    private val senderExternalId = 100L
    private val senderName = "민지"
    private val giftCreatedAt = Instant.parse("2026-12-21T09:00:00Z")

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
    fun `받는 사람 이름이 형식에 맞지 않으면 400-07 이다`() {
        val f = fixture(now = open)

        assertThatThrownBy { f.service.create(member(1), "   ", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.RECIPIENT_NAME_INVALID)
            }
    }

    @Test
    fun `작성 기간이 아니면 400-03 이고 저장하지 않는다`() {
        val f = fixture(now = closed)

        assertThatThrownBy { f.service.create(member(1), "영희", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.EVENT_NOT_OPEN)
            }
        assertThat(f.gifts.store).isEmpty()
    }

    @Test
    fun `저장 중 다른 UNIQUE 충돌이 나고 requestKey 로도 못 찾으면 409-02 다`() {
        val f = fixture(now = open, failSaveWithIntegrity = true)

        assertThatThrownBy { f.service.create(member(1), "영희", "내용", requestKey = "key-1") }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.PARTICIPANT_CONFLICT)
            }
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
        f.members.seedMember(memberId = 2)
        val token = f.service.create(member(1), "영희", "내용", requestKey = "key-1").token

        assertThatThrownBy { f.service.confirm(member(2), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `token 형식이 아니면 확정은 404-06 이다`() {
        val f = fixture(now = open)

        assertThatThrownBy { f.service.confirm(member(1), "SHORT") }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    // --- 미리보기 ---

    @Test
    fun `비로그인 미리보기는 보낸 사람 실명과 CLAIMABLE 을 돌려준다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()

        val response = f.service.preview(null, token)

        assertThat(response.senderName).isEqualTo(senderName)
        assertThat(response.state).isEqualTo(RollingPaperGiftPreviewStatus.CLAIMABLE)
    }

    @Test
    fun `보낸 본인이 미리보기하면 MINE 이다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()

        val response = f.service.preview(external(senderExternalId), token)

        assertThat(response.state).isEqualTo(RollingPaperGiftPreviewStatus.MINE)
    }

    @Test
    fun `내가 받은 링크를 미리보기하면 CLAIMED_BY_ME 다`() {
        val f = fixture(now = open)
        val me = f.members.seedMember(memberId = 2)
        val paper = f.papers.seed(receiverId = requireNotNull(me.id))
        val token = f.seedClaimedGift(linkedRollingPaperId = requireNotNull(paper.id))

        val response = f.service.preview(member(2), token)

        assertThat(response.state).isEqualTo(RollingPaperGiftPreviewStatus.CLAIMED_BY_ME)
    }

    @Test
    fun `남이 받은 링크를 미리보기하면 CLAIMED_BY_OTHER 다`() {
        val f = fixture(now = open)
        val other = f.members.seedMember(memberId = 2)
        val paper = f.papers.seed(receiverId = requireNotNull(other.id))
        val token = f.seedClaimedGift(linkedRollingPaperId = requireNotNull(paper.id))

        val response = f.service.preview(member(3), token)

        assertThat(response.state).isEqualTo(RollingPaperGiftPreviewStatus.CLAIMED_BY_OTHER)
    }

    @Test
    fun `기간 밖이면 미리보기는 EVENT_CLOSED 다`() {
        val f = fixture(now = closed)
        val token = f.seedSentGift()

        val response = f.service.preview(null, token)

        assertThat(response.state).isEqualTo(RollingPaperGiftPreviewStatus.EVENT_CLOSED)
    }

    @Test
    fun `보낸 사람이 탈퇴·삭제면 미리보기는 404-06 이다`() {
        val f = fixture(now = open, senderDeleted = true)
        val token = f.seedSentGift()

        assertThatThrownBy { f.service.preview(null, token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `다른 기수 링크를 미리보기하면 404-06 이다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift(cohortId = otherCohort)

        assertThatThrownBy { f.service.preview(null, token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `미리보기는 참여자 행을 만들지 않는다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()
        val before = f.members.store.size

        f.service.preview(member(99), token)

        assertThat(f.members.store.size).isEqualTo(before)
    }

    // --- 받기 ---

    @Test
    fun `신규 회원이 받으면 롤페가 생기고 gift 는 CLAIMED 로 연결되며 fromGift 이벤트가 발행된다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()

        val rollingPaperId = f.service.claim(member(2), token)

        val paper = requireNotNull(f.papers.findByIdOrNull(rollingPaperId))
        assertThat(paper.senderId.value).isEqualTo(senderParticipantId)
        assertThat(paper.content).isEqualTo("보낸 내용")
        assertThat(paper.createdAt).isEqualTo(giftCreatedAt) // 작성 시각 = 보낸 사람이 쓴 시각
        assertThat(paper.requestKey).isEqualTo("gift-$token")
        val gift = requireNotNull(f.gifts.findByToken(token))
        assertThat(gift.status).isEqualTo(RollingPaperGiftStatus.CLAIMED)
        assertThat(gift.rollingPaperId?.value).isEqualTo(rollingPaperId)
        assertThat(gift.claimedAt).isEqualTo(open)
        val event = f.publisher.events.filterIsInstance<RollingPaperWrittenEvent>().single()
        assertThat(event.fromGift).isTrue()
        assertThat(event.senderName).isEqualTo(senderName)
        assertThat(event.senderMemberId).isNull() // 보낸 사람은 외부인
        assertThat(event.rollingPaperId).isEqualTo(rollingPaperId)
    }

    @Test
    fun `공유만 하고 완료를 안 누른 DRAFT 링크도 받을 수 있다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift(status = RollingPaperGiftStatus.DRAFT)

        val rollingPaperId = f.service.claim(member(2), token)

        assertThat(requireNotNull(f.gifts.findByToken(token)).status).isEqualTo(RollingPaperGiftStatus.CLAIMED)
        assertThat(f.papers.findByIdOrNull(rollingPaperId)).isNotNull()
    }

    @Test
    fun `보낸 본인은 받을 수 없다 403-04`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()

        assertThatThrownBy { f.service.claim(external(senderExternalId), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_CLAIM_SELF_NOT_ALLOWED)
            }
    }

    @Test
    fun `이미 다른 사람이 받은 링크는 409-04 다`() {
        val f = fixture(now = open)
        val other = f.members.seedMember(memberId = 2)
        val paper = f.papers.seed(receiverId = requireNotNull(other.id))
        val token = f.seedClaimedGift(linkedRollingPaperId = requireNotNull(paper.id))

        assertThatThrownBy { f.service.claim(member(3), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_ALREADY_CLAIMED)
            }
    }

    @Test
    fun `내가 이미 받은 링크를 다시 받으면 같은 rollingPaperId 를 돌려준다`() {
        val f = fixture(now = open)
        val me = f.members.seedMember(memberId = 2)
        val paper = f.papers.seed(receiverId = requireNotNull(me.id))
        val token = f.seedClaimedGift(linkedRollingPaperId = requireNotNull(paper.id))

        val rollingPaperId = f.service.claim(member(2), token)

        assertThat(rollingPaperId).isEqualTo(requireNotNull(paper.id).value)
    }

    @Test
    fun `보낸 사람이 탈퇴·삭제면 받기는 404-06 이다`() {
        val f = fixture(now = open, senderDeleted = true)
        val token = f.seedSentGift()

        assertThatThrownBy { f.service.claim(member(2), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `기간 밖이면 받기는 400-03 이다`() {
        val f = fixture(now = closed)
        val token = f.seedSentGift()

        assertThatThrownBy { f.service.claim(member(2), token) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.EVENT_NOT_OPEN)
            }
    }

    // --- 보낸 목록에서 대기 중 롤페 지우기(숨기기) ---

    @Test
    fun `대기 중 롤페를 지우면 hidden_at 이 찍히고 pending 목록에서 빠진다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()
        val giftId = f.giftId(token)

        f.service.hidePending(external(senderExternalId), giftId)

        assertThat(requireNotNull(f.gifts.findByToken(token)).hiddenAt).isEqualTo(open)
        assertThat(f.gifts.findSentByParticipant(senderParticipantId, cohort)).isEmpty()
    }

    @Test
    fun `이미 지운 롤페를 다시 지워도 204 이고 hidden_at 이 그대로다(멱등)`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()
        val giftId = f.giftId(token)
        f.service.hidePending(external(senderExternalId), giftId)
        val firstHiddenAt = requireNotNull(f.gifts.findByToken(token)).hiddenAt

        f.clock.now = closed // 재호출 시각을 바꿔도
        f.service.hidePending(external(senderExternalId), giftId)

        assertThat(requireNotNull(f.gifts.findByToken(token)).hiddenAt).isEqualTo(firstHiddenAt)
    }

    @Test
    fun `남의 giftId 를 지우려 하면 404-06 이다`() {
        val f = fixture(now = open)
        f.members.seedMember(memberId = 2)
        val giftId = f.giftId(f.seedSentGift())

        assertThatThrownBy { f.service.hidePending(member(2), giftId) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
        assertThat(requireNotNull(f.gifts.findByToken("a1b2c3d4e5f6g7h8")).hiddenAt).isNull()
    }

    @Test
    fun `없는 giftId 를 지우면 404-06 이다`() {
        val f = fixture(now = open)

        assertThatThrownBy { f.service.hidePending(external(senderExternalId), 9999) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `참여자 행이 없는 사용자가 지우면 404-06 이다`() {
        val f = fixture(now = open)
        val giftId = f.giftId(f.seedSentGift())

        assertThatThrownBy { f.service.hidePending(member(99), giftId) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_NOT_FOUND)
            }
    }

    @Test
    fun `이미 친구가 받은 롤페는 지울 수 없다 409-04`() {
        val f = fixture(now = open)
        val other = f.members.seedMember(memberId = 2)
        val paper = f.papers.seed(receiverId = requireNotNull(other.id))
        val token = f.seedClaimedGift(linkedRollingPaperId = requireNotNull(paper.id))
        val giftId = f.giftId(token)

        assertThatThrownBy { f.service.hidePending(external(senderExternalId), giftId) }
            .isInstanceOfSatisfying(BusinessException::class.java) {
                assertThat(it.getCode()).isEqualTo(RollingPaperExceptionCode.GIFT_ALREADY_CLAIMED)
            }
    }

    @Test
    fun `DRAFT 도 지울 수 있다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift(status = RollingPaperGiftStatus.DRAFT)
        val giftId = f.giftId(token)

        f.service.hidePending(external(senderExternalId), giftId)

        assertThat(requireNotNull(f.gifts.findByToken(token)).hiddenAt).isEqualTo(open)
    }

    @Test
    fun `숨긴 롤페도 미리보기는 CLAIMABLE 이고 받으면 롤페로 연결된다`() {
        val f = fixture(now = open)
        val token = f.seedSentGift()
        f.service.hidePending(external(senderExternalId), f.giftId(token))

        assertThat(f.service.preview(null, token).state).isEqualTo(RollingPaperGiftPreviewStatus.CLAIMABLE)

        val rollingPaperId = f.service.claim(member(2), token)
        val gift = requireNotNull(f.gifts.findByToken(token))
        assertThat(gift.status).isEqualTo(RollingPaperGiftStatus.CLAIMED)
        assertThat(gift.rollingPaperId?.value).isEqualTo(rollingPaperId)
        assertThat(f.papers.findByIdOrNull(rollingPaperId)).isNotNull()
    }

    // --- 헬퍼 ---

    private fun member(id: Long): RollingPaperPrincipal = RollingPaperPrincipal.Member(MemberId(id))

    private fun external(id: Long): RollingPaperPrincipal = RollingPaperPrincipal.External(ExternalMemberId(id))

    private fun RollingPaperGiftService.create(
        principal: RollingPaperPrincipal,
        name: String,
        content: String,
        requestKey: String,
    ) = create(principal, name, content, RollingPaperStationery.HOLLY, RollingPaperVisibility.PUBLIC, requestKey)

    private inner class Fixture(
        val service: RollingPaperGiftService,
        val members: FakeMemberPort,
        val gifts: FakeGiftPort,
        val papers: FakeRollingPaperPort,
        val publisher: CapturingPublisher,
        val clock: MutableClock,
    ) {
        /** 저장된 gift 의 id. hidePending 은 giftId(Long)로 호출하므로 token 으로 역조회해 쓴다. */
        fun giftId(token: String): Long = requireNotNull(requireNotNull(gifts.findByToken(token)).id).value

        /** 외부인(senderParticipantId)이 보낸 gift 한 건을 저장하고 token 을 돌려준다. */
        fun seedSentGift(
            status: RollingPaperGiftStatus = RollingPaperGiftStatus.SENT,
            cohortId: Long = cohort,
            token: String = "a1b2c3d4e5f6g7h8",
        ): String {
            gifts.store.add(
                RollingPaperGift(
                    id = RollingPaperGiftId(gifts.nextId()),
                    cohortId = CohortId(cohortId),
                    senderId = RollingPaperMemberId(senderParticipantId),
                    recipientName = "영희",
                    stationery = RollingPaperStationery.HOLLY,
                    visibility = RollingPaperVisibility.PUBLIC,
                    content = "보낸 내용",
                    token = token,
                    requestKey = "req-$token",
                    status = status,
                    createdAt = giftCreatedAt,
                ),
            )
            return token
        }

        fun seedClaimedGift(
            linkedRollingPaperId: RollingPaperId,
            token: String = "a1b2c3d4e5f6g7h8",
        ): String {
            gifts.store.add(
                RollingPaperGift(
                    id = RollingPaperGiftId(gifts.nextId()),
                    cohortId = CohortId(cohort),
                    senderId = RollingPaperMemberId(senderParticipantId),
                    recipientName = "영희",
                    stationery = RollingPaperStationery.HOLLY,
                    visibility = RollingPaperVisibility.PUBLIC,
                    content = "보낸 내용",
                    token = token,
                    requestKey = "req-$token",
                    status = RollingPaperGiftStatus.CLAIMED,
                    rollingPaperId = linkedRollingPaperId,
                    claimedAt = open,
                    createdAt = giftCreatedAt,
                ),
            )
            return token
        }
    }

    private fun fixture(
        now: Instant,
        failSaveWithIntegrity: Boolean = false,
        senderDeleted: Boolean = false,
    ): Fixture {
        val members = FakeMemberPort()
        // 외부인 보낸 사람 참여자 + 외부인 계정 등록
        members.seedExternal(participantId = senderParticipantId, externalId = senderExternalId)
        val externals =
            FakeExternalPort(
                listOf(
                    ExternalMember(
                        id = ExternalMemberId(senderExternalId),
                        provider = OAuthProvider.KAKAO,
                        externalId = "ext-$senderExternalId",
                        name = senderName,
                        deletedAt = if (senderDeleted) now else null,
                    ),
                ),
            )
        val gifts = FakeGiftPort(failSaveWithIntegrity)
        val papers = FakeRollingPaperPort()
        val publisher = CapturingPublisher()
        val clock = MutableClock(now)
        val assembler = RollingPaperParticipantAssembler(members, FakeMemberQuery(), externals, FakeRecipientPort())
        val service =
            RollingPaperGiftService(
                rollingPaperGiftPersistencePort = gifts,
                rollingPaperPersistencePort = papers,
                rollingPaperMemberPersistencePort = members,
                currentMemberResolver = CurrentRollingPaperMemberResolver(members),
                participantAssembler = assembler,
                cohortQueryUseCase = FakeCohortQueryUseCase(CohortId(cohort)),
                eventProperties =
                    RollingPaperEventProperties(
                        OffsetDateTime.ofInstant(start, ZoneOffset.UTC),
                        OffsetDateTime.ofInstant(end, ZoneOffset.UTC),
                    ),
                eventPublisher = publisher,
                clock = clock,
            )
        return Fixture(service, members, gifts, papers, publisher, clock)
    }

    private class CapturingPublisher : ApplicationEventPublisher {
        val events = mutableListOf<Any>()

        override fun publishEvent(event: Any) {
            events.add(event)
        }

        override fun publishEvent(event: ApplicationEvent) {
            events.add(event)
        }
    }

    private class FakeCohortQueryUseCase(
        private val active: CohortId,
    ) : CohortQueryUseCase {
        override fun getActiveCohortId(): CohortId = active

        override fun getActiveCohortValue(): String = active.value.toString()

        override fun findActiveCohortId(): CohortId = active
    }

    /** 회원·외부인 참여자를 다루는 조회·생성 fake. getOrCreate 는 없으면 새 id 를 부여해 저장한다. */
    private class FakeMemberPort : RollingPaperMemberPersistencePort {
        val store = mutableListOf<RollingPaperMember>()
        private var seq = 0L

        fun seedMember(memberId: Long): RollingPaperMember =
            RollingPaperMember(id = RollingPaperMemberId(++seq), memberId = MemberId(memberId), inviteSlug = "a".repeat(16))
                .also { store.add(it) }

        fun seedExternal(
            participantId: Long,
            externalId: Long,
        ): RollingPaperMember {
            if (participantId > seq) seq = participantId
            return RollingPaperMember(
                id = RollingPaperMemberId(participantId),
                externalMemberId = ExternalMemberId(externalId),
                inviteSlug = "b".repeat(16),
            ).also { store.add(it) }
        }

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

        fun nextId(): Long = ++seq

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

        override fun findByIdForUpdate(giftId: Long): RollingPaperGift? = store.firstOrNull { it.id?.value == giftId }

        override fun findSentByParticipant(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaperGift> =
            store
                .filter {
                    it.senderId.value == senderParticipantId &&
                        it.cohortId.value == cohortId &&
                        it.status == RollingPaperGiftStatus.SENT &&
                        it.hiddenAt == null
                }.sortedWith(compareByDescending<RollingPaperGift> { it.createdAt }.thenByDescending { it.id?.value })

        override fun findClaimedRollingPaperIdsIn(rollingPaperIds: Set<Long>): Set<Long> = store.mapNotNull { it.rollingPaperId?.value }.filter { it in rollingPaperIds }.toSet()
    }

    /** 받기로 생기는 롤페만 다루는 인메모리 fake(save·findByIdOrNull). 나머지는 이 테스트에서 안 쓴다. */
    private class FakeRollingPaperPort : RollingPaperPersistencePort {
        val store = mutableListOf<RollingPaper>()
        private var seq = 0L

        fun seed(receiverId: RollingPaperMemberId): RollingPaper =
            RollingPaper(
                id = RollingPaperId(++seq),
                senderId = RollingPaperMemberId(999),
                receiverId = receiverId,
                cohortId = CohortId(19),
                stationery = RollingPaperStationery.HOLLY,
                visibility = RollingPaperVisibility.PUBLIC,
                content = "기존 글",
                requestKey = "seed-$seq",
                createdAt = Instant.parse("2026-12-21T00:00:00Z"),
            ).also { store.add(it) }

        override fun save(rollingPaper: RollingPaper): RollingPaper =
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
                createdAt = rollingPaper.createdAt,
            ).also { store.add(it) }

        override fun findByIdOrNull(id: Long): RollingPaper? = store.firstOrNull { it.id?.value == id }

        override fun existsBySenderIdAndRequestKey(
            senderParticipantId: Long,
            requestKey: String,
        ): Boolean = throw NotImplementedError("이 테스트 경로 미사용")

        override fun findRepliedOriginIds(
            senderParticipantId: Long,
            originIds: Set<Long>,
        ): Set<Long> = throw NotImplementedError("이 테스트 경로 미사용")

        override fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long> = throw NotImplementedError("미사용")

        override fun findReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("미사용")

        override fun findSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): List<RollingPaper> = throw NotImplementedError("미사용")

        override fun countReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("미사용")

        override fun countSent(
            senderParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("미사용")

        override fun countNewReceived(
            receiverParticipantId: Long,
            cohortId: Long,
        ): Int = throw NotImplementedError("미사용")
    }

    /** 외부인 보낸 사람 조회용 fake. 조립기는 findByIds 만 쓴다. */
    private class FakeExternalPort(
        externals: List<ExternalMember>,
    ) : ExternalMemberPersistencePort {
        private val byId = externals.associateBy { requireNotNull(it.id) }

        override fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember> = ids.mapNotNull { byId[it] }

        override fun findById(id: ExternalMemberId): ExternalMember? = byId[id]

        override fun save(externalMember: ExternalMember): ExternalMember = throw NotImplementedError("미사용")

        override fun findLockedByProviderAndExternalId(
            provider: OAuthProvider,
            externalId: String,
        ): ExternalMember? = throw NotImplementedError("미사용")

        override fun findByIdForUpdate(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("미사용")

        override fun findByIdForShare(id: ExternalMemberId): ExternalMember? = throw NotImplementedError("미사용")

        override fun hardDelete(id: ExternalMemberId): Unit = throw NotImplementedError("미사용")
    }

    /** 보낸 사람이 외부인이라 회원 조회는 비어 있다(조립기 member 경로 미사용). */
    private class FakeMemberQuery : MemberQueryUseCase {
        override fun getMembersByIds(memberIds: List<MemberId>): List<Member> = emptyList()

        override fun getMemberById(memberId: MemberId): Member = throw NotImplementedError("미사용")

        override fun getMemberNameRoleByMemberId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getAll(): List<Member> = throw NotImplementedError("미사용")

        override fun getMemberTeamNumber(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun getMemberTeamNumberByMemberIds(memberIds: List<MemberId>) = throw NotImplementedError("미사용")

        override fun getMemberTeamId(memberId: MemberId) = throw NotImplementedError("미사용")

        override fun findAllMemberIdsByCohortIdAndAuthorityId(
            cohortId: CohortId,
            authorityId: AuthorityId,
        ) = throw NotImplementedError("미사용")

        override fun getMemberIdsByCohortId(cohortId: CohortId) = throw NotImplementedError("미사용")
    }

    /** 디퍼 판정은 비운다(보낸 사람 외부인은 디퍼가 아니라 이름만). */
    private class FakeRecipientPort : RollingPaperRecipientPersistencePort {
        override fun findDeeperTeamNumbers(
            memberIds: Set<Long>,
            cohortId: CohortId,
        ): Map<Long, Int?> = emptyMap()

        override fun isRecipient(
            memberId: MemberId,
            cohortId: CohortId,
        ): Boolean = false

        override fun findRecipients(cohortId: CohortId) = throw NotImplementedError("미사용")

        override fun findTeamNumber(
            memberId: MemberId,
            cohortId: CohortId,
        ) = throw NotImplementedError("미사용")
    }
}
