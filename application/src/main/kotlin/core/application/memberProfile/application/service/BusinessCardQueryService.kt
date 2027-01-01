package core.application.memberProfile.application.service

import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.member.presentation.response.MemberProfileCardResponse
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 명함 조회.
 *
 * 이름·기수·팀·파트는 디퍼 프로필 카드([MemberProfileCardQueryService])를 그대로 쓴다.
 * 본인 조회(내 명함, 미리보기)의 자격도 프로필 카드와 같다. 대상이 아니면 MEMBER-404-04.
 *
 * 다른 디퍼의 명함은 기준이 더 좁다. 지금 활성인 기수를 한 번 읽어 조회하는 회원과 대상이 모두 그 기수의 활동 회원인지 본다.
 * 프로필 카드는 활성 기수가 없으면 번호가 가장 큰 기수로 넘어가므로, 그 기준만 쓰면 기수가 끝난 뒤에도 서로의 명함이 보인다.
 * 여기서는 넘어가지 않고 COHORT-404-1 로 끝낸다. 프로필 카드 조회 자체의 동작은 바꾸지 않는다.
 * 비공개 명함은 등록하지 않은 명함과 같은 BUSINESS_CARD-404-01 이다. 비공개로 돌렸다는 사실도 알려 주지 않는다.
 *
 * 소셜 링크는 마이페이지에 등록한 값을 그대로 붙인다.
 *
 * 디퍼 목록(#856) 연동 조건: 목록에는 명함을 등록하고 공개한 회원만 노출해야 한다. [getBusinessCard] 는 그 밖의
 * 대상에 BUSINESS_CARD-404-01 을 내므로, 그런 회원이 목록에 뜨면 눌렀을 때 상세가 404 가 된다.
 * 목록의 대상 조건은 "현재 기수 활동 회원(프로필 카드와 같은 기준)이면서 공개한 명함이 있는 회원"이어야 한다.
 */
@Service
@Transactional(readOnly = true)
class BusinessCardQueryService(
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
    private val memberProfileCardQueryService: MemberProfileCardQueryService,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
) {
    /** 내 명함(등록·수정 화면). 등록 전이면 registered=false 로 내려준다. */
    fun getMyBusinessCard(memberId: MemberId): MyBusinessCardResponse {
        val profile = memberProfileCardQueryService.getProfile(memberId)
        return MyBusinessCardResponse.of(
            profile = profile,
            card = businessCardPersistencePort.findByMemberId(memberId),
            socialBadges = socialBadgePersistencePort.findAllByMemberId(memberId),
        )
    }

    /**
     * [viewerId] 가 보는 [targetId] 의 명함. 내 명함 미리보기도 같은 조회를 쓴다(두 값이 모두 본인 ID).
     * 둘 중 한 명이라도 조회 자격이 없으면 MEMBER-404-04, 대상이 명함을 등록하지 않았거나 비공개로 두었으면 BUSINESS_CARD-404-01.
     * 본인 명함은 비공개여도 보인다.
     */
    fun getBusinessCard(
        viewerId: MemberId,
        targetId: MemberId,
    ): BusinessCardResponse {
        val (profile, card) = visibleBusinessCard(viewerId, targetId)
        return BusinessCardResponse.of(
            profile = profile,
            card = card,
            socialBadges = socialBadgePersistencePort.findAllByMemberId(targetId),
        )
    }

    /**
     * [viewerId] 가 [targetId] 의 명함을 볼 수 있는지만 확인한다. 판정과 오류는 [getBusinessCard] 와 같다.
     * 명함에 딸린 조회(커피챗 지표)가 명함과 같은 접근 규칙을 쓰도록 연다.
     */
    fun requireVisibleBusinessCard(
        viewerId: MemberId,
        targetId: MemberId,
    ) {
        visibleBusinessCard(viewerId, targetId)
    }

    private fun visibleBusinessCard(
        viewerId: MemberId,
        targetId: MemberId,
    ): Pair<MemberProfileCardResponse, BusinessCard> {
        if (viewerId != targetId) requireSameActiveCohort(viewerId, targetId)
        val profile = memberProfileCardQueryService.getProfile(targetId)
        val card =
            businessCardPersistencePort.findByMemberId(targetId)?.takeIf { it.isVisibleTo(viewerId) }
                ?: throw BusinessException(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND)
        return profile to card
    }

    /** 조회하는 회원의 자격을 먼저 본다. 자격 없는 회원에게는 대상이 어떤 상태인지 알려 주지 않는다. */
    private fun requireSameActiveCohort(
        viewerId: MemberId,
        targetId: MemberId,
    ) {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        listOf(viewerId, targetId).forEach { memberId ->
            memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, cohortId)
                ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
    }
}
