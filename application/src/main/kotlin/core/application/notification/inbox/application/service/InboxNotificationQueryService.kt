package core.application.notification.inbox.application.service

import core.application.notification.application.exception.InvalidInboxNotificationQueryException
import core.application.notification.inbox.presentation.request.InboxNotificationFilter
import core.application.notification.inbox.presentation.response.InboxNotificationResponse
import core.application.notification.inbox.presentation.response.InboxNotificationUnreadResponse
import core.application.notification.inbox.presentation.response.InboxNotificationsResponse
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotification
import core.domain.notification.inbox.enums.InboxNotificationArea
import core.domain.notification.inbox.port.outbound.InboxNotificationActionResolver
import core.domain.notification.inbox.port.outbound.InboxNotificationPersistencePort
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.inbox.vo.InboxNotificationTargetState
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
@Transactional(readOnly = true)
class InboxNotificationQueryService(
    private val inboxNotificationPersistencePort: InboxNotificationPersistencePort,
    resolvers: List<InboxNotificationActionResolver>,
    private val clock: Clock,
) {
    private val actionResolvers: Map<InboxNotificationArea, InboxNotificationActionResolver> =
        resolvers.associateBy { it.area }.also { byArea ->
            require(byArea.size == resolvers.size) { "영역마다 InboxNotificationActionResolver 는 하나만 등록할 수 있습니다" }
        }

    /**
     * 본인 알림을 발생 시각 최신순(같은 시각이면 ID 큰 순)으로 한 페이지 읽는다.
     * 보관 기간(30일)이 지난 알림은 빠진다. 가능한 행동은 페이지에 나온 원본을 모아 영역별 조회 포트에 한 번만 묻는다.
     */
    fun getNotifications(
        memberId: MemberId,
        area: InboxNotificationArea,
        filter: InboxNotificationFilter,
        cursor: String?,
        size: Int,
    ): InboxNotificationsResponse {
        if (size !in 1..MAX_PAGE_SIZE) throw InvalidInboxNotificationQueryException()
        val decodedCursor = cursor?.let(InboxNotificationCursorCodec::decode)
        val fetched =
            inboxNotificationPersistencePort.findPage(
                recipientId = memberId,
                area = area,
                category = filter.category,
                visibleFrom = InboxNotification.visibleFrom(clock.instant()),
                cursor = decodedCursor,
                limit = size + 1,
            )
        val page = fetched.take(size)
        val hasNext = fetched.size > size
        val targetStates = resolveTargetStates(memberId, area, page)
        return InboxNotificationsResponse(
            notifications =
                page.map { notification ->
                    InboxNotificationResponse.of(
                        notification = notification,
                        targetState = targetStates[notification.target] ?: InboxNotificationTargetState.NONE,
                    )
                },
            hasNext = hasNext,
            nextCursor = if (hasNext) InboxNotificationCursorCodec.encode(page.last().cursor()) else null,
        )
    }

    /** 읽지 않은 알림이 있는지 영역별로 알려준다. 보관 기간 기준은 목록과 같다. */
    fun getUnreadStatus(memberId: MemberId): InboxNotificationUnreadResponse =
        InboxNotificationUnreadResponse.of(
            inboxNotificationPersistencePort.findUnreadAreas(
                recipientId = memberId,
                visibleFrom = InboxNotification.visibleFrom(clock.instant()),
            ),
        )

    private fun resolveTargetStates(
        memberId: MemberId,
        area: InboxNotificationArea,
        page: List<InboxNotification>,
    ): Map<InboxNotificationTarget, InboxNotificationTargetState> {
        if (page.isEmpty()) return emptyMap()
        val resolver = actionResolvers[area] ?: return emptyMap()
        return resolver.resolve(memberId, page.mapTo(linkedSetOf()) { it.target })
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 50
    }
}
