package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.presentation.request.CoffeeChatMyRequestDirectionFilter
import core.application.coffeeChat.request.presentation.response.CoffeeChatPastAppointmentResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPastAppointmentsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestCountsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatPendingRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUnmatchedRequestResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUnmatchedRequestsResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUpcomingAppointmentResponse
import core.application.coffeeChat.request.presentation.response.CoffeeChatUpcomingAppointmentsResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.CoffeeChatMyRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatCounterpart
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMyRequestKey
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.service.CoffeeChatAppointmentPhaseRule
import core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy
import core.domain.coffeeChat.request.service.CoffeeChatUnmatchedRequestRule
import core.domain.coffeeChat.request.vo.CoffeeChatHistoryMonth
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 내 커피챗 목록 조회: 예정된 약속, 신청함(응답을 기다리는 신청), 히스토리(지난 약속과 성사되지 않은 신청).
 *
 * - 로그인한 회원이 신청자이거나 받은 회원인 신청만 나온다. 다른 회원끼리의 신청은 건수에도 목록에도 들어가지 않는다.
 *   조회하는 회원이 현재 기수 활동 회원인지는 따로 보지 않고(신청 상세와 같다), 기수로도 거르지 않는다.
 * - 한 신청은 한 시점에 네 목록 중 하나에만 있다. 응답 기한이 지나면 신청함에서 성사되지 않은 신청으로,
 *   약속 시작 시각이 지나면 예정된 약속에서 지난 약속으로 넘어간다. 경계는 도메인 규칙
 *   ([CoffeeChatRequest.statusAt], [CoffeeChatAppointmentPhaseRule], [CoffeeChatUnmatchedRequestRule])이 정한다.
 * - 읽기만 한다. 신청함에 나왔다고 받은 회원의 최초 열람이 기록되지 않는다.
 * - 목록의 각 항목은 신청 ID 를 준다. 내용 전체는 신청 상세([CoffeeChatRequestQueryService.getDetail])에서 본다.
 * - 방향·지금 응답자·상태·오픈채팅 링크 노출은 도메인([CoffeeChatRequest])의 판정을 그대로 쓴다.
 *   오픈채팅 링크는 예정된 약속에서만 나간다. 거절 사유는 읽지 않는다.
 * - 신청함의 가능한 행동은 신청 상세·알림함과 같은 [CoffeeChatRequestActionResolver] 로 정한다(상태로 정해지는 행동에
 *   콕 찌르기를 더한 목록). 콕 찌르기를 정하는 찌른 기록은 페이지마다 한 번의 조회로 읽는다.
 * - 상대의 이름·파트는 회원 행의 지금 값을 페이지마다 한 번의 조회로 읽는다. 상대가 탈퇴했거나 현재 기수 활동 회원이
 *   아니어도 항목은 남는다. 회원을 영구 삭제하면 그 회원의 신청이 먼저 지워지므로 상대 없는 항목은 생기지 않는다.
 *
 * 한 요청은 건수 → 페이지의 신청 ID → 신청 내용 → 상대 표시 정보(신청함은 이어서 찌른 기록)를 차례로 읽는다. 이 조회들이 같은 스냅샷을 보도록
 * 읽기 전용 트랜잭션의 격리 수준을 REPEATABLE READ 로 명시한다. 그래야 한 응답의 건수와 목록이 같은 스냅샷에서 나오고,
 * 목록에 고른 신청이 내용을 읽는 사이에 다른 상태로 바뀌어 보이지 않는다. DB 나 연결 풀의 기본 격리 수준에 기대지 않으므로
 * 기본값이 바뀌어도 유지된다. 판정 시각도 요청마다 한 번만 읽어 모든 조회에 같은 값을 넘긴다.
 * 페이지를 넘기는 사이에 신청의 상태가 바뀌면 다음 페이지는 바뀐 상태로 읽는다. 고정된 스냅샷은 만들지 않는다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class CoffeeChatMyRequestQueryService(
    private val coffeeChatMyRequestPersistencePort: CoffeeChatMyRequestPersistencePort,
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatRequestActionResolver: CoffeeChatRequestActionResolver,
    private val clock: Clock,
) {
    /**
     * 예정된 약속. 약속 시작 시각이 이른 순(같은 시각이면 신청 ID 가 작은 순)이다. 다른 세 목록과 달리 오름차순이라
     * 다음 페이지는 더 늦게 시작하는 약속이다. 확정된 약속 수에는 상한이 없어 다른 목록과 같은 방식으로 페이지를 나눈다.
     * 건수는 페이지와 무관한 예정된 약속 전체의 수다.
     */
    fun getUpcomingAppointments(
        memberId: MemberId,
        cursor: String?,
        size: Int,
    ): CoffeeChatUpcomingAppointmentsResponse {
        val position = position(cursor, size)
        val startAfter = CoffeeChatAppointmentPhaseRule.pastUntil(clock.instant())
        val totalCount = coffeeChatMyRequestPersistencePort.countUpcomingAppointments(memberId, startAfter)
        val page =
            page(memberId, size) { limit ->
                coffeeChatMyRequestPersistencePort.findUpcomingAppointments(
                    memberId = memberId,
                    startAfter = startAfter,
                    cursor = position,
                    limit = limit,
                )
            }
        return CoffeeChatUpcomingAppointmentsResponse(
            totalCount = totalCount,
            appointments =
                page.items.map {
                    CoffeeChatUpcomingAppointmentResponse.of(
                        it.request,
                        memberId,
                        it.counterpart,
                    )
                },
            hasNext = page.hasNext,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * 신청함: 응답을 기다리는 신청. 신청 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)이다.
     * 건수는 고른 필터와 무관하게 전체·받음·보냄을 모두 준다.
     * 가능한 행동은 목록을 고른 것과 같은 판정 시각으로 페이지의 신청을 한꺼번에 판정한다.
     */
    fun getPendingRequests(
        memberId: MemberId,
        filter: CoffeeChatMyRequestDirectionFilter,
        cursor: String?,
        size: Int,
    ): CoffeeChatPendingRequestsResponse {
        val position = position(cursor, size)
        val now = clock.instant()
        val counts = coffeeChatMyRequestPersistencePort.countPendingRequests(memberId, now)
        val page =
            page(memberId, size) { limit ->
                coffeeChatMyRequestPersistencePort.findPendingRequests(
                    memberId = memberId,
                    direction = filter.direction,
                    now = now,
                    cursor = position,
                    limit = limit,
                )
            }
        val actions = coffeeChatRequestActionResolver.resolveAll(page.items.map { it.request }, memberId, now)
        return CoffeeChatPendingRequestsResponse(
            counts = CoffeeChatPendingRequestCountsResponse.from(counts),
            requests =
                page.items.map {
                    CoffeeChatPendingRequestResponse.of(
                        request = it.request,
                        viewerId = memberId,
                        counterpart = it.counterpart,
                        availableActions = actions.getValue(it.request.requireId()),
                    )
                },
            hasNext = page.hasNext,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * 히스토리의 만남 기록: 약속 시작 시각이 지난 확정 약속. 시작 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)이다.
     *
     * @param month `YYYY-MM`(KST). 주면 그 달에 시작한 약속만, null 이거나 빈 값이면 전체를 준다.
     *   만난 횟수는 어느 경우에도 전체 기준이다
     */
    fun getPastAppointments(
        memberId: MemberId,
        month: String?,
        cursor: String?,
        size: Int,
    ): CoffeeChatPastAppointmentsResponse {
        val position = position(cursor, size)
        val historyMonth =
            month?.takeIf { it.isNotEmpty() }?.let { CoffeeChatHistoryMonth.parseOrNull(it) ?: throw invalidInput() }
        val startUntil = CoffeeChatAppointmentPhaseRule.pastUntil(clock.instant())
        val counts = coffeeChatMyRequestPersistencePort.countPastAppointments(memberId, startUntil, historyMonth)
        val page =
            page(memberId, size) { limit ->
                coffeeChatMyRequestPersistencePort.findPastAppointments(
                    memberId = memberId,
                    startUntil = startUntil,
                    month = historyMonth,
                    cursor = position,
                    limit = limit,
                )
            }
        return CoffeeChatPastAppointmentsResponse(
            metCount = counts.met,
            totalCount = counts.inPeriod,
            appointments =
                page.items.map {
                    CoffeeChatPastAppointmentResponse.of(
                        it.request,
                        memberId,
                        it.counterpart,
                    )
                },
            hasNext = page.hasNext,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * 히스토리의 성사되지 않은 신청: 거절·만료·철회. 끝난 시각이 늦은 순(같은 시각이면 신청 ID 가 큰 순)이다.
     * 응답 기한이 지난 대기 신청은 상태를 바꾸는 배치가 돌기 전이라도 만료로 들어간다.
     */
    fun getUnmatchedRequests(
        memberId: MemberId,
        cursor: String?,
        size: Int,
    ): CoffeeChatUnmatchedRequestsResponse {
        val position = position(cursor, size)
        val now = clock.instant()
        val totalCount = coffeeChatMyRequestPersistencePort.countUnmatchedRequests(memberId, now)
        val page =
            page(memberId, size) { limit ->
                coffeeChatMyRequestPersistencePort.findUnmatchedRequests(
                    memberId = memberId,
                    now = now,
                    cursor = position,
                    limit = limit,
                )
            }
        return CoffeeChatUnmatchedRequestsResponse(
            totalCount = totalCount,
            requests =
                page.items.map { item ->
                    CoffeeChatUnmatchedRequestResponse.of(
                        request = item.request,
                        viewerId = memberId,
                        counterpart = item.counterpart,
                        // 저장소의 정렬 값과 같은 규칙으로 계산한 값이다. 둘이 같은지는 MySQL 통합 테스트가 확인한다.
                        closedAt = CoffeeChatUnmatchedRequestRule.closedAt(item.request, now) ?: item.key.sortAt,
                        reapplyAvailableAt = reapplyAvailableAt(item.request, memberId, now),
                        now = now,
                    )
                },
            hasNext = page.hasNext,
            nextCursor = page.nextCursor,
        )
    }

    /** 페이지 크기와 커서를 확인하고 커서가 가리키는 위치를 돌려준다. 첫 페이지면 null. */
    private fun position(
        cursor: String?,
        size: Int,
    ): CoffeeChatMyRequestKey? {
        if (size !in 1..MAX_PAGE_SIZE) throw invalidInput()
        return cursor?.let(CoffeeChatMyRequestCursorCodec::decode)
    }

    /** 한 건 더 읽어 다음 페이지가 있는지 알아낸다. 다음 페이지의 커서는 이 페이지 마지막 항목의 위치다. */
    private fun page(
        viewerId: MemberId,
        size: Int,
        find: (limit: Int) -> List<CoffeeChatMyRequestKey>,
    ): Page {
        val fetched = find(size + 1)
        val keys = fetched.take(size)
        val hasNext = fetched.size > size
        return Page(
            items = load(viewerId, keys),
            hasNext = hasNext,
            nextCursor = if (hasNext) CoffeeChatMyRequestCursorCodec.encode(keys.last()) else null,
        )
    }

    /**
     * [keys] 의 신청과 상대 표시 정보를 각각 한 번의 조회로 읽어 [keys] 순서대로 돌려준다. 항목 수와 무관하게 조회는 두 번이다.
     * 저장소가 이미 당사자 조건으로 골랐지만, 읽은 신청이 [viewerId] 의 것인지 여기서 한 번 더 확인한다.
     */
    private fun load(
        viewerId: MemberId,
        keys: List<CoffeeChatMyRequestKey>,
    ): List<Item> {
        if (keys.isEmpty()) return emptyList()
        val requests =
            coffeeChatRequestPersistencePort
                .findAllByIds(keys.map { it.id })
                .filter { it.isParty(viewerId) }
                .associateBy { it.requireId() }
        val counterparts =
            coffeeChatMyRequestPersistencePort.findCounterparts(
                requests.values.mapTo(linkedSetOf()) { it.counterpartOf(viewerId) },
            )
        return keys.mapNotNull { key ->
            val request = requests[key.id] ?: return@mapNotNull null
            // 신청이 남아 있는 동안에는 상대 회원 행이 지워질 수 없다(외래키). 그래도 없으면 없는 신청으로 다룬다(신청 상세와 같다).
            val counterpart = counterparts[request.counterpartOf(viewerId)] ?: return@mapNotNull null
            Item(key, request, counterpart)
        }
    }

    /**
     * 신청한 회원에게 알려 줄 재신청 가능 시각. 신청 상세와 같이 신청 이력 판정의 정책([CoffeeChatRequestHistoryPolicy])으로 계산한다.
     * 거절·만료된 신청에서만 값이 있고, 받은 회원에게는 주지 않는다(재신청 제한은 보낸 방향에만 걸린다).
     */
    private fun reapplyAvailableAt(
        request: CoffeeChatRequest,
        viewerId: MemberId,
        now: Instant,
    ): Instant? {
        if (request.directionFor(viewerId) != CoffeeChatRequestDirection.SENT) return null
        return CoffeeChatRequestHistoryPolicy.reapplyAvailableAt(
            CoffeeChatSentRequest(
                receiverId = request.receiverId,
                status = request.status,
                statusChangedAt = request.statusChangedAt,
                responseDueAt = request.responseDueAt,
            ),
            now,
        )
    }

    private fun invalidInput(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)

    private data class Item(
        val key: CoffeeChatMyRequestKey,
        val request: CoffeeChatRequest,
        val counterpart: CoffeeChatCounterpart,
    )

    private data class Page(
        val items: List<Item>,
        val hasNext: Boolean,
        val nextCursor: String?,
    )

    companion object {
        const val DEFAULT_PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 50
    }
}
