package core.persistence.memberProfile.repository

import core.entity.memberProfile.BusinessCardInterestEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface BusinessCardInterestJpaRepository : JpaRepository<BusinessCardInterestEntity, Long> {
    fun findAllByBusinessCardIdOrderByDisplayOrderAsc(businessCardId: Long): List<BusinessCardInterestEntity>

    @Modifying(flushAutomatically = true)
    @Query("delete from BusinessCardInterestEntity i where i.businessCardId = :businessCardId")
    fun deleteAllByBusinessCardId(
        @Param("businessCardId") businessCardId: Long,
    ): Int
}
