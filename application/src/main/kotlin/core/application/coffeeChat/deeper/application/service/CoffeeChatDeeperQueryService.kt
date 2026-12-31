package core.application.coffeeChat.deeper.application.service

import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperCardResponse
import core.application.coffeeChat.deeper.presentation.response.CoffeeChatDeeperListResponse
import core.application.coffeeChat.request.application.service.CoffeeChatRequestEligibilityChecker
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.coffeeChat.deeper.port.outbound.CoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 커피챗 탐색 조회: 열어둔 디퍼 목록과 디퍼 한 명의 명함·커피챗 정보.
 *
 * 호출자는 현재 기수 활동 회원이어야 한다(커피챗 설정 API 와 같은 자격). 아니면 MEMBER-404-04.
 * 호출자가 명함을 등록했는지는 보지 않는다. 명함이 없어도 목록과 다른 디퍼의 명함을 볼 수 있다.
 * 커피챗의 자격·신청 가능 여부·설정 조회는 요청마다 대체 없이 한 번 읽은 활성 기수를 함께 쓴다. 활성 기수가 없으면 번호가
 * 가장 큰 이전 기수로 넘어가지 않고 COHORT-404-1 로 끝낸다. 상세의 명함은 기존 명함 조회를 그대로 불러 그 안에서 기수를
 * 따로 읽는다. 아래 스냅샷 안에서 읽으므로 앞에서 읽은 활성 기수와 같은 값이다.
 * 한 요청의 조회는 읽기 전용 트랜잭션 하나에서 실행된다. MySQL 기본 격리 수준(REPEATABLE READ)에서는 첫 조회의 스냅샷을 계속 쓰므로
 * 전체 수와 페이지, 신청 가능 여부와 가능한 시간이 같은 시점의 값이다. 화면 표시용이라 읽은 직후에 바뀔 수 있다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatDeeperQueryService(
    private val coffeeChatDeeperPersistencePort: CoffeeChatDeeperPersistencePort,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val businessCardQueryService: BusinessCardQueryService,
    private val coffeeChatSettingQueryUseCase: CoffeeChatSettingQueryUseCase,
    private val coffeeChatRequestEligibilityChecker: CoffeeChatRequestEligibilityChecker,
) {
    /**
     * 같은 기수에서 커피챗을 열어둔 디퍼 목록. 본인은 빠진다.
     *
     * - [part] 가 null 이면 전체를 디자인 → iOS → Android → 웹 → 서버 순으로 한 명씩 번갈아 준다. 값을 주면 그 파트만 준다.
     * - [page] 는 1부터, [size] 는 1 ~ [MAX_SIZE]. 범위를 벗어나면 GLOBAL-400-01.
     * - 대상이 없으면 빈 리스트와 0 이다.
     *
     * 페이지를 넘기는 사이에 누군가 커피챗을 열거나 닫으면 순번이 다시 매겨져 같은 회원이 두 번 보이거나 한 명이 빠질 수 있다.
     * 고정된 스냅샷은 만들지 않는다.
     */
    fun getOpenDeepers(
        viewerId: MemberId,
        part: MemberPart?,
        page: Int,
        size: Int,
    ): CoffeeChatDeeperListResponse {
        if (page < 1 || size !in 1..MAX_SIZE) throw BusinessException(GlobalExceptionCode.INVALID_INPUT)
        val cohortId = requireActiveCohortId()
        memberProfileCardPersistencePort.findCurrentCohortProfile(viewerId, cohortId)
            ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        val result =
            coffeeChatDeeperPersistencePort.findOpenDeepers(
                cohortId = cohortId,
                viewerId = viewerId,
                part = part,
                offset = (page - 1).toLong() * size,
                limit = size,
            )
        return CoffeeChatDeeperListResponse.of(result, page, size)
    }

    /**
     * 디퍼 한 명의 명함과 커피챗 정보.
     *
     * - 명함과 조회 대상 기준은 디퍼 명함 조회를 그대로 쓴다. 대상이 현재 기수 활동 회원이 아니면 MEMBER-404-04,
     *   명함을 등록하지 않았거나 비공개로 두었으면 BUSINESS_CARD-404-01 이다. 본인 명함은 비공개여도 보인다. 이 API 가 회원의 존재 여부를 더 드러내지 않는다.
     * - 가능한 시간은 상대가 커피챗을 열어 둔 동안에만 준다. 닫아 둔 회원의 가능한 시간은 다른 사람에게 보여 주지 않는다.
     * - 신청 가능 여부는 [CoffeeChatRequestEligibilityChecker] 의 판정이다. 신청 생성도 같은 판정을 쓴다.
     *   호출자가 명함을 등록하지 않았으면 명함과 가능한 시간은 그대로 보이고 신청 가능 여부만 그 사유로 막힌다.
     */
    fun getDeeperCard(
        viewerId: MemberId,
        targetId: MemberId,
    ): CoffeeChatDeeperCardResponse {
        // 호출자 자격을 먼저 본다. 자격 없는 호출자에게는 대상의 명함 등록 여부도 알려 주지 않는다.
        val cohortId = requireActiveCohortId()
        val eligibility = coffeeChatRequestEligibilityChecker.check(viewerId, targetId, cohortId)
        val businessCard = businessCardQueryService.getBusinessCard(viewerId, targetId)
        val setting = coffeeChatSettingQueryUseCase.getSetting(targetId, cohortId)
        return CoffeeChatDeeperCardResponse.of(
            businessCard = businessCard,
            availableTimes = if (setting.isOpen) setting.availableTimes else emptyList(),
            eligibility = eligibility,
        )
    }

    private fun requireActiveCohortId(): CohortId =
        cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()

    companion object {
        const val DEFAULT_SIZE = 20
        const val MAX_SIZE = 100
    }
}
