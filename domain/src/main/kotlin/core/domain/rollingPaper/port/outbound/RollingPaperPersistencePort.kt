package core.domain.rollingPaper.port.outbound

import core.domain.rollingPaper.aggregate.RollingPaper

/**
 * 롤링페이퍼 영속성 포트(골격).
 * 조회·집계 메서드는 해당 API 이슈에서 필요에 맞춰 추가한다. 모든 조회는 삭제되지 않은 글(`deletedAt IS NULL`)만 다룬다.
 */
interface RollingPaperPersistencePort {
    fun save(rollingPaper: RollingPaper): RollingPaper

    fun findByIdOrNull(id: Long): RollingPaper?

    /** 두 사람 사이(양방향) 가장 최근 1건. 답장 판정용. created_at 동률이면 id 로 2차 정렬한다. */
    fun findLatestBetween(
        memberAId: Long,
        memberBId: Long,
    ): RollingPaper?
}
