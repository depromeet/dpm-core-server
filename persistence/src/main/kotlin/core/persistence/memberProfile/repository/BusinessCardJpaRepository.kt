package core.persistence.memberProfile.repository

import core.entity.memberProfile.BusinessCardEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface BusinessCardJpaRepository : JpaRepository<BusinessCardEntity, Long> {
    fun findByMemberId(memberId: Long): BusinessCardEntity?

    /**
     * 저장용 잠금 조회(SELECT ... FOR UPDATE). 잠금 조회는 트랜잭션 스냅샷이 아니라 최신 커밋을 읽으므로,
     * 앞선 저장 요청이 방금 만든 명함도 보인다. 호출 측 트랜잭션 안에서만 의미가 있다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from BusinessCardEntity c where c.memberId = :memberId")
    fun findLockedByMemberId(
        @Param("memberId") memberId: Long,
    ): BusinessCardEntity?
}
