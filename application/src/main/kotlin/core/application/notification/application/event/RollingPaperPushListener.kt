package core.application.notification.application.event

import core.application.notification.application.service.AbsenceReasonPushService
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.application.service.TeamNudgeService
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock

/**
 * 롤링페이퍼 작성 커밋 후 푸시를 보낸다. 같은 글에서 나오는 두 알림을
 * 한 리스너(@Async + AFTER_COMMIT)에서 **① 도착·답장(#771) → ② 팀 격려(#773)** 순서로 실행한다.
 *
 * 두 알림을 한 리스너로 합친 이유: 과거엔 알림마다 @Async 리스너가 따로 있어 공유 스레드풀에서 동시에 떠서
 * "도착"과 "격려"의 발송 순서가 보장되지 않았다. 이제 한 스레드에서 순서대로 호출한다.
 * **단, 서버가 보내는 순서(① → ②)만 보장하며 Expo/APNs/FCM 단계의 기기 도착 순서까지 보장하지는 않는다.**
 *
 * - ①·②는 각각 독립 try/catch 로 감싼다. ①이 실패해도 ②는 반드시 실행된다(작성 결과에도 영향 없음 — 예외는 로그만).
 * - 이벤트 기간(OPEN) 가드는 ②(격려)에만 적용한다. ①(도착·답장)은 기간과 무관하게 보낸다.
 * - ① 도착·답장: 받는 사람이 **회원이고 현재 기수 디퍼**일 때만 1건(외부인·비디퍼 미발송). 답장 여부는 [RollingPaperWrittenEvent.replyToId] 로 판단.
 * - ② 팀 격려: 판정·발송은 [TeamNudgeService] 가 한다(외부인·비디퍼 제외, 같은 팀원에게 쓴 첫 글, 절반 올림, 팀당 1회).
 * - 발송은 결석 사유서 발송 로직([AbsenceReasonPushService] — 공유 기기 제외·불확실한 재전송 없음)을 범용 발송으로 재사용한다.
 */
@Component
class RollingPaperPushListener(
    private val recipients: RollingPaperRecipientPersistencePort,
    private val pushes: AbsenceReasonPushService,
    private val teamNudgeService: TeamNudgeService,
    private val eventProperties: RollingPaperEventProperties,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onWritten(event: RollingPaperWrittenEvent) {
        sendArrival(event) // ① 도착·답장 (기간 무관)
        sendTeamNudge(event) // ② 팀 격려 (OPEN 기간에만)
    }

    /**
     * ① 도착·답장 푸시. 받는 사람이 회원·현재 기수 디퍼일 때만 발송한다. 예외는 밖으로 내보내지 않는다.
     * '롤페와 함께 초대장' 받기로 생긴 글([RollingPaperWrittenEvent.fromGift])은 받는 사람이 직접 받기 동작을 한 것이라 도착 푸시를 보내지 않는다.
     */
    private fun sendArrival(event: RollingPaperWrittenEvent) {
        if (event.fromGift) {
            logger.info("rolling paper arrival push skipped (fromGift) rollingPaperId={}", event.rollingPaperId)
            return
        }
        val receiverMemberId = event.receiverMemberId ?: return
        try {
            if (!recipients.isRecipient(MemberId(receiverMemberId), event.cohortId)) return
            val type =
                if (event.replyToId != null) {
                    NotificationMessageType.ROLLING_PAPER_REPLIED
                } else {
                    NotificationMessageType.ROLLING_PAPER_RECEIVED
                }
            logger.info("rolling paper arrival push rollingPaperId={} type={}", event.rollingPaperId, type.name)
            pushes.send(
                recipients = listOf(MemberId(receiverMemberId)),
                type = type,
                variables = emptyMap(),
                data = mapOf("rollingPaperId" to event.rollingPaperId),
            )
        } catch (e: Exception) {
            logger.warn(
                "rolling paper arrival push 실패: rollingPaperId={}, receiverMemberId={}",
                event.rollingPaperId,
                receiverMemberId,
                e,
            )
        }
    }

    /** ② 팀 격려 푸시. 이벤트 기간(OPEN) 안에서만 판정한다. 예외는 밖으로 내보내지 않는다(①의 성공·실패와 무관). */
    private fun sendTeamNudge(event: RollingPaperWrittenEvent) {
        try {
            if (!eventProperties.period.isOpenAt(clock.instant())) return // 이벤트 기간 밖
            teamNudgeService.handleWritten(event)
        } catch (e: Exception) {
            logger.warn("team nudge push 실패: rollingPaperId={}", event.rollingPaperId, e)
        }
    }
}
