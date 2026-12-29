package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.member.presentation.response.MemberProfileCardResponse
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 명함 조회.
 *
 * 이름·기수·팀·파트와 조회 대상 자격은 디퍼 프로필 카드([MemberProfileCardQueryService])를 그대로 쓴다.
 * 그래서 명함을 볼 수 있는 대상은 프로필 카드와 같다(현재 기수 활동 회원). 대상이 아니면 MEMBER-404-04.
 * 소셜 링크는 마이페이지에 등록한 값을 그대로 붙인다.
 *
 * 디퍼 목록(#856) 연동 조건: 목록에는 명함을 등록한 회원만 노출해야 한다. [getBusinessCard] 는 대상이 명함을
 * 등록하지 않았으면 BUSINESS_CARD-404-01 을 내므로, 미등록 회원이 목록에 뜨면 눌렀을 때 상세가 404 가 된다.
 * 목록의 대상 조건은 "현재 기수 활동 회원(프로필 카드와 같은 기준)이면서 명함 행이 있는 회원"이어야 한다.
 */
@Service
@Transactional(readOnly = true)
class BusinessCardQueryService(
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
    private val memberProfileCardQueryService: MemberProfileCardQueryService,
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
     * 다른 디퍼에게 보이는 명함. 내 명함 미리보기도 같은 조회를 쓴다(본인 ID 로 호출).
     * 조회 대상이 아니면 MEMBER-404-04, 대상이지만 명함을 등록하지 않았으면 BUSINESS_CARD-404-01.
     */
    fun getBusinessCard(memberId: MemberId): BusinessCardResponse {
        val (profile, card) = visibleBusinessCard(memberId)
        return BusinessCardResponse.of(
            profile = profile,
            card = card,
            socialBadges = socialBadgePersistencePort.findAllByMemberId(memberId),
        )
    }

    /**
     * [memberId] 의 명함이 다른 디퍼에게 보이는지만 확인한다. 판정과 오류는 [getBusinessCard] 와 같다
     * (조회 대상이 아니면 MEMBER-404-04, 명함을 등록하지 않았으면 BUSINESS_CARD-404-01).
     * 명함에 딸린 조회(커피챗 지표)가 명함과 같은 접근 규칙을 쓰도록 연다.
     */
    fun requireVisibleBusinessCard(memberId: MemberId) {
        visibleBusinessCard(memberId)
    }

    private fun visibleBusinessCard(memberId: MemberId): Pair<MemberProfileCardResponse, BusinessCard> {
        val profile = memberProfileCardQueryService.getProfile(memberId)
        val card =
            businessCardPersistencePort.findByMemberId(memberId)
                ?: throw BusinessException(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND)
        return profile to card
    }
}
