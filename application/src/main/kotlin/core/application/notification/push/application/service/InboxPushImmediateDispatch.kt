package core.application.notification.push.application.service

import core.domain.notification.push.vo.InboxPushDeliveryId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 진행 중인 트랜잭션이 커밋된 뒤에 발송 작업을 한 번 시도하도록 예약한다. */
fun interface InboxPushImmediateDispatch {
    fun afterCommit(ids: List<InboxPushDeliveryId>)
}

/**
 * 커밋이 끝난 뒤 다른 스레드에서 발송을 시작한다. 롤백되면 아무것도 하지 않는다.
 *
 * 여기서 실패해도(실행기 포화, 프로세스 중단) 호출한 쪽의 커밋에는 영향을 주지 않는다.
 * 작업은 이미 DB 에 저장돼 있어 복구 주기가 이어서 처리한다.
 */
@Component
class InboxPushAfterCommitDispatcher(
    private val asyncDispatcher: InboxPushAsyncDispatcher,
) : InboxPushImmediateDispatch {
    private val logger = KotlinLogging.logger { }

    override fun afterCommit(ids: List<InboxPushDeliveryId>) {
        check(TransactionSynchronizationManager.isSynchronizationActive()) {
            "Immediate push dispatch requires an active transaction"
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() {
                    // afterCommit 에서 던진 예외는 이미 커밋한 호출자에게 전파되므로 여기서 모두 막는다.
                    try {
                        asyncDispatcher.dispatch(ids)
                    } catch (e: RuntimeException) {
                        logger.warn(
                            e,
                        ) { "inbox push immediate dispatch failed, recovery will retry: count=${ids.size}" }
                    }
                }
            },
        )
    }
}
