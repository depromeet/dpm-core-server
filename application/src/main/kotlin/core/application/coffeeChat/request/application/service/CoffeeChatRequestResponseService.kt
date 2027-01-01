package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestAcceptRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestRejectRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestStateResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.notification.CoffeeChatPushPolicy
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatAppointmentConflictRule
import core.domain.coffeeChat.request.vo.CoffeeChatRejection
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.vo.InboxNotificationTarget
import core.domain.notification.push.port.inbound.InboxNotificationPushCommandUseCase
import core.domain.notification.push.vo.InboxPushOptions
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 받은 신청에 대한 응답(수락·거절), 신청자의 철회, 받은 회원의 최초 열람 기록.
 *
 * 공통 처리 순서
 * 1. 본문만으로 판단되는 입력 규칙을 확인한다(일시 형식, 거절 사유).
 * 2. 신청을 잠금 없이 한 번 읽어 요청한 회원이 당사자인지 본다. 없는 신청과 당사자가 아닌 회원은 같은 404 로 끝낸다.
 *    신청자와 받은 회원은 신청이 만들어진 뒤 바뀌지 않는 값이라 잠그기 전에 읽어도 된다.
 * 3. 두 당사자의 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE). 신청 생성과 같은 순서다.
 *    잠근 행으로 요청한 회원이 아직 회원인지 본다. 탈퇴했거나 지워졌으면 MEMBER-404-04 로 끝낸다.
 * 4. 잠근 뒤에 신청을 **다시** 읽고 그 값으로 판정한다: 응답할 차례인지, 아직 응답을 기다리는지, 기한이 남았는지.
 *    잠금을 기다리는 동안 상대가 먼저 처리했으면 여기서 바뀐 상태가 보인다.
 * 5. 조건부 갱신으로 상태를 바꾸고(저장소가 상태·회차·기한을 한 번 더 확인), 실제로 바뀐 경우에만
 *    같은 트랜잭션에서 알림함에 알림을 기록한다.
 *
 * 기한: 응답 기한이 지난 대기 신청은 만료 배치가 상태를 바꾸기 전이라도 만료로 거절한다(COFFEE_CHAT_REQUEST-409-07).
 * 판정은 [CoffeeChatRequest.statusAt] 하나로 한다. 두 후보 일시가 모두 지났다고 신청을 일찍 만료시키지는 않는다.
 * 지난 후보는 수락만 막는다.
 *
 * 동시성
 * - READ_COMMITTED 로 실행한다. 기본 격리 수준에서는 첫 조회(2번)에 스냅샷이 고정돼, 잠금을 기다리는 동안 커밋된
 *   상대의 응답·철회를 4번에서 보지 못한다.
 * - 같은 신청의 수락·거절·철회·열람 기록은 두 회원 행 잠금으로 한 줄이 된다. 먼저 끝난 쪽만 상태를 바꾸고,
 *   뒤 요청은 바뀐 상태를 보고 409 로 끝난다.
 * - 같은 회원이 낀 서로 다른 신청의 수락도 그 회원 행 잠금으로 한 줄이 된다. 뒤 요청은 앞 요청이 확정한 약속을 보고
 *   일정 충돌을 판정한다. 신청 행 하나의 조건부 갱신만으로는 이 경우를 막을 수 없다.
 * - 회원 영구 삭제는 회원 행을 먼저 잠그고 그 회원의 신청을 지운다. 응답이 먼저면 삭제가 기다렸다가 처리된 신청까지 지우고,
 *   삭제가 먼저면 요청한 회원이 지워진 경우 3번에서 MEMBER-404-04, 상대가 지워진 경우 4번에서 신청이 보이지 않아 404 다.
 * - 회원 탈퇴(회원 행은 남고 탈퇴 상태가 된다)도 회원 행을 바꾸므로 같은 잠금에서 순서가 정해진다. 탈퇴가 먼저 커밋되면
 *   탈퇴한 회원의 열람·수락·거절·철회는 3번에서 MEMBER-404-04 로 끝난다. 탈퇴한 회원이 상대인 신청의 거절·철회는
 *   그대로 처리되고, 알림은 회원 행이 남아 있는 수신자에게 기록된다(영구 삭제된 수신자는 건너뛴다).
 * - 알림 기록은 수신자 회원 행을 공유 잠금으로 잡는다. 두 수신자 모두 이미 이 트랜잭션이 배타 잠금으로 잡고 있어
 *   순서가 어긋나지 않는다. 한 트랜잭션에서 두 건을 기록할 때는 수신자 ID 오름차순으로 부른다.
 * - 교착이나 잠금 대기 시간 초과가 나면 다시 시도하지 않고 그대로 실패한다.
 *
 * 열림 여부와 가능한 시간
 * 수락할 때 상대가 지금 커피챗을 열어 두었는지와 가능한 시간은 다시 보지 않는다. 닫거나 시간을 바꿔도 이미 받은 신청은
 * 그대로 진행한다. 두 참여자가 현재 기수 활동 회원인지와 확정 일정 충돌만 다시 본다.
 * 수락은 실제 활성 기수가 있을 때만 된다. 거절과 철회는 활성 기수를 보지 않는다.
 *
 * 아직 없는 기능과 붙일 자리
 * - 다른 시간 제안(역제안): 새 회차를 한 행 더하고 신청의 현재 회차 번호·기한을 바꾸는 동작이다. 이 서비스의 판정은
 *   "지금 회차의 응답자"와 "지금 회차의 후보"를 기준으로 하므로 그대로 통한다. 조건부 갱신이 회차 번호를 함께 확인해,
 *   회차가 바뀐 뒤 늦게 도착한 이전 회차의 응답은 바뀌지 않는다. 역제안의 기한과 횟수는 기획에서 정해지면 더한다.
 * - 확정된 약속의 취소: [CoffeeChatRequestStatus.WITHDRAWN] 과 다른 상태로 더한다. 같은 잠금 순서를 쓴다.
 *
 * OS 푸시
 * 확정과 거절 알림은 OS 푸시도 함께 요청한다. 발송 작업은 상태 변경과 같은 트랜잭션에서 만들어지고 커밋된 뒤에 전송된다.
 * 열람과 철회 알림은 알림함에만 남긴다. 유효 시각은 [CoffeeChatPushPolicy] 가 정한다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatRequestResponseService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val inboxNotificationCommandUseCase: InboxNotificationCommandUseCase,
    private val inboxNotificationPushCommandUseCase: InboxNotificationPushCommandUseCase,
    private val clock: Clock,
) {
    /**
     * 받은 회원이 신청을 처음 열어 봤다는 기록을 남기고 신청한 회원에게 알린다. 알림은 신청 한 건에 한 번만 생긴다.
     *
     * - 신청한 회원이 부르면 아무것도 하지 않고 끝난다. 당사자가 아니면 404.
     * - 이미 열람 기록이 있으면 아무것도 하지 않는다. 열람 시각은 처음 값 그대로다.
     * - 아직 열람 기록이 없는데 응답 기한이 지났으면 만료로 거절한다(409-07).
     * - 아직 열람 기록이 없는 채로 이미 끝난 신청(확정·거절·철회)에는 기록하지 않고 끝난다.
     * 이미 열람했거나 신청한 회원이 부른 경우에는 회원 행을 잠그지 않는다. 열람 기록은 한 번 남으면 바뀌지 않기 때문이다.
     * 이 두 경우는 아무것도 바꾸지 않으므로 요청한 회원이 그사이 탈퇴했는지도 보지 않는다.
     */
    fun recordFirstView(
        viewerId: MemberId,
        requestId: CoffeeChatRequestId,
    ) {
        val seen = findAsParty(viewerId, requestId)
        if (viewerId != seen.receiverId || seen.firstViewedAt != null) return

        val request = lockPartiesAndReload(seen, viewerId)
        val now = now()
        if (request.firstViewedAt != null) return
        when (request.statusAt(now)) {
            CoffeeChatRequestStatus.PENDING -> Unit
            CoffeeChatRequestStatus.EXPIRED -> throw expired()
            else -> return
        }
        // 조건부 갱신이 실제로 열람 시각을 남겼을 때만 알린다.
        if (!coffeeChatRequestPersistencePort.markFirstViewed(request.requireId(), now)) return
        notify(
            request = request,
            recipientIds = listOf(request.requesterId),
            type = CoffeeChatNotificationType.REQUEST_VIEWED,
            event = "viewed",
            title = VIEWED_TITLE,
            body = VIEWED_BODY,
            occurredAt = now,
        )
    }

    /**
     * 지금 회차의 후보 일시 하나를 골라 일정을 확정한다. 두 당사자의 알림함에 확정 알림이 한 건씩 생긴다.
     *
     * 이미 같은 후보로 확정된 신청에 다시 보내면 지금 상태를 그대로 돌려준다(응답을 받지 못해 다시 보낸 경우).
     * 이때는 자격과 일정 충돌을 다시 보지 않는다. 이미 확정된 사실을 알려 주는 것이지 새로 확정하는 것이 아니기 때문이다.
     * 다른 후보로 다시 보내면 이미 처리된 신청이라 409-08 이다.
     *
     * 상세 응답과 알림함의 행동 목록([CoffeeChatRequest.availableActionsFor])에 수락이 있어도 여기서 거절될 수 있다.
     * 행동 목록은 신청의 상태·회차·후보 일시만 보고, 활성 기수(COHORT-404-1), 두 당사자의 활동 자격(409-11, MEMBER-404-04)과
     * 일정 충돌(409-12)은 수락할 때에만 다시 확인한다.
     */
    fun accept(
        responderId: MemberId,
        requestId: CoffeeChatRequestId,
        body: CoffeeChatRequestAcceptRequest,
    ): CoffeeChatRequestStateResponse {
        val selectedAt = CoffeeChatProposedAtParser.parse(body.selectedProposedAt ?: throw invalidInput())

        val request = lockPartiesAndReload(findAsParty(responderId, requestId), responderId)
        requireCurrentResponder(request, responderId)
        val now = now()
        if (request.status == CoffeeChatRequestStatus.CONFIRMED && request.confirmedStartAt == selectedAt) {
            return CoffeeChatRequestStateResponse.of(request, responderId, now)
        }
        requirePending(request, now)
        if (!request.currentRound.offers(selectedAt)) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.NOT_OFFERED_TIME)
        }
        if (!selectedAt.isAfter(now)) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.OFFERED_TIME_PASSED)
        }
        requireBothEligible(request, responderId)
        requireNoScheduleConflict(request, selectedAt)

        val changed =
            coffeeChatRequestPersistencePort.confirm(
                id = request.requireId(),
                roundNo = request.currentRoundNo,
                confirmedStartAt = selectedAt,
                now = now,
            )
        if (!changed) throw alreadyProcessed()
        val confirmed = request.confirmed(selectedAt, now)
        notify(
            request = confirmed,
            recipientIds = listOf(confirmed.requesterId, confirmed.receiverId),
            type = CoffeeChatNotificationType.REQUEST_CONFIRMED,
            event = "confirmed",
            title = CONFIRMED_TITLE,
            body = CONFIRMED_BODY,
            occurredAt = now,
            push = InboxPushOptions.immediate(CoffeeChatPushPolicy.confirmedValidUntil(confirmed)),
        )
        return CoffeeChatRequestStateResponse.of(confirmed, responderId, now)
    }

    /**
     * 신청을 거절한다. 사유는 저장만 하고 응답과 알림에는 넣지 않는다. 일정을 제안한 상대에게 거절 알림이 한 건 생긴다.
     * 거절한 시각이 신청의 상태 변경 시각으로 남아, 신청자의 같은 상대 재신청 제한(7일)이 이 시각부터 시작된다.
     */
    fun reject(
        responderId: MemberId,
        requestId: CoffeeChatRequestId,
        body: CoffeeChatRequestRejectRequest,
    ): CoffeeChatRequestStateResponse {
        val reason = body.reason ?: throw invalidInput()
        val rejection =
            try {
                CoffeeChatRejection.of(reason, body.detail)
            } catch (e: InvalidCoffeeChatRequestException) {
                throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.of(e.violation))
            }

        val request = lockPartiesAndReload(findAsParty(responderId, requestId), responderId)
        requireCurrentResponder(request, responderId)
        val now = now()
        requirePending(request, now)

        val changed =
            coffeeChatRequestPersistencePort.reject(
                id = request.requireId(),
                roundNo = request.currentRoundNo,
                rejection = rejection,
                now = now,
            )
        if (!changed) throw alreadyProcessed()
        val rejected = request.rejected(now)
        notify(
            request = rejected,
            recipientIds = listOf(rejected.counterpartOf(responderId)),
            type = CoffeeChatNotificationType.REQUEST_REJECTED,
            event = "rejected",
            title = REJECTED_TITLE,
            body = REJECTED_BODY,
            occurredAt = now,
            push = InboxPushOptions.immediate(CoffeeChatPushPolicy.rejectedValidUntil(rejected)),
        )
        return CoffeeChatRequestStateResponse.of(rejected, responderId, now)
    }

    /**
     * 신청한 회원이 응답을 받기 전에 신청을 거둔다. 받은 회원에게 알림이 한 건 생긴다.
     * 철회한 신청은 보낸 대기 신청 수에서 빠지고 재신청 제한도 걸지 않는다.
     */
    fun withdraw(
        requesterId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequestStateResponse {
        val request = lockPartiesAndReload(findAsParty(requesterId, requestId), requesterId)
        if (requesterId != request.requesterId) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.NOT_REQUESTER)
        }
        val now = now()
        requirePending(request, now)

        if (!coffeeChatRequestPersistencePort.withdraw(request.requireId(), now)) throw alreadyProcessed()
        val withdrawn = request.withdrawn(now)
        notify(
            request = withdrawn,
            recipientIds = listOf(withdrawn.receiverId),
            type = CoffeeChatNotificationType.REQUEST_WITHDRAWN,
            event = "withdrawn",
            title = WITHDRAWN_TITLE,
            body = WITHDRAWN_BODY,
            occurredAt = now,
        )
        return CoffeeChatRequestStateResponse.of(withdrawn, requesterId, now)
    }

    /** 잠금 없이 읽는다. 없는 신청과 당사자가 아닌 회원은 구별하지 않는다. */
    private fun findAsParty(
        memberId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequest =
        coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(memberId) } ?: throw notFound()

    /**
     * 두 당사자의 회원 행을 ID 오름차순으로 잠근 뒤 신청을 다시 읽는다. 판정은 반드시 이 반환값으로 한다.
     *
     * 잠근 회원 행으로 요청한 회원([callerId])이 아직 회원인지 먼저 본다. 인증을 통과한 뒤 잠금을 얻기 전에 탈퇴나
     * 영구 삭제가 커밋됐으면(행이 없거나 삭제 시각이 있거나 탈퇴 상태) 신청 생성과 같이 MEMBER-404-04 로 끝내고
     * 아무것도 바꾸지 않는다. 상대의 상태는 여기서 보지 않는다. 수락만 [requireBothEligible] 에서 따로 본다.
     * 잠금을 기다리는 동안 상대가 영구 삭제됐으면 신청도 함께 지워져 보이지 않는다. 이때는 없는 신청으로 답한다.
     */
    private fun lockPartiesAndReload(
        seen: CoffeeChatRequest,
        callerId: MemberId,
    ): CoffeeChatRequest {
        val profiles =
            listOf(seen.requesterId.value, seen.receiverId.value)
                .sorted()
                .associateWith { memberProfilePersistencePort.lockProfile(it) }
        val caller = profiles[callerId.value]
        if (caller == null || caller.deletedAt != null || caller.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
        return coffeeChatRequestPersistencePort.findById(seen.requireId()) ?: throw notFound()
    }

    private fun requireCurrentResponder(
        request: CoffeeChatRequest,
        memberId: MemberId,
    ) {
        if (!request.isCurrentResponder(memberId)) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.NOT_CURRENT_RESPONDER)
        }
    }

    /** 아직 응답을 기다리는 신청이어야 한다. 기한이 지났으면(배치가 만료로 바꾼 뒤 포함) 409-07, 이미 끝났으면 409-08. */
    private fun requirePending(
        request: CoffeeChatRequest,
        now: Instant,
    ) {
        when (request.statusAt(now)) {
            CoffeeChatRequestStatus.PENDING -> Unit
            CoffeeChatRequestStatus.EXPIRED -> throw expired()
            else -> throw alreadyProcessed()
        }
    }

    /**
     * 두 참여자가 모두 현재 기수 활동 회원이어야 확정한다. 신청 생성과 같은 자격 판정(디퍼 프로필 카드 조회 기준)이다.
     * 응답하는 본인이 자격이 없으면 다른 커피챗 API 와 같이 MEMBER-404-04, 상대가 자격이 없으면 409-11 이다.
     *
     * 활성 기수는 신청 생성과 같이 대체 없이 읽는다([CohortQueryUseCase.findActiveCohortId]). 활성 기수가 없으면
     * 두 사람의 이전 기수 자격이 남아 있어도 확정하지 않고 COHORT-404-1 로 끝낸다.
     */
    private fun requireBothEligible(
        request: CoffeeChatRequest,
        responderId: MemberId,
    ) {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        memberProfileCardPersistencePort.findCurrentCohortProfile(responderId, cohortId)
            ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        memberProfileCardPersistencePort.findCurrentCohortProfile(request.counterpartOf(responderId), cohortId)
            ?: throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.COUNTERPART_NOT_ELIGIBLE)
    }

    /**
     * 두 참여자의 확정된 약속과 겹치는지 다시 본다. 두 회원 행을 잠근 뒤라, 같은 회원이 낀 다른 신청이 동시에 확정되는 일은
     * 이 조회보다 앞이거나 이 트랜잭션이 끝난 뒤다. 겹침의 기준은 [CoffeeChatAppointmentConflictRule] 한 곳에 있다.
     */
    private fun requireNoScheduleConflict(
        request: CoffeeChatRequest,
        startAt: Instant,
    ) {
        val range = CoffeeChatAppointmentConflictRule.searchRange(startAt)
        val confirmedStartAts =
            coffeeChatRequestPersistencePort.findConfirmedStartAts(
                memberIds = listOf(request.requesterId, request.receiverId),
                from = range.start,
                to = range.endInclusive,
            )
        if (CoffeeChatAppointmentConflictRule.conflicts(startAt, confirmedStartAts)) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.SCHEDULE_CONFLICT)
        }
    }

    /**
     * [recipientIds] 의 알림함에 알림을 한 건씩 기록한다. 상태 변경이 롤백되면 함께 사라진다.
     *
     * - 제목·본문은 고정 문구다. 이야기, 오픈채팅 링크, 거절 사유는 제목·본문·부가 값 어디에도 넣지 않는다.
     *   부가 값은 상대 회원 ID 하나뿐이다.
     * - 분류는 받는 회원이 처음에 이 신청을 보냈는지 받았는지로 정한다(보낸 회원은 "보냄", 받은 회원은 "받음").
     * - 중복 방지 키는 신청 ID 와 사건 이름으로 만든다. 열람·확정·거절·철회는 신청 한 건에 한 번만 일어나는 사건이라
     *   회차를 넣지 않는다. 같은 사건으로 다시 기록해도 수신자마다 한 건만 남는다.
     * - 수신자 ID 오름차순으로 기록한다. [push] 를 주면 OS 푸시 발송 작업도 함께 만든다.
     */
    private fun notify(
        request: CoffeeChatRequest,
        recipientIds: List<MemberId>,
        type: CoffeeChatNotificationType,
        event: String,
        title: String,
        body: String,
        occurredAt: Instant,
        push: InboxPushOptions? = null,
    ) {
        val requestId = request.requireId().value
        val target = InboxNotificationTarget(type = CoffeeChatNotificationType.REQUEST_TARGET_TYPE, id = requestId)
        recipientIds
            .sortedBy { it.value }
            .forEach { recipientId ->
                val draft =
                    InboxNotificationDraft.of(
                        type = type,
                        category =
                            if (recipientId == request.requesterId) {
                                InboxNotificationCategory.SENT
                            } else {
                                InboxNotificationCategory.RECEIVED
                            },
                        target = target,
                        title = title,
                        body = body,
                        occurredAt = occurredAt,
                        dedupKey = "coffee-chat:request:$requestId:$event",
                        pushRequested = push != null,
                        payload =
                            mapOf(
                                CoffeeChatNotificationType.COUNTERPART_PAYLOAD_KEY to
                                    request.counterpartOf(recipientId).toString(),
                            ),
                    )
                if (push != null) {
                    inboxNotificationPushCommandUseCase.recordWithPush(recipientId, draft, push)
                } else {
                    inboxNotificationCommandUseCase.record(recipientId, draft)
                }
            }
    }

    /** DB 정밀도(마이크로초)에 맞춘 현재 시각. 저장한 값과 응답에 담는 값이 같아야 한다. */
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MICROS)

    private fun invalidInput(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)

    private fun notFound(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)

    private fun expired(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_EXPIRED)

    private fun alreadyProcessed(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.ALREADY_PROCESSED)

    companion object {
        private const val VIEWED_TITLE = "상대가 커피챗 신청을 확인했어요"
        private const val VIEWED_BODY = "응답이 오면 알려드릴게요."
        private const val CONFIRMED_TITLE = "커피챗 일정이 확정됐어요"
        private const val CONFIRMED_BODY = "약속 일시와 장소를 확인해 주세요."
        private const val REJECTED_TITLE = "커피챗 신청이 거절됐어요"
        private const val REJECTED_BODY = "신청 내역에서 결과를 확인해 주세요."
        private const val WITHDRAWN_TITLE = "상대가 커피챗 신청을 철회했어요"
        private const val WITHDRAWN_BODY = "철회된 신청에는 응답할 수 없어요."
    }
}
