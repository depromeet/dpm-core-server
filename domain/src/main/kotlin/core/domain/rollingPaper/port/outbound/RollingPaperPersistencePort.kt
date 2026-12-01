package core.domain.rollingPaper.port.outbound

import core.domain.rollingPaper.aggregate.RollingPaper

/**
 * 롤링페이퍼 영속성 포트(골격).
 * 조회·집계 메서드는 해당 API 이슈에서 필요에 맞춰 추가한다. 모든 조회는 삭제되지 않은 글(`deletedAt IS NULL`)만 다룬다.
 */
interface RollingPaperPersistencePort {
    fun save(rollingPaper: RollingPaper): RollingPaper

    /** 중복 전송 선조회. 정상적인 재요청에서 DB 오류 로그가 쌓이지 않도록 저장 전에 먼저 거른다. */
    fun existsBySenderIdAndRequestKey(
        senderId: Long,
        requestKey: String,
    ): Boolean

    fun findByIdOrNull(id: Long): RollingPaper?

    /** 두 사람 사이(양방향) 가장 최근 1건. 답장 판정용. created_at 동률이면 id 로 2차 정렬한다. */
    fun findLatestBetween(
        memberAId: Long,
        memberBId: Long,
    ): RollingPaper?

    /**
     * 발신자가 보낸 롤페의 수신자 id 집합(삭제·숨김 `deleted_at IS NULL` 제외).
     * 받는 사람 목록의 alreadyWritten 을 한 번에 계산하는 용도(수신자별 개별 조회 N+1 방지).
     */
    fun findWrittenReceiverIds(senderId: Long): Set<Long>
}
