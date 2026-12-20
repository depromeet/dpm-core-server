package core.persistence.rollingPaper.repository

import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.entity.rollingPaper.RollingPaperGiftEntity
import org.springframework.stereotype.Repository

@Repository
class RollingPaperGiftRepository(
    private val rollingPaperGiftJpaRepository: RollingPaperGiftJpaRepository,
) : RollingPaperGiftPersistencePort {
    /**
     * INSERT·UPDATE 공용. IDENTITY PK 라 신규 저장은 save 시점에 INSERT 가 즉시 실행되어
     * UNIQUE(sender_id, request_key)·UNIQUE(token) 충돌이 이 호출 안에서 잡힌다(서비스가 멱등 재조회로 처리).
     */
    override fun save(gift: RollingPaperGift): RollingPaperGift =
        rollingPaperGiftJpaRepository.save(RollingPaperGiftEntity.from(gift)).toDomain()

    override fun findBySenderIdAndRequestKey(
        senderParticipantId: Long,
        requestKey: String,
    ): RollingPaperGift? =
        rollingPaperGiftJpaRepository.findBySenderIdAndRequestKey(
            senderParticipantId,
            requestKey,
        )?.toDomain()

    override fun findByToken(token: String): RollingPaperGift? =
        rollingPaperGiftJpaRepository.findByToken(
            token,
        )?.toDomain()

    override fun findByTokenForUpdate(token: String): RollingPaperGift? =
        rollingPaperGiftJpaRepository.findLockedByToken(
            token,
        )?.toDomain()

    override fun findByIdForUpdate(giftId: Long): RollingPaperGift? =
        rollingPaperGiftJpaRepository.findLockedById(
            giftId,
        )?.toDomain()

    override fun findSentByParticipant(
        senderParticipantId: Long,
        cohortId: Long,
    ): List<RollingPaperGift> =
        rollingPaperGiftJpaRepository
            .findBySenderIdAndCohortIdAndStatusAndHiddenAtIsNullOrderByCreatedAtDescIdDesc(
                senderParticipantId,
                cohortId,
                RollingPaperGiftStatus.SENT.name,
            ).map { it.toDomain() }

    override fun findClaimedRollingPaperIdsIn(rollingPaperIds: Set<Long>): Set<Long> =
        if (rollingPaperIds.isEmpty()) {
            emptySet()
        } else {
            rollingPaperGiftJpaRepository.findClaimedRollingPaperIdsIn(rollingPaperIds).toSet()
        }
}
