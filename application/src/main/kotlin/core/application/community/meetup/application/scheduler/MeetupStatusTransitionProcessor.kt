package core.application.community.meetup.application.scheduler

import core.domain.community.meetup.port.outbound.MeetupPersistencePort
import core.domain.community.meetup.vo.MeetupId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 모임 1건의 상태 전환(CLOSED) 처리 단위.
 *
 * - `MeetupStatusTransitionScheduler` 에서 후보 id 를 받아 건별로 호출된다.
 * - 각 호출을 `REQUIRES_NEW` 로 격리해 한 건이 실패해도 다른 모임의 처리에 영향 없음.
 * - 비관적 락으로 재조회해 다른 트랜잭션과의 경합을 피한다.
 * - 별도 Component 로 분리한 이유: 같은 bean 내부 호출은 Spring 프록시를 우회해 트랜잭션 전파가 적용되지 않기 때문.
 */
@Component
class MeetupStatusTransitionProcessor(
    private val meetupPersistencePort: MeetupPersistencePort,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun processClose(meetupId: MeetupId) {
        val meetup = meetupPersistencePort.findByIdForUpdate(meetupId) ?: return
        // 다른 트랜잭션이 이미 상태를 바꿨을 수도 있으므로 현재 상태로 close() 호출을 결정.
        if (meetup.status.isTerminated()) return
        meetup.close()
        meetupPersistencePort.save(meetup)
        logger.info("meetup closed: meetupId={}", meetupId.value)
    }
}
