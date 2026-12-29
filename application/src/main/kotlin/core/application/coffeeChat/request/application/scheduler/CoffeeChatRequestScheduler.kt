package core.application.coffeeChat.request.application.scheduler

import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 커피챗 신청의 주기 작업을 5분마다 차례로 실행한다: 만료 전환 → 24시간 무응답 안내 → 48시간 자동 응답 리마인드 → 만남 리마인드.
 *
 * 앞 실행이 끝난 뒤부터 주기를 센다(fixedDelay). 그래서 안내와 리마인드는 정해진 시각보다 최대 한 주기 늦을 수 있고,
 * 만료된 신청의 저장된 상태도 그만큼 늦게 바뀐다(그 사이에도 조회와 응답은 기한으로 만료를 판정한다).
 * 한 작업이 실패해도 나머지 작업은 실행한다. 인스턴스가 여럿이거나 실행이 겹쳐도 건별 잠금과 처리 기록으로 한 번만 처리된다.
 * 처리할 신청이 없으면 작업마다 인덱스 조회 한 번으로 끝난다.
 */
@Component
class CoffeeChatRequestScheduler(
    private val coffeeChatRequestScheduleService: CoffeeChatRequestScheduleService,
) {
    private val logger = KotlinLogging.logger { }

    @Scheduled(
        fixedDelayString = "\${coffee-chat.request-schedule.interval-ms:$INTERVAL_MS}",
        initialDelayString = "\${coffee-chat.request-schedule.interval-ms:$INTERVAL_MS}",
    )
    fun run() {
        runJob("expire") { coffeeChatRequestScheduleService.expireOverdue() }
        runJob("no-response-notice") { coffeeChatRequestScheduleService.noticeNoResponse() }
        runJob("response-reminder") { coffeeChatRequestScheduleService.remindResponse() }
        runJob("meeting-reminder") { coffeeChatRequestScheduleService.remindMeeting() }
    }

    private fun runJob(
        name: String,
        job: () -> Int,
    ) {
        try {
            val processed = job()
            if (processed > 0) {
                logger.info { "coffee chat request schedule processed: job=$name, count=$processed" }
            }
        } catch (e: Exception) {
            logger.error(e) { "coffee chat request schedule failed: job=$name" }
        }
    }

    companion object {
        private const val INTERVAL_MS = 300_000L
    }
}
