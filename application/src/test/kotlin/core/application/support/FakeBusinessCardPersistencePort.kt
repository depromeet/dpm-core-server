package core.application.support

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.domain.memberProfile.businessCard.vo.BusinessCardId
import java.util.concurrent.atomic.AtomicLong

/**
 * 회원당 명함 1개를 메모리에 보관한다. 동시 저장 직렬화(회원 행 잠금)와 유니크 제약은
 * BusinessCardMySqlIntegrationTest 에서 실제 MySQL 로 검증한다.
 */
class FakeBusinessCardPersistencePort(
    private val onSave: (MemberId) -> Unit = {},
) : BusinessCardPersistencePort {
    private val sequence = AtomicLong(0)
    private val rows = linkedMapOf<MemberId, BusinessCard>()

    @Synchronized
    override fun findByMemberId(memberId: MemberId): BusinessCard? = rows[memberId]

    @Synchronized
    override fun save(card: BusinessCard): BusinessCard {
        onSave(card.memberId)
        val existing = rows[card.memberId]
        val id = existing?.id ?: BusinessCardId(sequence.incrementAndGet())
        val persisted =
            BusinessCard(
                id = id,
                memberId = card.memberId,
                affiliationType = card.affiliationType,
                affiliationName = card.affiliationName,
                introduction = card.introduction,
                interests = card.interests.toList(),
                isPublic = existing?.isPublic ?: card.isPublic,
            )
        rows[card.memberId] = persisted
        return persisted
    }

    @Synchronized
    override fun changeVisibility(
        memberId: MemberId,
        isPublic: Boolean,
    ): BusinessCard? {
        val card = rows[memberId] ?: return null
        val changed =
            BusinessCard(
                id = card.id,
                memberId = card.memberId,
                affiliationType = card.affiliationType,
                affiliationName = card.affiliationName,
                introduction = card.introduction,
                interests = card.interests,
                isPublic = isPublic,
            )
        rows[memberId] = changed
        return changed
    }

    @Synchronized
    fun all(): List<BusinessCard> = rows.values.toList()
}
