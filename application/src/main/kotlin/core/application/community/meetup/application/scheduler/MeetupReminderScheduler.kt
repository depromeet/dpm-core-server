package core.application.community.meetup.application.scheduler

import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime

/**
 * 시작 1시간 전 리마인드 스케줄러.
 *
 * - 매 5분마다 실행.
 * - meet_at 이 [now + 55분, now + 65분] 사이이고 status ∈ (OPEN, FULL) 이며 reminder_sent_at 이 NULL 인
 *   모임을 찾아 건별로 [MeetupReminderProcessor] 에 위임한다.
 * - 스케줄러 자체는 트랜잭션 없이 후보 조회만 수행. Processor 가 각 건을 REQUIRES_NEW 로 격리 처리해
 *   한 건 실패가 다른 건에 영향을 주지 않는다.
 * - 다중 노드 중복 발송 방지는 processor 내부의 조건부 UPDATE(`tryMarkReminderSent`)로 보장한다.
 * - 리마인드는 1회 한정(비즈니스 요구사항) — 발송 실패 시 재시도하지 않는다.
 */
@Component
class MeetupReminderScheduler(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val processor: MeetupReminderProcessor,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = CRON_EXPRESSION)
    fun run() {
        val now = LocalDateTime.now(clock)
        val from = now.plusMinutes(REMINDER_WINDOW_FROM_MINUTES)
        val to = now.plusMinutes(REMINDER_WINDOW_TO_MINUTES)
        val candidateIds =
            meetupPersistencePort.findDueForReminder(
                from = from,
                to = to,
                liveStatuses = LIVE_STATUSES,
            ).mapNotNull { it.id }

        if (candidateIds.isEmpty()) return

        logger.info("meetup reminder scheduler: candidates={}", candidateIds.size)
        candidateIds.forEach { meetupId ->
            runCatching { processor.processReminder(meetupId, now) }
                .onFailure { throwable ->
                    logger.error(
                        "meetup reminder processing failed: meetupId={}",
                        meetupId.value,
                        throwable,
                    )
                }
        }
    }

    companion object {
        /** 매 5분마다 실행. */
        private const val CRON_EXPRESSION = "0 */5 * * * *"

        /**
         * "1시간 전" 의미를 반영한 좁은 창.
         * 스케줄 간격(5분) 지터(jitter)를 고려해 55~65분 사이의 모임을 대상으로 한다.
         */
        private const val REMINDER_WINDOW_FROM_MINUTES = 55L
        private const val REMINDER_WINDOW_TO_MINUTES = 65L

        private val LIVE_STATUSES: Set<MeetupStatus> = setOf(MeetupStatus.OPEN, MeetupStatus.FULL)
    }
}
