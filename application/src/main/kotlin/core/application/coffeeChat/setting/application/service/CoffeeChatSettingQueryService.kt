package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 커피챗 설정 조회. 지금 활성 기수의 설정만 읽고, 현재 기수 활동 회원(디퍼 프로필 카드와 같은 자격)만 대상으로 본다.
 * 격리 수준을 따로 정하지 않아 호출자의 트랜잭션에 그대로 참여한다([CoffeeChatSettingQueryUseCase] 의 호출 계약 참고).
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatSettingQueryService(
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
) : CoffeeChatSettingQueryUseCase {
    /** 본인 설정 조회. 현재 기수 활동 회원이 아니면 MEMBER-404-04. */
    fun getMySetting(memberId: MemberId): CoffeeChatSettingResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        if (!isCurrentCohortMember(memberId, cohortId)) {
            throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
        return CoffeeChatSettingResponse.from(load(memberId, cohortId))
    }

    override fun isOpen(memberId: MemberId): Boolean =
        coffeeChatSettingPersistencePort.isOpen(memberId, cohortQueryUseCase.getActiveCohortId())

    override fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId> {
        if (memberIds.isEmpty()) return emptySet()
        return coffeeChatSettingPersistencePort.findOpenMemberIds(memberIds, cohortQueryUseCase.getActiveCohortId())
    }

    override fun getSetting(memberId: MemberId): CoffeeChatSetting {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        if (!isCurrentCohortMember(memberId, cohortId)) return CoffeeChatSetting.initial(memberId, cohortId)
        return load(memberId, cohortId)
    }

    private fun isCurrentCohortMember(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean = memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, cohortId) != null

    private fun load(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting =
        coffeeChatSettingPersistencePort.findByMemberIdAndCohortId(memberId, cohortId)
            ?: CoffeeChatSetting.initial(memberId, cohortId)
}
