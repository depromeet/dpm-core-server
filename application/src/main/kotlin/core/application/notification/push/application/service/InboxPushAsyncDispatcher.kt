package core.application.notification.push.application.service

import core.domain.notification.push.vo.InboxPushDeliveryId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component

/** 커밋 직후의 발송 시도를 요청 스레드 밖에서 실행한다. 처리 경로는 복구 주기와 같다. */
@Component
class InboxPushAsyncDispatcher(
    private val processor: InboxPushDeliveryProcessor,
) {
    private val logger = KotlinLogging.logger { }

    @Async
    fun dispatch(ids: List<InboxPushDeliveryId>) {
        ids.forEach { id ->
            try {
                processor.process(id)
            } catch (e: RuntimeException) {
                logger.warn(e) { "inbox push immediate attempt failed, recovery will retry: deliveryId=$id" }
            }
        }
    }
}
