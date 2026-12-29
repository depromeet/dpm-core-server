package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InboxNotificationNotFoundException
import core.application.notification.application.exception.InvalidInboxNotificationQueryException
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.inbox.presentation.response.InboxNotificationResponse
import core.application.support.FakeInboxNotificationActionResolver
import core.application.support.FakeInboxNotificationPersistencePort
import core.application.support.InboxNotificationFixtures.draft
import core.application.support.MutableClock
import core.application.support.TestInboxNotificationType
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.vo.InboxNotificationId
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class InboxNotificationQueryServiceTest {
    private val now = Instant.parse("2026-12-29T03:00:00Z")
    private val clock = MutableClock(now)
    private val port = FakeInboxNotificationPersistencePort()
    private val me = MemberId(1)
    private val other = MemberId(2)

    private fun service(vararg resolvers: InboxNotificationActionResolver) = InboxNotificationQueryService(port, resolvers.toList(), clock)

    private fun record(
        recipient: MemberId,
        dedupKey: String,
        occurredAt: Instant = now,
        type: TestInboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
        category: InboxNotificationCategory = InboxNotificationCategory.RECEIVED,
        targetId: Long = 1L,
    ) = port.insertIfAbsent(
        listOf(recipient),
        draft(type = type, category = category, targetId = targetId, occurredAt = occurredAt, dedupKey = dedupKey),
        now,
    )

    private fun list(
        service: InboxNotificationQueryService = service(),
        member: MemberId = me,
        area: InboxNotificationArea = InboxNotificationArea.COFFEE_CHAT,
        filter: InboxNotificationFilter = InboxNotificationFilter.ALL,
        cursor: String? = null,
        size: Int = 20,
    ) = service.getNotifications(member, area, filter, cursor, size)

    @Test
    fun `탭과 필터에 맞는 본인 알림만 내려준다`() {
        record(me, "received", type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED, category = InboxNotificationCategory.RECEIVED)
        record(me, "sent", type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_SENT, category = InboxNotificationCategory.SENT)
        record(me, "reminder", type = TestInboxNotificationType.COFFEE_CHAT_REMINDER, category = InboxNotificationCategory.REMINDER)
        record(me, "gathering", type = TestInboxNotificationType.GATHERING_INVITED, category = InboxNotificationCategory.RECEIVED)
        record(other, "received", type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED)

        assertThat(list().notifications.map { it.type }).containsExactlyInAnyOrder(
            "COFFEE_CHAT_REQUEST_RECEIVED",
            "COFFEE_CHAT_REQUEST_SENT",
            "COFFEE_CHAT_REMINDER",
        )
        assertThat(list(filter = InboxNotificationFilter.RECEIVED).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REQUEST_RECEIVED")
        assertThat(list(filter = InboxNotificationFilter.SENT).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REQUEST_SENT")
        assertThat(list(filter = InboxNotificationFilter.REMINDER).notifications.map { it.type }).containsExactly("COFFEE_CHAT_REMINDER")
        assertThat(list(area = InboxNotificationArea.GATHERING).notifications.map { it.type }).containsExactly("GATHERING_INVITED")
        assertThat(list(area = InboxNotificationArea.GATHERING, filter = InboxNotificationFilter.SENT).notifications).isEmpty()
        assertThat(list(member = other).notifications).hasSize(1)
        assertThat(list(member = MemberId(3)).notifications).isEmpty()
    }

    @Test
    fun `발생 시각 최신순으로 정렬하고 같은 시각이면 ID 가 큰 알림이 먼저 온다`() {
        record(me, "old", occurredAt = now.minusSeconds(60))
        record(me, "same-1", occurredAt = now)
        record(me, "same-2", occurredAt = now)
        record(me, "middle", occurredAt = now.minusSeconds(30))

        val ids = list().notifications.map { it.notificationId }

        assertThat(ids).containsExactly(3L, 2L, 4L, 1L)
    }

    @Test
    fun `커서로 끝까지 넘기면 같은 시각이 섞여 있어도 중복과 누락 없이 모두 읽는다`() {
        (1..7).forEach { index ->
            // 2~3건씩 같은 발생 시각을 갖게 해 페이지 경계가 같은 시각 한가운데에 걸리도록 한다.
            record(me, "k$index", occurredAt = now.minusSeconds((index / 3).toLong()))
        }
        val service = service()

        val pages = mutableListOf<List<InboxNotificationResponse>>()
        var cursor: String? = null
        do {
            val page = list(service = service, cursor = cursor, size = 2)
            pages += page.notifications
            assertThat(page.hasNext).isEqualTo(page.nextCursor != null)
            cursor = page.nextCursor
        } while (cursor != null)

        val all = pages.flatten().map { it.notificationId }
        assertThat(pages.map { it.size }).containsExactly(2, 2, 2, 1)
        assertThat(all).doesNotHaveDuplicates().hasSize(7)
        assertThat(all).isEqualTo(list(service = service, size = 50).notifications.map { it.notificationId })
    }

    @Test
    fun `마지막 페이지가 딱 맞게 끝나면 다음 커서를 주지 않는다`() {
        record(me, "a")
        record(me, "b")

        val page = list(size = 2)

        assertThat(page.notifications).hasSize(2)
        assertThat(page.hasNext).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `첫 페이지를 읽은 뒤 새 알림이 생겨도 다음 페이지가 밀리거나 겹치지 않는다`() {
        (1..4).forEach { index -> record(me, "k$index", occurredAt = now.minusSeconds(index.toLong())) }
        val service = service()
        val first = list(service = service, size = 2)

        record(me, "new", occurredAt = now.plusSeconds(1))
        val second = list(service = service, cursor = first.nextCursor, size = 2)

        assertThat(first.notifications.map { it.notificationId }).containsExactly(1L, 2L)
        assertThat(second.notifications.map { it.notificationId }).containsExactly(3L, 4L)
    }

    @Test
    fun `발생한 지 30일이 지난 알림은 목록과 미읽음에서 같은 순간에 함께 빠진다`() {
        val occurredAt = Instant.parse("2026-11-29T03:00:00Z")
        record(me, "boundary", occurredAt = occurredAt)
        val service = service()

        clock.now = occurredAt.plus(InboxNotification.RETENTION)
        assertThat(list(service = service).notifications).hasSize(1)
        assertThat(service.getUnreadStatus(me).hasUnread).isTrue()

        clock.now = occurredAt.plus(InboxNotification.RETENTION).plus(Duration.ofNanos(1_000))
        assertThat(list(service = service).notifications).isEmpty()
        assertThat(service.getUnreadStatus(me).hasUnread).isFalse()
        assertThat(service.getUnreadStatus(me).areas.map { it.hasUnread }).containsOnly(false)
    }

    @Test
    fun `보관 경계에서 마이크로초보다 작은 차이는 목록과 미읽음과 읽음 처리가 똑같이 버린다`() {
        val occurredAt = Instant.parse("2026-11-29T03:00:00.000001Z")
        val boundary = occurredAt.plus(InboxNotification.RETENTION)
        val service = service()
        val reads = InboxNotificationReadService(port, clock)

        // 경계에서 500ns, 800ns 지난 시각은 세 경로 모두 경계 시각으로 본다.
        listOf(500L, 800L).forEach { nanos ->
            port.clear()
            record(me, "boundary", occurredAt = occurredAt)
            clock.now = boundary.plusNanos(nanos)

            assertThat(list(service = service).notifications).`as`("list +${nanos}ns").hasSize(1)
            assertThat(service.getUnreadStatus(me).hasUnread).`as`("unread +${nanos}ns").isTrue()
            reads.markAsRead(me, port.all().single().id)
            assertThat(port.all().single().readAt).`as`("read +${nanos}ns").isEqualTo(boundary)
        }

        // 1마이크로초가 지나면 세 경로 모두 보관 기간 밖으로 본다.
        port.clear()
        record(me, "boundary", occurredAt = occurredAt)
        clock.now = boundary.plusNanos(1_000)
        assertThat(list(service = service).notifications).isEmpty()
        assertThat(service.getUnreadStatus(me).hasUnread).isFalse()
        assertThatThrownBy { reads.markAsRead(me, port.all().single().id) }
            .isInstanceOf(InboxNotificationNotFoundException::class.java)
    }

    @Test
    fun `미읽음 여부는 전체와 탭별로 알려주고 읽은 알림과 타인 알림은 세지 않는다`() {
        val service = service()
        assertThat(service.getUnreadStatus(me).hasUnread).isFalse()

        record(me, "coffee", type = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED)
        record(other, "gathering", type = TestInboxNotificationType.GATHERING_INVITED)

        val unread = service.getUnreadStatus(me)
        assertThat(unread.hasUnread).isTrue()
        assertThat(unread.areas.associate { it.area to it.hasUnread }).containsExactlyInAnyOrderEntriesOf(
            mapOf(InboxNotificationArea.COFFEE_CHAT to true, InboxNotificationArea.GATHERING to false),
        )

        port.markAsRead(InboxNotificationId(1), me, now.minus(InboxNotification.RETENTION), now)
        assertThat(service.getUnreadStatus(me).hasUnread).isFalse()
        assertThat(service.getUnreadStatus(other).areas.first { it.area == InboxNotificationArea.GATHERING }.hasUnread).isTrue()
    }

    @Test
    fun `가능한 행동은 페이지에 나온 원본을 모아 영역 조회 포트에 한 번만 묻는다`() {
        val request31 = InboxNotificationTarget("COFFEE_CHAT_REQUEST", 31)
        val request32 = InboxNotificationTarget("COFFEE_CHAT_REQUEST", 32)
        val coffeeChat =
            FakeInboxNotificationActionResolver(
                area = InboxNotificationArea.COFFEE_CHAT,
                states =
                    mapOf(
                        request31 to InboxNotificationTargetState(availableActions = listOf("ACCEPT", "REJECT")),
                        request32 to InboxNotificationTargetState(availableActions = emptyList(), status = "ACCEPTED"),
                    ),
            )
        val gathering = FakeInboxNotificationActionResolver(area = InboxNotificationArea.GATHERING)
        val service = service(coffeeChat, gathering)
        record(me, "31-received", targetId = 31, occurredAt = now.minusSeconds(1))
        record(me, "31-reminder", targetId = 31, occurredAt = now.minusSeconds(2), category = InboxNotificationCategory.REMINDER)
        record(me, "32-received", targetId = 32, occurredAt = now.minusSeconds(3))
        record(me, "33-received", targetId = 33, occurredAt = now.minusSeconds(4))
        record(me, "34-next-page", targetId = 34, occurredAt = now.minusSeconds(5))

        val page = list(service = service, size = 4)

        assertThat(coffeeChat.calls).hasSize(1)
        assertThat(coffeeChat.calls.single().first).isEqualTo(me)
        assertThat(coffeeChat.calls.single().second).containsExactlyInAnyOrder(
            request31,
            request32,
            InboxNotificationTarget("COFFEE_CHAT_REQUEST", 33),
        )
        assertThat(gathering.calls).isEmpty()
        assertThat(page.notifications.map { it.availableActions }).containsExactly(
            listOf("ACCEPT", "REJECT"),
            listOf("ACCEPT", "REJECT"),
            emptyList(),
            emptyList(),
        )
        assertThat(page.notifications.map { it.targetStatus }).containsExactly(null, null, "ACCEPTED", null)
    }

    @Test
    fun `조회 포트가 없는 영역과 빈 페이지는 행동 없이 내려주고 조회 포트를 부르지 않는다`() {
        val coffeeChat = FakeInboxNotificationActionResolver(area = InboxNotificationArea.COFFEE_CHAT)
        val service = service(coffeeChat)
        record(me, "gathering", type = TestInboxNotificationType.GATHERING_INVITED)

        val gatheringPage = list(service = service, area = InboxNotificationArea.GATHERING)
        val emptyCoffeeChatPage = list(service = service, area = InboxNotificationArea.COFFEE_CHAT)

        assertThat(gatheringPage.notifications.single().availableActions).isEmpty()
        assertThat(gatheringPage.notifications.single().targetStatus).isNull()
        assertThat(emptyCoffeeChatPage.notifications).isEmpty()
        assertThat(coffeeChat.calls).isEmpty()
    }

    @Test
    fun `같은 영역에 조회 포트를 두 개 등록할 수 없다`() {
        assertThatThrownBy {
            service(
                FakeInboxNotificationActionResolver(InboxNotificationArea.COFFEE_CHAT),
                FakeInboxNotificationActionResolver(InboxNotificationArea.COFFEE_CHAT),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `페이지 크기가 범위를 벗어나거나 커서를 해석할 수 없으면 조회 조건 오류다`() {
        listOf(0, -1, InboxNotificationQueryService.MAX_PAGE_SIZE + 1).forEach { size ->
            assertThatThrownBy { list(size = size) }.isInstanceOf(InvalidInboxNotificationQueryException::class.java)
        }
        assertThatThrownBy { list(cursor = "not-a-cursor") }.isInstanceOf(InvalidInboxNotificationQueryException::class.java)
        assertThat(list(size = InboxNotificationQueryService.MAX_PAGE_SIZE).notifications).isEmpty()
    }
}
