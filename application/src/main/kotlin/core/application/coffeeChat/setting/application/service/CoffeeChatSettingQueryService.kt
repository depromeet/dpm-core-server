package core.application.coffeeChat.setting.application.service

import core.application.coffeeChat.setting.presentation.response.CoffeeChatSettingResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.setting.aggregate.CoffeeChatSetting
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 커피챗 설정 조회. 지금 활성 기수의 설정만 읽고, 현재 기수 활동 회원(디퍼 프로필 카드와 같은 자격)만 대상으로 본다.
 * 회원 자격과 설정, 가능한 시간은 저장소가 SQL 한 문장으로 함께 읽으므로 설정 변경과 겹쳐도 서로 다른 시점의 값이 섞이지 않는다.
 * 격리 수준을 따로 정하지 않아 호출자의 트랜잭션에 그대로 참여한다([CoffeeChatSettingQueryUseCase] 의 호출 계약 참고).
 *
 * 활성 기수는 대체 없이 읽는다([CohortQueryUseCase.findActiveCohortId]). 활성 기수가 없을 때 번호가 가장 큰 이전 기수로
 * 넘어가면 그 기수의 활동 행이 남은 회원이 지난 기수의 설정을 읽고 열려 있는 것으로 보이기 때문이다.
 * - 설정 자체를 돌려주는 조회([getMySetting], [getSetting])는 COHORT-404-1 로 끝낸다.
 * - 열림 여부만 판정하는 조회([isOpen], [findOpenMemberIds])는 예외 없이 닫힘·빈 집합이다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatSettingQueryService(
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
) : CoffeeChatSettingQueryUseCase {
    /** 본인 설정 조회. 활성 기수가 없으면 COHORT-404-1, 현재 기수 활동 회원이 아니면 MEMBER-404-04. */
    fun getMySetting(memberId: MemberId): CoffeeChatSettingResponse {
        val setting =
            coffeeChatSettingPersistencePort.findActiveMemberSetting(memberId, requireActiveCohortId())
                ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        return CoffeeChatSettingResponse.from(setting)
    }

    override fun isOpen(memberId: MemberId): Boolean {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: return false
        return isOpen(memberId, cohortId)
    }

    override fun isOpen(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean = coffeeChatSettingPersistencePort.isOpen(memberId, cohortId)

    override fun findOpenMemberIds(memberIds: Collection<MemberId>): Set<MemberId> {
        if (memberIds.isEmpty()) return emptySet()
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: return emptySet()
        return coffeeChatSettingPersistencePort.findOpenMemberIds(memberIds, cohortId)
    }

    override fun getSetting(memberId: MemberId): CoffeeChatSetting = getSetting(memberId, requireActiveCohortId())

    override fun getSetting(
        memberId: MemberId,
        cohortId: CohortId,
    ): CoffeeChatSetting =
        coffeeChatSettingPersistencePort.findActiveMemberSetting(memberId, cohortId)
            ?: CoffeeChatSetting.initial(memberId, cohortId)

    private fun requireActiveCohortId(): CohortId =
        cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
}
