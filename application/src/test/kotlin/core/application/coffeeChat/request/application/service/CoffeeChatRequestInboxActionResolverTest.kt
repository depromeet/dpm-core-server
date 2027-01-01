package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.notification.inbox.application.service.InboxNotificationQueryService
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.support.CoffeeChatRequestTestFixture
import core.application.support.CoffeeChatRequestTestFixture.Companion.MONDAY_19
import core.application.support.CoffeeChatRequestTestFixture.Companion.NOW
import core.application.support.CoffeeChatRequestTestFixture.Companion.body
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CoffeeChatRequestInboxActionResolverTest {
    private val fixture = CoffeeChatRequestTestFixture()
    private val resolver = fixture.actionResolver
    private val requester = fixture.deeper(1)
    private val receiver = fixture.deeper(2)
    private val stranger = fixture.deeper(3)

    @Test
    fun `커피챗 영역을 맡는다`() {
        assertThat(resolver.area).isEqualTo(InboxNotificationArea.COFFEE_CHAT)
    }

    @Test
    fun `알림함 주인 기준으로 신청의 지금 상태와 할 수 있는 행동을 돌려준다`() {
        val request = fixture.existingRequest(1, 2)
        val target = target(request.requireId().value)

        assertThat(resolver.resolve(receiver, setOf(target)))
            .containsExactlyEntriesOf(mapOf(target to InboxNotificationTargetState(listOf("ACCEPT", "REJECT"), "PENDING")))
        assertThat(resolver.resolve(requester, setOf(target)))
            .containsExactlyEntriesOf(mapOf(target to InboxNotificationTargetState(listOf("WITHDRAW"), "PENDING")))
    }

    @Test
    fun `한 페이지의 신청을 한 번의 조회로 읽는다`() {
        val pending = fixture.existingRequest(1, 2)
        val confirmed = fixture.existingRequest(3, 2, status = CoffeeChatRequestStatus.CONFIRMED)
        val rejected = fixture.existingRequest(2, 3, status = CoffeeChatRequestStatus.REJECTED)
        val withdrawn = fixture.existingRequest(1, 2, status = CoffeeChatRequestStatus.WITHDRAWN)
        val overdue = fixture.existingRequest(1, 2, responseDueAt = NOW)
        val targets = listOf(pending, confirmed, rejected, withdrawn, overdue).map { target(it.requireId().value) }.toSet()

        val states = resolver.resolve(receiver, targets)

        assertThat(fixture.requests.bulkQueries).hasSize(1)
        assertThat(fixture.requests.bulkQueries.single()).containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L)
        assertThat(fixture.events).noneMatch { it.startsWith("findById:") }
        assertThat(states.mapKeys { it.key.id }.mapValues { it.value.status })
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(1L to "PENDING", 2L to "CONFIRMED", 3L to "REJECTED", 4L to "WITHDRAWN", 5L to "EXPIRED"),
            )
        assertThat(states.getValue(target(1)).availableActions).containsExactly("ACCEPT", "REJECT")
        (2L..5L).forEach { assertThat(states.getValue(target(it)).availableActions).isEmpty() }
    }

    @Test
    fun `삭제된 신청과 당사자가 아닌 신청과 다른 종류의 원본은 결과에서 뺀다`() {
        val mine = fixture.existingRequest(1, 2)
        val deleted = fixture.existingRequest(1, 2)
        fixture.requests.delete(deleted.requireId())
        val others = fixture.existingRequest(1, 3)
        val otherType = InboxNotificationTarget(type = "COFFEE_CHAT_REVIEW", id = mine.requireId().value)

        val states =
            resolver.resolve(
                receiver,
                setOf(target(mine.requireId().value), target(deleted.requireId().value), target(others.requireId().value), otherType),
            )

        assertThat(states.keys).containsExactly(target(mine.requireId().value))
        // 다른 종류의 원본 ID 는 신청 조회에 섞지 않는다.
        assertThat(fixture.requests.bulkQueries.single()).containsExactlyInAnyOrder(1L, 2L, 3L)
    }

    @Test
    fun `신청을 가리키는 원본이 없으면 조회하지 않는다`() {
        assertThat(resolver.resolve(receiver, emptySet())).isEmpty()
        assertThat(resolver.resolve(receiver, setOf(InboxNotificationTarget(type = "COFFEE_CHAT_REVIEW", id = 1)))).isEmpty()

        assertThat(fixture.requests.bulkQueries).isEmpty()
    }

    @Test
    fun `알림함 목록에 신청의 지금 상태와 행동이 붙고 처리된 뒤에는 행동이 사라진다`() {
        val inboxQuery = InboxNotificationQueryService(fixture.inbox, listOf(resolver), fixture.clock)
        val page = { memberId: MemberId ->
            inboxQuery.getNotifications(memberId, InboxNotificationArea.COFFEE_CHAT, InboxNotificationFilter.ALL, null, 20).notifications
        }
        val created = fixture.commandService.create(requester, body()).response

        val received = page(receiver).single()
        assertThat(received.type).isEqualTo("REQUEST_RECEIVED")
        assertThat(received.targetStatus).isEqualTo("PENDING")
        assertThat(received.availableActions).containsExactly("ACCEPT", "REJECT")
        assertThat(page(requester).single().availableActions).containsExactly("WITHDRAW")

        fixture.clock.now = NOW.plusSeconds(60)
        fixture.responseService.accept(receiver, CoffeeChatRequestId(created.requestId), CoffeeChatRequestAcceptRequest(MONDAY_19))

        // 같은 신청을 가리키는 알림 두 건(도착, 확정)이 모두 지금 상태를 보여 준다. 조회는 페이지마다 한 번이다.
        fixture.requests.bulkQueries.clear()
        val afterAccept = page(receiver)
        assertThat(afterAccept.map { it.type }).containsExactly("REQUEST_CONFIRMED", "REQUEST_RECEIVED")
        assertThat(afterAccept).allSatisfy {
            assertThat(it.targetStatus).isEqualTo("CONFIRMED")
            assertThat(it.availableActions).isEmpty()
        }
        assertThat(fixture.requests.bulkQueries).hasSize(1)
        // 당사자가 아닌 회원의 알림함에는 아무것도 없다.
        assertThat(page(stranger)).isEmpty()
    }

    @Test
    fun `신청이 삭제된 알림은 행동과 상태 없이 내려간다`() {
        val inboxQuery = InboxNotificationQueryService(fixture.inbox, listOf(resolver), fixture.clock)
        val created = fixture.commandService.create(requester, body()).response
        fixture.requests.delete(CoffeeChatRequestId(created.requestId))

        val notification =
            inboxQuery
                .getNotifications(receiver, InboxNotificationArea.COFFEE_CHAT, InboxNotificationFilter.ALL, null, 20)
                .notifications
                .single()

        assertThat(notification.availableActions).isEmpty()
        assertThat(notification.targetStatus).isNull()
    }

    private fun target(requestId: Long) = InboxNotificationTarget(type = "COFFEE_CHAT_REQUEST", id = requestId)
}
