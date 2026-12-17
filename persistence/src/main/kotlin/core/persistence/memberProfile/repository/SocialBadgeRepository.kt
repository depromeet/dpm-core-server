package core.persistence.memberProfile.repository

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import core.entity.memberProfile.SocialBadgeEntity
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
@Transactional(readOnly = true)
class SocialBadgeRepository(
    private val jpaRepository: SocialBadgeJpaRepository,
) : SocialBadgePersistencePort {
    override fun findAllByMemberId(memberId: MemberId): List<SocialBadge> =
        jpaRepository.findAllByMemberId(memberId.value).map { it.toDomain() }

    override fun findByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): SocialBadge? = jpaRepository.findByMemberIdAndType(memberId.value, type)?.toDomain()

    @Transactional
    override fun replaceAll(
        memberId: MemberId,
        badges: List<SocialBadge>,
    ): List<SocialBadge> {
        // UNIQUE(member_id, type) 때문에 같은 트랜잭션에서 삭제 후 삽입할 때 삭제가 먼저 flush 되지 않으면
        // 제약 위반이 날 수 있다. 명시적 flush 로 순서를 보장한다.
        jpaRepository.deleteAllByMemberId(memberId.value)
        jpaRepository.flush()
        if (badges.isEmpty()) return emptyList()
        val saved = jpaRepository.saveAll(badges.map { SocialBadgeEntity.from(it) })
        return saved.map { it.toDomain() }
    }

    @Transactional
    override fun deleteByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): Int = jpaRepository.deleteByMemberIdAndType(memberId.value, type).toInt()
}
