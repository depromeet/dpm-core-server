package core.application.support

import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import core.domain.memberProfile.socialBadge.vo.SocialBadgeId
import java.util.concurrent.atomic.AtomicLong

class FakeSocialBadgePersistencePort : SocialBadgePersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<Long, SocialBadge>()

    @Synchronized
    override fun findAllByMemberId(memberId: MemberId): List<SocialBadge> =
        rows.values.filter { it.memberId == memberId }

    @Synchronized
    override fun findByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): SocialBadge? = rows.values.find { it.memberId == memberId && it.type == type }

    @Synchronized
    override fun replaceAll(
        memberId: MemberId,
        badges: List<SocialBadge>,
    ): List<SocialBadge> {
        rows.entries.removeIf { it.value.memberId == memberId }
        return badges.map { badge ->
            val id = sequence.incrementAndGet()
            val persisted =
                SocialBadge(
                    id = SocialBadgeId(id),
                    memberId = badge.memberId,
                    type = badge.type,
                    url = badge.url,
                )
            rows[id] = persisted
            persisted
        }
    }

    @Synchronized
    override fun deleteByMemberIdAndType(
        memberId: MemberId,
        type: SocialBadgeType,
    ): Int {
        val key =
            rows.entries.find { it.value.memberId == memberId && it.value.type == type }?.key
                ?: return 0
        rows.remove(key)
        return 1
    }

    @Synchronized
    fun all(): List<SocialBadge> = rows.values.toList()
}
