package core.application.community.meetup.application.scheduler

import core.domain.community.meetup.enums.MeetupStatus
import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime

/**
 * 모임 종료(CLOSED) 전환 스케줄러.
 *
 * - 매 10분마다 실행.
 * - meet_at 이 과거(≤ now) 이고 status 가 OPEN/FULL 인 모임을 CLOSED 로 전환한다.
 * - 스케줄러 자체는 트랜잭션 없이 후보 조회만 수행. Processor 가 각 건을 REQUIRES_NEW 로 격리 처리해
 *   한 건 실패가 다른 건에 영향을 주지 않는다.
 * - CLOSED 전환 알림은 요구사항에 없으므로 발송하지 않는다.
 */
@Component
class MeetupStatusTransitionScheduler(
    private val meetupPersistencePort: MeetupPersistencePort,
    private val processor: MeetupStatusTransitionProcessor,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = CRON_EXPRESSION)
    fun run() {
        val now = LocalDateTime.now(clock)
        val candidateIds =
            meetupPersistencePort.findDueForClose(now = now, liveStatuses = LIVE_STATUSES)
                .mapNotNull { it.id }

        if (candidateIds.isEmpty()) return

        logger.info("meetup status transition scheduler: closing={}", candidateIds.size)
        candidateIds.forEach { meetupId ->
            runCatching { processor.processClose(meetupId) }
                .onFailure { throwable ->
                    logger.error(
                        "meetup status transition failed: meetupId={}",
                        meetupId.value,
                        throwable,
                    )
                }
        }
    }

    companion object {
        /** 매 10분마다 실행. */
        private const val CRON_EXPRESSION = "0 */10 * * * *"

        private val LIVE_STATUSES: Set<MeetupStatus> = setOf(MeetupStatus.OPEN, MeetupStatus.FULL)
    }
}
