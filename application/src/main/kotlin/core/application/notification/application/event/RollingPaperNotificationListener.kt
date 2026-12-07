package core.application.notification.application.event

import core.application.notification.application.service.AbsenceReasonPushService
import core.domain.member.vo.MemberId
import core.domain.notification.enums.NotificationMessageType
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 롤링페이퍼 도착·답장 푸시(#771).
 *
 * 작성이 커밋된 뒤([TransactionPhase.AFTER_COMMIT])에만, 받는 사람이 **회원이고 현재 기수 디퍼**일 때 1건 발송한다
 * (외부인·비디퍼 미발송). 롤백되면 이벤트가 전달되지 않아 발송도 되지 않는다.
 * 답장 여부는 [RollingPaperWrittenEvent.replyToId] 유무로만 판단한다.
 * 발송은 결석 사유서 발송 로직([AbsenceReasonPushService] — 공유 기기 제외·불확실한 재전송 없음)을 범용 발송으로 재사용한다.
 * 리스너 안의 예외(디퍼 확인·토큰 조회 등)는 밖으로 내보내지 않고 로그만 남긴다(작성 결과에 영향 없음).
 */
@Component
class RollingPaperNotificationListener(
    private val recipients: RollingPaperRecipientPersistencePort,
    private val pushes: AbsenceReasonPushService,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onWritten(event: RollingPaperWrittenEvent) {
        val receiverMemberId = event.receiverMemberId ?: return
        try {
            if (!recipients.isRecipient(MemberId(receiverMemberId), event.cohortId)) return
            val type =
                if (event.replyToId != null) {
                    NotificationMessageType.ROLLING_PAPER_REPLIED
                } else {
                    NotificationMessageType.ROLLING_PAPER_RECEIVED
                }
            pushes.send(
                recipients = listOf(MemberId(receiverMemberId)),
                type = type,
                variables = emptyMap(),
                data = mapOf("rollingPaperId" to event.rollingPaperId),
            )
        } catch (e: Exception) {
            logger.warn(
                "rolling paper push 실패: rollingPaperId={}, receiverMemberId={}",
                event.rollingPaperId,
                receiverMemberId,
                e,
            )
        }
    }
}
