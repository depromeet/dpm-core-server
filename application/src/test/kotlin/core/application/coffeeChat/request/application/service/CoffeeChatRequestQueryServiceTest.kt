package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.FIRST_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_20
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.OPEN_CHAT_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_ADDRESS
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_MAP_URL
import core.application.support.CoffeeChatRequestTestFixture.Companion.PLACE_NAME
import core.application.support.CoffeeChatRequestTestFixture.Companion.SECOND_PROPOSED_AT
import core.application.support.CoffeeChatRequestTestFixture.Companion.STORY
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberPart
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CoffeeChatRequestQueryServiceTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val service = fixture.queryService
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2, part = MemberPart.DESIGN)
    private val stranger = fixture.deeper(3)

    @Test
    fun `신청한 회원이 보면 보낸 신청이고 상대는 받은 회원이며 철회할 수 있다`() {
        val request = pending()

        val detail = service.getDetail(requester, request.requireId())

        assertThat(detail.requestId).isEqualTo(request.requireId().value)
        assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(detail.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(detail.currentResponder).isFalse()
        assertThat(detail.availableActions).containsExactly(CoffeeChatRequestAction.WITHDRAW)
        assertThat(detail.counterpart.memberId).isEqualTo(2L)
        assertThat(detail.counterpart.name).isEqualTo("디퍼2")
        assertThat(detail.counterpart.part).isEqualTo(MemberPart.DESIGN)
        assertThat(detail.counterpart.businessCard).isEqualTo(fixture.deepers.businessCardQueryService.getBusinessCard(requester, receiver))
        assertThat(detail.currentRound.roundNo).isEqualTo(1)
        assertThat(detail.currentRound.firstProposedAt).isEqualTo(FIRST_PROPOSED_AT)
        assertThat(detail.currentRound.secondProposedAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(detail.currentRound.responseDueAt).isEqualTo(request.responseDueAt)
        assertThat(detail.story).isEqualTo(STORY)
        assertThat(detail.place.name).isEqualTo(PLACE_NAME)
        assertThat(detail.place.address).isEqualTo(PLACE_ADDRESS)
        assertThat(detail.place.naverMapUrl).isEqualTo(PLACE_MAP_URL)
        assertThat(detail.requestedAt).isEqualTo(request.requestedAt)
        assertThat(detail.confirmedStartAt).isNull()
        assertThat(detail.openChatUrl).isNull()
        assertThat(detail.reapplyAvailableAt).isNull()
    }

    @Test
    fun `받은 회원이 보면 받은 신청이고 지금 응답자이며 수락과 거절을 할 수 있다`() {
        val request = pending()

        val detail = service.getDetail(receiver, request.requireId())

        assertThat(detail.direction).isEqualTo(CoffeeChatRequestDirection.RECEIVED)
        assertThat(detail.currentResponder).isTrue()
        assertThat(detail.availableActions).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        assertThat(detail.counterpart.memberId).isEqualTo(1L)
        assertThat(detail.counterpart.part).isEqualTo(MemberPart.SERVER)
        assertThat(detail.story).isEqualTo(STORY)
        assertThat(detail.openChatUrl).isNull()
        assertThat(detail.reapplyAvailableAt).isNull()
    }

    @Test
    fun `상세 조회는 열람을 기록하지 않고 아무것도 잠그거나 바꾸지 않는다`() {
        val request = pending()

        repeat(3) { service.getDetail(receiver, request.requireId()) }

        assertThat(fixture.requests.get(request.requireId()).firstViewedAt).isNull()
        assertThat(fixture.notificationCalls).isEmpty()
        assertThat(fixture.events).containsOnly("findById:1")
    }

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 같은 404 다`() {
        val request = pending()

        assertThat(codeOf { service.getDetail(stranger, request.requireId()) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(codeOf { service.getDetail(receiver, CoffeeChatRequestId(999)) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        // 확정된 신청이어도 당사자가 아니면 볼 수 없다.
        val confirmed = existing(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(codeOf { service.getDetail(stranger, confirmed.requireId()) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    @Test
    fun `오픈채팅 링크는 확정된 신청에서만 두 당사자에게 내려간다`() {
        val confirmed = existing(CoffeeChatRequestStatus.CONFIRMED)
        listOf(requester, receiver).forEach { viewer ->
            val detail = service.getDetail(viewer, confirmed.requireId())
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
            assertThat(detail.openChatUrl).isEqualTo(OPEN_CHAT_URL)
            assertThat(detail.confirmedStartAt).isEqualTo(FIRST_PROPOSED_AT)
            assertThat(detail.availableActions).isEmpty()
            assertThat(detail.reapplyAvailableAt).isNull()
        }

        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = existing(status)
            listOf(requester, receiver).forEach { viewer ->
                val detail = service.getDetail(viewer, request.requireId())
                assertThat(detail.status).isEqualTo(status)
                assertThat(detail.openChatUrl).describedAs("$status $viewer").isNull()
                assertThat(detail.confirmedStartAt).isNull()
            }
        }
    }

    @Test
    fun `응답 기한이 지난 대기 신청은 만료로 보이고 링크와 행동이 없다`() {
        val dueAt = NOW.plusSeconds(600)
        val request = pending(responseDueAt = dueAt)

        fixture.clock.now = dueAt.minusNanos(1_000)
        assertThat(service.getDetail(receiver, request.requireId()).status).isEqualTo(CoffeeChatRequestStatus.PENDING)

        fixture.clock.now = dueAt
        listOf(requester, receiver).forEach { viewer ->
            val detail = service.getDetail(viewer, request.requireId())
            assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.EXPIRED)
            assertThat(detail.availableActions).isEmpty()
            assertThat(detail.openChatUrl).isNull()
        }
        // 조회가 저장된 상태를 바꾸지는 않는다.
        assertThat(fixture.requests.get(request.requireId()).status).isEqualTo(CoffeeChatRequestStatus.PENDING)
    }

    @Test
    fun `신청한 회원에게는 거절과 만료에서 재신청 가능 시각을 주고 받은 회원에게는 주지 않는다`() {
        val sevenDays = Duration.ofDays(7)
        val rejectedAt = NOW.minusSeconds(3600)
        val rejected = existing(CoffeeChatRequestStatus.REJECTED, statusChangedAt = rejectedAt)
        val dueAt = NOW.minusSeconds(10)
        val expiredByBatch = existing(CoffeeChatRequestStatus.EXPIRED, statusChangedAt = NOW, responseDueAt = dueAt)
        val overdue = pending(responseDueAt = dueAt)

        // 거절은 거절 시각부터, 만료는 배치가 돈 시각이 아니라 응답 기한부터 7일이다.
        assertThat(service.getDetail(requester, rejected.requireId()).reapplyAvailableAt).isEqualTo(rejectedAt.plus(sevenDays))
        assertThat(service.getDetail(requester, expiredByBatch.requireId()).reapplyAvailableAt).isEqualTo(dueAt.plus(sevenDays))
        assertThat(service.getDetail(requester, overdue.requireId()).reapplyAvailableAt).isEqualTo(dueAt.plus(sevenDays))
        listOf(rejected, expiredByBatch, overdue).forEach {
            assertThat(service.getDetail(receiver, it.requireId()).reapplyAvailableAt).isNull()
        }
        // 신청 이력 판정이 내는 값과 같다.
        assertThat(fixture.deepers.queryService.getDeeperCard(requester, receiver).requestEligibility.reapplyAvailableAt)
            .isEqualTo(dueAt.plus(sevenDays))
    }

    @Test
    fun `재신청 가능 시각은 이미 지났어도 그대로 내려가고 대기 확정 철회에는 없다`() {
        val rejectedAt = NOW.minus(Duration.ofDays(30))
        val rejected = existing(CoffeeChatRequestStatus.REJECTED, statusChangedAt = rejectedAt)

        assertThat(service.getDetail(requester, rejected.requireId()).reapplyAvailableAt)
            .isEqualTo(rejectedAt.plus(Duration.ofDays(7)))
        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.CONFIRMED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            assertThat(service.getDetail(requester, existing(status).requireId()).reapplyAvailableAt)
                .describedAs(status.name)
                .isNull()
        }
    }

    @Test
    fun `두 후보가 모두 지난 대기 신청은 대기로 보이고 수락만 빠진다`() {
        val request = pending(responseDueAt = SECOND_PROPOSED_AT.plusSeconds(3600))

        fixture.clock.now = FIRST_PROPOSED_AT
        assertThat(service.getDetail(receiver, request.requireId()).availableActions)
            .containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)

        fixture.clock.now = SECOND_PROPOSED_AT
        val detail = service.getDetail(receiver, request.requireId())
        assertThat(detail.status).isEqualTo(CoffeeChatRequestStatus.PENDING)
        assertThat(detail.availableActions).containsExactly(CoffeeChatRequestAction.REJECT)
        // 신청한 지 48시간이 넘었으므로 신청자는 콕 찌르기도 할 수 있다.
        assertThat(service.getDetail(requester, request.requireId()).availableActions)
            .containsExactly(CoffeeChatRequestAction.WITHDRAW, CoffeeChatRequestAction.NUDGE)
    }

    @Test
    fun `상대가 명함을 등록하지 않았으면 명함 없이 이름과 파트만 내려간다`() {
        val noCard = fixture.deeper(4, card = false)
        val request = fixture.existingRequest(requesterId = requester.value, receiverId = noCard.value)

        val detail = service.getDetail(requester, request.requireId())

        assertThat(detail.counterpart.memberId).isEqualTo(4L)
        assertThat(detail.counterpart.name).isEqualTo("디퍼4")
        assertThat(detail.counterpart.businessCard).isNull()
    }

    @Test
    fun `상대가 지금은 현재 기수 활동 회원이 아니어도 신청은 보이고 명함만 빠진다`() {
        val request = pending()
        fixture.deepers.loseEligibility(receiver)

        val detail = service.getDetail(requester, request.requireId())

        assertThat(detail.counterpart.memberId).isEqualTo(2L)
        assertThat(detail.counterpart.name).isEqualTo("디퍼2")
        assertThat(detail.counterpart.part).isEqualTo(MemberPart.DESIGN)
        assertThat(detail.counterpart.businessCard).isNull()
        assertThat(detail.story).isEqualTo(STORY)
    }

    @Test
    fun `조회하는 회원이 현재 기수 활동 회원이 아니어도 자기 신청은 보이고 상대의 명함만 빠진다`() {
        val request = pending()
        fixture.deepers.loseEligibility(requester)

        val detail = service.getDetail(requester, request.requireId())

        assertThat(detail.direction).isEqualTo(CoffeeChatRequestDirection.SENT)
        assertThat(detail.counterpart.name).isEqualTo("디퍼2")
        assertThat(detail.counterpart.businessCard).isNull()
    }

    @Test
    fun `상대가 명함을 비공개로 바꿔도 신청은 그대로 보이고 응답할 수 있으며 명함만 빠진다`() {
        val request = pending()
        fixture.deepers.hideCard(requester)

        val received = service.getDetail(receiver, request.requireId())
        assertThat(received.counterpart.name).isEqualTo("디퍼1")
        assertThat(received.counterpart.businessCard).isNull()
        assertThat(received.availableActions).containsExactly(CoffeeChatRequestAction.ACCEPT, CoffeeChatRequestAction.REJECT)
        // 비공개로 바꾼 본인이 보는 상대의 명함은 그대로다.
        assertThat(service.getDetail(requester, request.requireId()).counterpart.businessCard?.memberId).isEqualTo(2L)

        fixture.responseService.accept(receiver, request.requireId(), CoffeeChatRequestAcceptRequest(MONDAY_20))
        assertThat(service.getDetail(receiver, request.requireId()).status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
    }

    @Test
    fun `활성 기수가 없어도 신청은 보이고 명함만 빠진다`() {
        val request = pending()
        fixture.deepers.deactivateAllCohorts()

        val detail = service.getDetail(requester, request.requireId())

        assertThat(detail.counterpart.memberId).isEqualTo(2L)
        assertThat(detail.counterpart.businessCard).isNull()
    }

    @Test
    fun `수락 거절 철회 뒤의 상세는 바뀐 상태와 행동을 보여 준다`() {
        val accepted = pending()
        fixture.responseService.accept(
            receiver,
            accepted.requireId(),
            CoffeeChatRequestAcceptRequest(MONDAY_20),
        )
        val withdrawn = fixture.existingRequest(requesterId = requester.value, receiverId = stranger.value)
        fixture.responseService.withdraw(requester, withdrawn.requireId())

        val confirmedDetail = service.getDetail(requester, accepted.requireId())
        assertThat(confirmedDetail.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(confirmedDetail.confirmedStartAt).isEqualTo(SECOND_PROPOSED_AT)
        assertThat(confirmedDetail.openChatUrl).isEqualTo(OPEN_CHAT_URL)
        assertThat(confirmedDetail.availableActions).isEmpty()
        // 끝난 신청에서도 마지막 회차의 응답자는 그대로다. 지금 할 수 있는 일은 행동 목록으로 본다.
        assertThat(service.getDetail(receiver, accepted.requireId()).currentResponder).isTrue()
        val withdrawnDetail = service.getDetail(stranger, withdrawn.requireId())
        assertThat(withdrawnDetail.status).isEqualTo(CoffeeChatRequestStatus.WITHDRAWN)
        assertThat(withdrawnDetail.availableActions).isEmpty()
        assertThat(withdrawnDetail.openChatUrl).isNull()
    }

    private fun pending(responseDueAt: Instant = NOW.minusSeconds(60).plus(CoffeeChatRequest.RESPONSE_PERIOD)): CoffeeChatRequest = fixture.existingRequest(requesterId = requester.value, receiverId = receiver.value, responseDueAt = responseDueAt)

    private fun existing(
        status: CoffeeChatRequestStatus,
        statusChangedAt: Instant = NOW.minusSeconds(60),
        responseDueAt: Instant = NOW.minusSeconds(60).plus(CoffeeChatRequest.RESPONSE_PERIOD),
    ): CoffeeChatRequest =
        fixture.existingRequest(
            requesterId = requester.value,
            receiverId = receiver.value,
            status = status,
            statusChangedAt = statusChangedAt,
            responseDueAt = responseDueAt,
        )

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
