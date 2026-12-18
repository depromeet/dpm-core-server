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
        jpaRepository.findAllByMemberIdOrderBySocialBadgeIdAsc(memberId.value).map { it.toDomain() }

    override fun findByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): SocialBadge? = jpaRepository.findByMemberIdAndType(memberId.value, type)?.toDomain()

    @Transactional
    override fun replaceAll(
        memberId: MemberId,
        badges: List<SocialBadge>,
    ): List<SocialBadge> {
        // saveAll 이 리스트 순서대로 insert 를 수행해 auto-increment PK 가 리스트 순서로 할당된다.
        // GET 은 social_badge_id ASC 로 정렬하므로 유저가 PUT 한 리스트 순서가 그대로 응답 순서가 된다.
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
