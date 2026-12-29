package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.notification.CoffeeChatPushPolicy
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.notification.push.vo.InboxPushOptions
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 주기 작업이 찾은 후보 신청 한 건을 처리한다. 함수 하나가 트랜잭션 하나이고 신청 한 건만 다룬다.
 *
 * 공통 순서
 * 1. 두 당사자의 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE). 수락·거절·철회·콕 찌르기와 같은 순서다.
 *    후보는 잠금 없이 읽은 값이라 여기서부터 다시 판정한다.
 * 2. 신청을 다시 읽는다. 없으면(회원 영구 삭제로 함께 지워짐) 아무것도 하지 않는다.
 * 3. 지금 시각으로 조건을 다시 본다. 잠금을 기다리는 동안 응답·철회·만료가 끝났으면 여기서 걸러진다.
 * 4. 만료는 조건부 갱신으로, 안내·리마인드는 (신청, 회차, 종류) 처리 기록으로 한 번만 처리하고,
 *    실제로 바꾸거나 기록했을 때에만 같은 트랜잭션에서 알림(필요하면 OS 푸시 발송 작업)을 남긴다.
 *
 * 그래서 같은 작업이 겹쳐 실행되거나(다른 인스턴스, 재시작 직후) 응답·철회·콕 찌르기와 같은 순간에 실행돼도 신청마다 결과가
 * 하나만 남고 알림도 한 건이다. 회원 영구 삭제는 회원 행을 먼저 잠그고 신청과 처리 기록을 지우므로, 삭제가 먼저면 2번에서
 * 끝나고 이 처리가 먼저면 삭제가 기다렸다가 기록까지 지운다.
 *
 * 받는 회원이 탈퇴했는지는 여기서 보지 않는다. 알림함 기록은 회원 행이 남아 있으면 남기고(영구 삭제된 회원은 건너뜀),
 * 탈퇴한 회원에게 가는 OS 푸시는 발송 직전에 공통 경로가 막는다. 만료 전환은 당사자의 상태와 무관하게 한다.
 * 교착이나 잠금 대기 시간 초과가 나면 그대로 실패하고 다음 주기에 다시 대상이 된다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatRequestScheduleProcessor(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatRequestReminderPersistencePort: CoffeeChatRequestReminderPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val coffeeChatRequestReminderNotifier: CoffeeChatRequestReminderNotifier,
    private val clock: Clock,
) {
    /**
     * 응답 기한이 지난 대기 신청을 만료로 바꾸고 신청한 회원에게 만료 알림(OS 푸시 포함)을 남긴다.
     *
     * @return 만료로 바꿨으면 true
     */
    fun expire(candidate: CoffeeChatReminderCandidate): Boolean {
        val request = lockPartiesAndReload(candidate) ?: return false
        val now = now()
        if (request.status != CoffeeChatRequestStatus.PENDING || request.responseDueAt.isAfter(now)) return false
        if (!coffeeChatRequestReminderPersistencePort.expire(request.requireId(), now)) return false
        coffeeChatRequestReminderNotifier.notify(
            request = request,
            recipientIds = listOf(request.requesterId),
            message = CoffeeChatReminderMessage.EXPIRED,
            occurredAt = now,
            push = InboxPushOptions.immediate(CoffeeChatPushPolicy.expiredValidUntil(request)),
        )
        return true
    }

    /**
     * 신청 후 24시간 동안 응답이 없는 신청의 신청한 회원에게 안내를 한 번 남긴다(알림함만).
     *
     * @return 안내를 남겼으면 true
     */
    fun noticeNoResponse(candidate: CoffeeChatReminderCandidate): Boolean {
        val request = lockPartiesAndReload(candidate) ?: return false
        val now = now()
        if (!CoffeeChatReminderPolicy.isNoResponseNoticeDue(request, now)) return false
        if (!record(request, CoffeeChatReminderKind.NO_RESPONSE_NOTICE, now)) return false
        coffeeChatRequestReminderNotifier.notify(
            request = request,
            recipientIds = listOf(request.requesterId),
            message = CoffeeChatReminderMessage.NO_RESPONSE,
            occurredAt = now,
        )
        return true
    }

    /**
     * 신청 후 48시간 동안 응답이 없는 신청의 응답할 회원에게 리마인드를 한 번 남긴다(OS 푸시 포함).
     * 신청한 회원이 직접 찌른 지 24시간이 지나지 않았으면 보내지 않고, 그 뒤의 주기에서 다시 본다.
     *
     * @return 리마인드를 남겼으면 true
     */
    fun remindResponse(candidate: CoffeeChatReminderCandidate): Boolean {
        val request = lockPartiesAndReload(candidate) ?: return false
        val now = now()
        val nudgedAt =
            coffeeChatRequestReminderPersistencePort
                .findRecords(listOf(request.requireId()))
                .firstOrNull { it.roundNo == request.currentRoundNo && it.kind == CoffeeChatReminderKind.NUDGE }
                ?.processedAt
        if (!CoffeeChatReminderPolicy.isResponseReminderDue(request, nudgedAt, now)) return false
        if (!record(request, CoffeeChatReminderKind.RESPONSE_REMINDER, now)) return false
        coffeeChatRequestReminderNotifier.notify(
            request = request,
            recipientIds = listOf(request.currentRound.responderId),
            message = CoffeeChatReminderMessage.RESPONSE_REMINDER,
            occurredAt = now,
            push = InboxPushOptions.immediate(CoffeeChatPushPolicy.responseReminderValidUntil(request)),
        )
        return true
    }

    /**
     * 확정된 약속의 전날 또는 당일 리마인드를 두 당사자에게 한 번 남긴다(OS 푸시 포함).
     * 지금도 확정 상태인지, 보낼 시각이 됐고 아직 의미가 있는지, 확정할 때 이미 지난 시각이 아닌지 다시 본다.
     *
     * @return 리마인드를 남겼으면 true
     */
    fun remindMeeting(
        candidate: CoffeeChatReminderCandidate,
        kind: CoffeeChatReminderKind,
    ): Boolean {
        require(kind in CoffeeChatReminderKind.MEETING_KINDS) { "not a meeting reminder: $kind" }
        val request = lockPartiesAndReload(candidate) ?: return false
        val now = now()
        val startAt = request.confirmedStartAt
        if (request.status != CoffeeChatRequestStatus.CONFIRMED || startAt == null) return false
        if (!CoffeeChatReminderPolicy.isMeetingReminderDue(kind, startAt, request.statusChangedAt, now)) return false
        if (!record(request, kind, now)) return false
        coffeeChatRequestReminderNotifier.notify(
            request = request,
            recipientIds = listOf(request.requesterId, request.receiverId),
            message =
                if (kind == CoffeeChatReminderKind.MEETING_EVE) {
                    CoffeeChatReminderMessage.MEETING_EVE
                } else {
                    CoffeeChatReminderMessage.MEETING_DAY
                },
            occurredAt = now,
            push = InboxPushOptions.immediate(CoffeeChatPushPolicy.meetingReminderValidUntil(kind, request)),
        )
        return true
    }

    private fun lockPartiesAndReload(candidate: CoffeeChatReminderCandidate): CoffeeChatRequest? {
        listOf(candidate.requesterId.value, candidate.receiverId.value)
            .sorted()
            .forEach { memberProfilePersistencePort.lockProfile(it) }
        return coffeeChatRequestPersistencePort.findById(candidate.requestId)
    }

    private fun record(
        request: CoffeeChatRequest,
        kind: CoffeeChatReminderKind,
        now: Instant,
    ): Boolean =
        coffeeChatRequestReminderPersistencePort.recordIfAbsent(
            id = request.requireId(),
            roundNo = request.currentRoundNo,
            kind = kind,
            now = now,
        )

    /** DB 정밀도(마이크로초)에 맞춘 현재 시각. */
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MICROS)
}
