package core.persistence.coffeeChat.setting.repository

import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.entity.coffeeChat.setting.CoffeeChatAvailableTimeEntity
import core.entity.coffeeChat.setting.CoffeeChatSettingEntity
import core.persistence.member.repository.currentCohortActiveMemberCondition
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_SETTINGS
import org.jooq.dsl.tables.references.MEMBERS
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/**
 * 커피챗 설정 저장소. 설정과 가능한 시간 줄의 저장·복원은 JPA 로, 회원 자격과 묶어 읽는 열림 여부는 jOOQ 로 처리한다.
 *
 * 열림 여부 조회는 디퍼 프로필 카드·롤링페이퍼와 같은 [currentCohortActiveMemberCondition] 을 한 쿼리에 함께 건다.
 * jOOQ 조회는 영속성 컨텍스트를 거치지 않으므로, 쓰기 메서드는 끝에서 flush 해 같은 트랜잭션의 뒤따르는 조회가 방금 쓴 값을 보게 한다.
 */
@Repository
@Transactional(readOnly = true)
class CoffeeChatSettingRepository(
    private val settingJpaRepository: CoffeeChatSettingJpaRepository,
    private val availableTimeJpaRepository: CoffeeChatAvailableTimeJpaRepository,
    private val dsl: DSLContext,
) : CoffeeChatSettingPersistencePort {
    override fun findByMemberIdAndCohortId(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting? {
        val setting = settingJpaRepository.findByMemberIdAndCohortId(memberId.value, cohortId.value) ?: return null
        val availableTimes =
            availableTimeJpaRepository
                .findAllBySettingIdOrderBySortOrderAscIdAsc(setting.id)
                .map { it.toDomain() }
        return CoffeeChatSetting.restore(memberId, cohortId, setting.isOpen, availableTimes)
    }

    @Transactional
    override fun saveOpen(
        memberId: MemberId,
        cohortId: CohortId,
        isOpen: Boolean,
    ) {
        upsertSetting(memberId, cohortId, isOpen)
        settingJpaRepository.flush()
    }

    @Transactional
    override fun save(setting: CoffeeChatSetting) {
        val settingId = upsertSetting(setting.memberId, setting.cohortId, setting.isOpen).id
        // 기존 줄은 읽어 온 뒤 PK 로 하나씩 지운다. 설정 ID 조건으로 한 번에 지우면 보조 인덱스 범위에 잠금이 걸려
        // 다른 회원의 동시 저장과 서로 기다릴 수 있다.
        availableTimeJpaRepository.deleteAll(
            availableTimeJpaRepository.findAllBySettingIdOrderBySortOrderAscIdAsc(settingId),
        )
        availableTimeJpaRepository.flush()
        availableTimeJpaRepository.saveAll(
            setting.availableTimes.mapIndexed { index, time ->
                CoffeeChatAvailableTimeEntity.from(settingId = settingId, sortOrder = index, domain = time)
            },
        )
        availableTimeJpaRepository.flush()
    }

    override fun isOpen(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean = findOpenMemberIds(listOf(memberId), cohortId).isNotEmpty()

    override fun findOpenMemberIds(
        memberIds: Collection<MemberId>,
        cohortId: CohortId,
    ): Set<MemberId> {
        if (memberIds.isEmpty()) return emptySet()
        return dsl
            .select(MEMBERS.MEMBER_ID)
            .from(MEMBERS)
            .join(COFFEE_CHAT_SETTINGS)
            .on(COFFEE_CHAT_SETTINGS.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
            .and(COFFEE_CHAT_SETTINGS.COHORT_ID.eq(cohortId.value))
            .where(currentCohortActiveMemberCondition(cohortId.value))
            .and(MEMBERS.MEMBER_ID.`in`(memberIds.map { it.value }.toSet()))
            .and(COFFEE_CHAT_SETTINGS.IS_OPEN.eq(true))
            .fetch(MEMBERS.MEMBER_ID)
            .filterNotNull()
            .map(::MemberId)
            .toSet()
    }

    /** 설정 행이 없으면 만들고 있으면 열림 여부만 바꾼다. 새 행의 ID 는 저장 직후(IDENTITY) 채워진다. */
    private fun upsertSetting(
        memberId: MemberId,
        cohortId: CohortId,
        isOpen: Boolean,
    ): CoffeeChatSettingEntity {
        val existing = settingJpaRepository.findByMemberIdAndCohortId(memberId.value, cohortId.value)
        if (existing != null) {
            existing.isOpen = isOpen
            return existing
        }
        return settingJpaRepository.save(
            CoffeeChatSettingEntity(memberId = memberId.value, cohortId = cohortId.value, isOpen = isOpen),
        )
    }
}
