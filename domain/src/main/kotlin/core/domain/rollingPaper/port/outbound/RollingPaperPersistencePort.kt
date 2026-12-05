package core.domain.rollingPaper.port.outbound

import core.domain.rollingPaper.aggregate.RollingPaper

/**
 * 롤링페이퍼 영속성 포트.
 * sender_id·receiver_id 는 참여자 id 다. 모든 조회는 삭제되지 않은 글(`deletedAt IS NULL`)만 다룬다.
 */
interface RollingPaperPersistencePort {
    fun save(rollingPaper: RollingPaper): RollingPaper

    /**
     * 중복 전송 선조회. 정상적인 재요청에서 DB 오류 로그가 쌓이지 않도록 저장 전에 먼저 거른다.
     * [senderParticipantId] 는 보낸 참여자 id.
     */
    fun existsBySenderIdAndRequestKey(
        senderParticipantId: Long,
        requestKey: String,
    ): Boolean

    /** 삭제되지 않은 글 단건 조회(답장 대상 확인용). */
    fun findByIdOrNull(id: Long): RollingPaper?

    /**
     * 보낸 참여자([senderParticipantId])가 쓴(숨김 `deleted_at IS NULL` 제외) 롤페의 **받는 회원 id** 집합.
     * 받는 사람 목록(#770)의 alreadyWritten 계산용(수신자별 개별 조회 N+1 방지).
     * 받는 참여자가 외부인이면 회원 id 가 없어 집합에서 자연히 빠진다.
     */
    fun findWrittenReceiverMemberIds(senderParticipantId: Long): Set<Long>
}
