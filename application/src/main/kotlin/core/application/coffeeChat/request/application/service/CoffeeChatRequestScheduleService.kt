package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 신청의 주기 작업: 만료 전환, 24시간 무응답 안내, 48시간 자동 응답 리마인드, 약속 전날·당일 리마인드.
 *
 * 작업마다 "처리할 시각이 됐고 아직 처리하지 않은 신청"을 신청 행에서 찾아, 한 건씩 [CoffeeChatRequestScheduleProcessor] 의
 * 짧은 트랜잭션으로 처리한다. 이 클래스에는 트랜잭션을 걸지 않는다. 한 건이 실패해도 나머지는 계속 처리하기 위해서다.
 *
 * - 예약해 둔 행이 없고 조건으로 대상을 찾으므로, 서버가 멈췄다 켜지면 그동안 시각이 된 신청이 다음 실행에서 그대로 잡힌다.
 *   의미가 없어진 알림은 조건에서 빠져 보내지 않는다: 이미 응답·철회·만료된 신청의 안내와 리마인드, 이미 지난 약속의 리마인드.
 * - 후보는 신청 ID 순으로 [BATCH_SIZE] 건씩 읽는다. 처리에 실패한 신청은 이번 실행에서 다시 읽지 않고 다음 신청으로 넘어가며,
 *   다음 주기에 다시 대상이 된다.
 * - 한 작업이 시작한 지 [TIME_BUDGET] 이 되면 새 처리를 시작하지 않는다. 후보를 더 읽지 않고, 이미 읽어 둔 후보도 한 건씩
 *   시작하기 직전에 다시 확인한다. 스케줄러 스레드를 다른 예약 작업과 나눠 쓰기 때문이다. 시작하지 않은 신청은 상태도 처리 기록도
 *   그대로라 다음 주기에 다시 후보로 읽히고, 반환값에는 실제로 처리한 건수만 들어간다.
 *   [TIME_BUDGET] 은 새 처리를 시작하지 않는 기준일 뿐이다. 이미 시작한 한 건의 트랜잭션은 끊지 않으므로 그 한 건이 끝나는
 *   시각까지 제한하지는 않는다(잠금 대기처럼 한 건이 오래 걸리면 작업은 그만큼 더 걸린다).
 * - 실행마다 신청 ID 가 가장 작은 후보부터 다시 읽는다. 그래서 맨 앞 신청이 [TIME_BUDGET] 보다 오래 잠금을 기다리다 실패하는
 *   일이 되풀이되면, 그 잠금이 풀릴 때까지 같은 작업의 뒤 신청은 시작되지 않는다. 금방 실패하는 신청은 뒤를 막지 않는다.
 * - 같은 작업이 겹쳐 실행돼도 처리기가 회원 행 잠금과 조건부 갱신·처리 기록으로 한 번만 처리한다. 분산 잠금은 쓰지 않는다.
 *
 * 만남이 끝난 뒤의 완료 전환과 후기 요청은 아직 없다.
 */
@Service
class CoffeeChatRequestScheduleService(
    private val coffeeChatRequestReminderPersistencePort: CoffeeChatRequestReminderPersistencePort,
    private val processor: CoffeeChatRequestScheduleProcessor,
    private val clock: Clock,
) {
    private val logger = KotlinLogging.logger { }

    /** 응답 기한이 지난 대기 신청을 만료로 바꾼다. @return 만료로 바꾼 신청 수 */
    fun expireOverdue(): Int =
        run("expire", { now, afterId ->
            coffeeChatRequestReminderPersistencePort.findExpiryCandidates(now, afterId, BATCH_SIZE)
        }, processor::expire)

    /** 신청 후 24시간 동안 응답이 없는 신청의 신청자에게 안내한다. @return 남긴 안내 수 */
    fun noticeNoResponse(): Int =
        run("no-response-notice", { now, afterId ->
            coffeeChatRequestReminderPersistencePort.findPendingCandidates(
                kind = CoffeeChatReminderKind.NO_RESPONSE_NOTICE,
                requestedUntil = now.minus(CoffeeChatReminderPolicy.NO_RESPONSE_NOTICE_AFTER),
                nudgedAfter = null,
                now = now,
                afterId = afterId,
                limit = BATCH_SIZE,
            )
        }, processor::noticeNoResponse)

    /** 신청 후 48시간 동안 응답이 없는 신청의 응답자에게 리마인드한다. @return 남긴 리마인드 수 */
    fun remindResponse(): Int =
        run("response-reminder", { now, afterId ->
            coffeeChatRequestReminderPersistencePort.findPendingCandidates(
                kind = CoffeeChatReminderKind.RESPONSE_REMINDER,
                requestedUntil = now.minus(CoffeeChatReminderPolicy.RESPONSE_REMINDER_AFTER),
                nudgedAfter = now.minus(CoffeeChatReminderPolicy.RESPONSE_REMINDER_QUIET_AFTER_NUDGE),
                now = now,
                afterId = afterId,
                limit = BATCH_SIZE,
            )
        }, processor::remindResponse)

    /**
     * 약속이 다가온 확정 신청의 두 당사자에게 전날·당일 리마인드를 남긴다.
     * 약속이 28시간 안에 있는 확정 신청을 읽고, 그 가운데 지금 보낼 리마인드가 있고 아직 기록이 없는 것만 처리기로 넘긴다.
     *
     * @return 실제로 남긴 리마인드 수(신청·종류 기준. 한 건이 두 당사자에게 간다). 시간 상한으로 시작하지 않은 것은 세지 않는다.
     */
    fun remindMeeting(): Int {
        val startedAt = clock.instant()
        var afterId: CoffeeChatRequestId? = null
        var processed = 0
        while (true) {
            if (!withinBudget(startedAt)) return stopped("meeting-reminder", processed)
            val now = clock.instant()
            val candidates =
                coffeeChatRequestReminderPersistencePort.findMeetingCandidates(
                    startAfter = now,
                    startUntil = now.plus(CoffeeChatReminderPolicy.MEETING_LOOKAHEAD),
                    afterId = afterId,
                    limit = BATCH_SIZE,
                )
            if (candidates.isEmpty()) break
            val recorded =
                coffeeChatRequestReminderPersistencePort
                    .findRecords(candidates.map { it.party.requestId })
                    .map { Triple(it.requestId, it.roundNo, it.kind) }
                    .toSet()
            for (candidate in candidates) {
                for (kind in CoffeeChatReminderKind.MEETING_KINDS) {
                    if (Triple(candidate.party.requestId, candidate.roundNo, kind) in recorded) continue
                    val due =
                        CoffeeChatReminderPolicy.isMeetingReminderDue(
                            kind = kind,
                            startAt = candidate.confirmedStartAt,
                            confirmedAt = candidate.confirmedAt,
                            now = now,
                        )
                    if (!due) continue
                    // 한 신청에 보낼 종류가 여럿이어도 종류마다 시작하기 직전에 확인한다.
                    if (!withinBudget(startedAt)) return stopped("meeting-reminder", processed)
                    processed += guarded("meeting-reminder", candidate.party) { processor.remindMeeting(it, kind) }
                }
            }
            afterId = candidates.last().party.requestId
            if (candidates.size < BATCH_SIZE) break
        }
        return processed
    }

    private fun run(
        job: String,
        find: (now: Instant, afterId: CoffeeChatRequestId?) -> List<CoffeeChatReminderCandidate>,
        process: (candidate: CoffeeChatReminderCandidate) -> Boolean,
    ): Int {
        val startedAt = clock.instant()
        var afterId: CoffeeChatRequestId? = null
        var processed = 0
        while (true) {
            if (!withinBudget(startedAt)) return stopped(job, processed)
            val now = clock.instant()
            val candidates = find(now, afterId)
            if (candidates.isEmpty()) break
            for (candidate in candidates) {
                if (!withinBudget(startedAt)) return stopped(job, processed)
                processed += guarded(job, candidate, process)
            }
            afterId = candidates.last().requestId
            if (candidates.size < BATCH_SIZE) break
        }
        return processed
    }

    /** 한 건의 실패가 나머지 처리를 막지 않게 한다. 실패한 신청은 다음 주기에 다시 대상이 된다. */
    private fun guarded(
        job: String,
        candidate: CoffeeChatReminderCandidate,
        process: (CoffeeChatReminderCandidate) -> Boolean,
    ): Int =
        try {
            if (process(candidate)) 1 else 0
        } catch (e: RuntimeException) {
            logger.error(e) { "coffee chat request schedule failed: job=$job, requestId=${candidate.requestId}" }
            0
        }

    /** 새 처리를 시작해도 되는지. 후보를 읽기 전과 한 건을 시작하기 직전에 본다. 처리 중인 한 건은 이 값과 무관하게 끝까지 간다. */
    private fun withinBudget(startedAt: Instant): Boolean = Duration.between(startedAt, clock.instant()) < TIME_BUDGET

    /**
     * 시간 상한 때문에 멈출 때 남긴다. 읽어 둔 후보를 남긴 경우와, 한 묶음을 다 처리했지만 다음 묶음을 읽지 못한 경우가 있다.
     * 시작하지 않은 신청은 건드리지 않았으므로 다음 주기에 다시 읽힌다.
     */
    private fun stopped(
        job: String,
        processed: Int,
    ): Int {
        logger.warn { "coffee chat request schedule stopped by time budget: job=$job, processed=$processed" }
        return processed
    }

    companion object {
        /** 후보를 한 번에 읽는 건수. */
        const val BATCH_SIZE = 100

        /**
         * 작업 하나가 한 번 실행에서 새 처리를 시작할 수 있는 시간. 시작한 지 이만큼 지나면 다음 후보 조회도 다음 한 건도 시작하지 않는다.
         * 처리 중인 한 건이 끝나는 시각을 보장하는 값은 아니다.
         */
        val TIME_BUDGET: Duration = Duration.ofSeconds(30)
    }
}
