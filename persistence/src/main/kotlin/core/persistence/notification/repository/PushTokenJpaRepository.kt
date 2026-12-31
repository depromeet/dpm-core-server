package core.persistence.notification.repository

import core.entity.notification.NotificationTokenEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface PushTokenJpaRepository : JpaRepository<NotificationTokenEntity, Long> {
    fun findByMemberId(memberId: Long): List<NotificationTokenEntity>

    fun findByMemberIdAndToken(
        memberId: Long,
        token: String,
    ): NotificationTokenEntity?

    fun deleteByToken(token: String)

    /** 같은 token 이지만 memberId 가 다른 행을 지운다(한 기기 = 마지막 로그인 계정). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from NotificationTokenEntity t where t.token = :token and t.memberId <> :memberId")
    fun deleteByTokenAndMemberIdNot(
        @Param("token") token: String,
        @Param("memberId") memberId: Long,
    )

    /** 등록 행 ID 와 주인이 모두 맞는 행만 지운다. 조회 없이 삭제 한 문장으로 실행한다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from NotificationTokenEntity t where t.id = :id and t.memberId = :memberId")
    fun deleteByIdAndMemberId(
        @Param("id") id: Long,
        @Param("memberId") memberId: Long,
    ): Int

    fun deleteByMemberId(memberId: Long)

    fun deleteByMemberIdAndToken(
        memberId: Long,
        token: String,
    )

    @Query(
        """select distinct t.token from NotificationTokenEntity t where t.memberId in :memberIds
        and not exists (select o.id from NotificationTokenEntity o
            where o.token = t.token and o.memberId not in :memberIds)""",
    )
    fun findTokensForRecipients(
        @Param("memberIds") memberIds: List<Long>,
    ): List<String>

    fun findByMemberIdIn(memberIds: List<Long>): List<NotificationTokenEntity>
}
