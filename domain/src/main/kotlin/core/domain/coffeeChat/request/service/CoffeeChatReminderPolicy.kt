package core.domain.coffeeChat.request.service

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.schedule.service.CoffeeChatAvailableSlotCalculator
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 무응답 안내, 콕 찌르기, 응답 리마인드, 만남 리마인드를 언제 보낼 수 있는지 정한다.
 *
 * 응답을 기다리는 신청의 기준 시각은 신청 시각이다. 다른 시간 제안(역제안)이 생기면 새 회차가 시작된 시각으로 바꿔야 한다.
 * 처리 기록은 회차별로 남기므로 그때 회차마다 한 번씩 다시 셀 수 있다.
 * 경계는 모두 "그 시각부터"다. 정확히 24시간·48시간이 된 순간에 보낼 수 있다.
 *
 * 야간에 보내지 않고 미루는 규칙, 자동 리마인드 뒤에 직접 찌르기까지 두는 간격은 정해지지 않아 두지 않았다.
 */
object CoffeeChatReminderPolicy {
    /** 신청 후 이 시간 동안 응답이 없으면 신청한 회원에게 한 번 안내한다. */
    val NO_RESPONSE_NOTICE_AFTER: Duration = Duration.ofHours(24)

    /** 신청 후 이 시간이 지나면 신청한 회원이 직접 한 번 찌를 수 있다. */
    val NUDGE_AVAILABLE_AFTER: Duration = Duration.ofHours(48)

    /** 신청 후 이 시간 동안 응답이 없으면 응답할 회원에게 한 번 자동으로 알린다. */
    val RESPONSE_REMINDER_AFTER: Duration = Duration.ofHours(48)

    /** 직접 찌른 뒤 이 시간 동안은 자동 리마인드를 보내지 않는다. 지난 뒤에도 응답이 없으면 그때 한 번 보낸다. */
    val RESPONSE_REMINDER_QUIET_AFTER_NUDGE: Duration = Duration.ofHours(24)

    /** 약속 전날 리마인드를 보내는 시각(KST). */
    val MEETING_EVE_TIME: LocalTime = LocalTime.of(20, 0)

    /** 약속 당일 리마인드를 약속 시작 얼마 전에 보내는지. */
    val MEETING_DAY_BEFORE: Duration = Duration.ofHours(2)

    /** 날짜 계산의 기준 시간대(KST). */
    val ZONE: ZoneId = CoffeeChatAvailableSlotCalculator.ZONE

    /**
     * 만남 리마인드 대상을 찾을 때 지금부터 얼마 뒤의 약속까지 보는지.
     * 전날 20시는 약속 시작보다 가장 많이 앞설 때 28시간 앞이다(약속이 그날 24시 직전일 때).
     */
    val MEETING_LOOKAHEAD: Duration = Duration.ofHours(28)

    fun noResponseNoticeAt(request: CoffeeChatRequest): Instant = request.requestedAt.plus(NO_RESPONSE_NOTICE_AFTER)

    /** 응답을 기다리는 신청이고 무응답 안내 시각이 됐는지. 이미 안내했는지는 처리 기록으로 따로 본다. */
    fun isNoResponseNoticeDue(
        request: CoffeeChatRequest,
        now: Instant,
    ): Boolean = isPending(request, now) && !now.isBefore(noResponseNoticeAt(request))

    fun nudgeAvailableAt(request: CoffeeChatRequest): Instant = request.requestedAt.plus(NUDGE_AVAILABLE_AFTER)

    /**
     * [memberId] 가 지금 콕 찌를 수 있는지. 처음 신청한 회원이, 응답을 기다리는 신청에, 신청 후 48시간이 지난 뒤에,
     * 지금 회차에서 아직 찌르지 않았을 때만 가능하다.
     */
    fun canNudge(
        request: CoffeeChatRequest,
        memberId: MemberId,
        now: Instant,
        alreadyNudged: Boolean,
    ): Boolean =
        memberId == request.requesterId &&
            isPending(request, now) &&
            !now.isBefore(nudgeAvailableAt(request)) &&
            !alreadyNudged

    /**
     * 당사자 [memberId] 가 [now] 에 할 수 있는 행동. [CoffeeChatRequest.availableActionsFor] 에 콕 찌르기를 더한 목록이다.
     * 신청 객체는 찌른 기록을 들고 있지 않아 [alreadyNudged] 로 받는다. 상세 응답과 신청함 목록, 알림함이 이 목록을 쓴다.
     */
    fun availableActions(
        request: CoffeeChatRequest,
        memberId: MemberId,
        now: Instant,
        alreadyNudged: Boolean,
    ): List<CoffeeChatRequestAction> {
        val actions = request.availableActionsFor(memberId, now)
        return if (canNudge(request, memberId, now, alreadyNudged)) actions + CoffeeChatRequestAction.NUDGE else actions
    }

    /** 자동 응답 리마인드를 보낼 수 있는 가장 이른 시각. [nudgedAt] 은 지금 회차에서 직접 찌른 시각이다(없으면 null). */
    fun responseReminderAt(
        request: CoffeeChatRequest,
        nudgedAt: Instant?,
    ): Instant {
        val base = request.requestedAt.plus(RESPONSE_REMINDER_AFTER)
        val afterNudge = nudgedAt?.plus(RESPONSE_REMINDER_QUIET_AFTER_NUDGE) ?: return base
        return maxOf(base, afterNudge)
    }

    /** 응답을 기다리는 신청이고 자동 리마인드 시각이 됐는지. 이미 보냈는지는 처리 기록으로 따로 본다. */
    fun isResponseReminderDue(
        request: CoffeeChatRequest,
        nudgedAt: Instant?,
        now: Instant,
    ): Boolean = isPending(request, now) && !now.isBefore(responseReminderAt(request, nudgedAt))

    /** 약속 시작 시각이 [startAt] 일 때 [kind] 리마인드를 보내는 시각. 전날은 약속 날짜(KST)의 하루 전 20시다. */
    fun meetingReminderAt(
        kind: CoffeeChatReminderKind,
        startAt: Instant,
    ): Instant =
        when (kind) {
            CoffeeChatReminderKind.MEETING_EVE ->
                startAt.atZone(ZONE).toLocalDate().minusDays(1).atTime(MEETING_EVE_TIME).atZone(ZONE).toInstant()
            CoffeeChatReminderKind.MEETING_DAY -> startAt.minus(MEETING_DAY_BEFORE)
            else -> throw IllegalArgumentException("not a meeting reminder: $kind")
        }

    /**
     * [kind] 리마인드가 의미를 잃는 시각. 이 시각부터는 보내지 않는다.
     * - 당일 리마인드: 약속 시작 시각
     * - 전날 리마인드: 약속 날짜(KST)가 시작되는 0시. 다만 당일 리마인드 시각이 그보다 이르면(약속이 0시 ~ 2시 사이)
     *   당일 리마인드 시각까지다. 그 뒤로는 당일 리마인드가 대신한다.
     */
    fun meetingReminderValidUntil(
        kind: CoffeeChatReminderKind,
        startAt: Instant,
    ): Instant =
        when (kind) {
            CoffeeChatReminderKind.MEETING_EVE ->
                minOf(
                    startAt.atZone(ZONE).toLocalDate().atStartOfDay(ZONE).toInstant(),
                    meetingReminderAt(CoffeeChatReminderKind.MEETING_DAY, startAt),
                )
            CoffeeChatReminderKind.MEETING_DAY -> startAt
            else -> throw IllegalArgumentException("not a meeting reminder: $kind")
        }

    /**
     * 확정된 약속의 [kind] 리마인드를 [now] 에 보낼 수 있는지. 이미 보냈는지와 지금도 확정 상태인지는 따로 본다.
     *
     * - 보낼 시각이 됐고 아직 의미가 남아 있어야 한다([meetingReminderAt] 이상, [meetingReminderValidUntil] 미만).
     * - 확정한 시각([confirmedAt])에 이미 지났거나 그 순간인 리마인드는 보내지 않는다.
     */
    fun isMeetingReminderDue(
        kind: CoffeeChatReminderKind,
        startAt: Instant,
        confirmedAt: Instant,
        now: Instant,
    ): Boolean {
        val remindAt = meetingReminderAt(kind, startAt)
        if (!remindAt.isAfter(confirmedAt)) return false
        return !now.isBefore(remindAt) && now.isBefore(meetingReminderValidUntil(kind, startAt))
    }

    private fun isPending(
        request: CoffeeChatRequest,
        now: Instant,
    ): Boolean = request.statusAt(now) == CoffeeChatRequestStatus.PENDING
}
