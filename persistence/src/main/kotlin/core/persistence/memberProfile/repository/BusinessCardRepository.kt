package core.persistence.memberProfile.repository

import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.entity.memberProfile.BusinessCardEntity
import core.entity.memberProfile.BusinessCardInterestEntity
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
@Transactional(readOnly = true)
class BusinessCardRepository(
    private val cardJpaRepository: BusinessCardJpaRepository,
    private val interestJpaRepository: BusinessCardInterestJpaRepository,
) : BusinessCardPersistencePort {
    override fun findByMemberId(memberId: MemberId): BusinessCard? {
        val card = cardJpaRepository.findByMemberId(memberId.value) ?: return null
        return card.toDomain(interestNames(card.id))
    }

    /**
     * 호출 측이 같은 트랜잭션에서 회원 행을 먼저 잠근 상태여야 한다. 그 잠금이 같은 회원의 저장을 한 줄로 세워,
     * 명함이 없을 때 두 요청이 함께 INSERT 해 유니크 충돌이나 교착이 나는 것을 막고 관심사 삭제·삽입이 섞이지 않게 한다.
     *
     * 1) 명함은 잠금 조회로 읽는다. 일반 조회는 트랜잭션 스냅샷을 읽어, 회원 행 잠금을 기다리는 사이 앞선 요청이 만든
     *    명함을 못 보고 다시 INSERT 할 수 있다.
     * 2) 관심사는 전부 지우고 입력 순서(display_order)대로 다시 넣는다.
     *
     * 호출 측 트랜잭션은 READ_COMMITTED 여야 한다. REPEATABLE READ 에서는 1)·2) 가 갭 잠금을 걸어
     * 서로 다른 회원의 최초 저장끼리 교착이 날 수 있다(결과가 틀어지지는 않고 한쪽 요청이 실패한다).
     */
    @Transactional
    override fun save(card: BusinessCard): BusinessCard {
        val memberId = card.memberId.value
        val now = Instant.now()
        val entity =
            cardJpaRepository.findLockedByMemberId(memberId)?.also { it.update(card, now) }
                ?: cardJpaRepository.saveAndFlush(BusinessCardEntity.from(card, now))
        val cardId = entity.id
        val domain = entity.toDomain(card.interests)
        // 유니크(business_card_id, display_order) 충돌이 없도록 삭제를 먼저 DB 에 반영한 뒤 다시 넣는다.
        interestJpaRepository.deleteAllByBusinessCardId(cardId)
        interestJpaRepository.saveAll(
            card.interests.mapIndexed { index, name ->
                BusinessCardInterestEntity(businessCardId = cardId, displayOrder = index, name = name)
            },
        )
        return domain
    }

    @Transactional
    override fun changeVisibility(
        memberId: MemberId,
        isPublic: Boolean,
    ): BusinessCard? {
        val entity = cardJpaRepository.findLockedByMemberId(memberId.value) ?: return null
        if (entity.isPublic != isPublic) entity.changeVisibility(isPublic, Instant.now())
        return entity.toDomain(interestNames(entity.id))
    }

    private fun interestNames(cardId: Long): List<String> =
        interestJpaRepository.findAllByBusinessCardIdOrderByDisplayOrderAsc(cardId).map { it.name }
}
