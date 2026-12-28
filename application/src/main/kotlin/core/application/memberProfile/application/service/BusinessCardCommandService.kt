package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.aggregate.BusinessCard
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * READ_COMMITTED 로 여는 이유: 기본 격리(REPEATABLE READ)에서는 아직 없는 명함을 잠금 조회하거나 관심사를 지울 때
 * 갭 잠금이 걸려, 서로 다른 회원이 동시에 처음 저장하면 INSERT 끼리 교착(deadlock)이 난다.
 * READ_COMMITTED 에서는 갭 잠금이 없어 서로 다른 회원의 저장이 막히지 않는다.
 * 같은 회원의 동시 저장은 저장 포트가 회원 행 잠금으로 한 줄로 세운다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class BusinessCardCommandService(
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
    private val memberProfileCardQueryService: MemberProfileCardQueryService,
) {
    /**
     * 내 명함을 요청 내용으로 저장한다. 처음이면 만들고, 있으면 소속·소개를 덮어쓰고 관심사를 전부 교체한다.
     * 저장 대상은 로그인한 회원 본인뿐이며, 이름·파트·기수·팀은 저장하지 않는다(회원 활동 정보에서 조회).
     *
     * - 소속명·소개·관심사는 앞뒤 공백을 제거한다. 소속명·소개가 공백뿐이면 비어 있는 것(null)으로 저장한다.
     * - 소속명이 있는데 소속 유형이 없거나 소속명이 한도를 넘으면 BUSINESS_CARD-400-01.
     * - 소개가 300자를 넘으면 BUSINESS_CARD-400-02.
     * - 관심사가 null·공백이거나 한도를 넘으면 BUSINESS_CARD-400-03, 같은 값이 둘 이상이면 BUSINESS_CARD-400-04,
     *   개수가 한도를 넘으면 BUSINESS_CARD-400-05.
     * - 현재 기수 활동 회원이 아니면 MEMBER-404-04 (프로필 카드와 같은 기준).
     */
    fun saveMyBusinessCard(
        memberId: MemberId,
        request: BusinessCardSaveRequest,
    ): MyBusinessCardResponse {
        val affiliationName = request.affiliationName.trimToNull()
        val affiliationNameTooLong = BusinessCard.codePoints(affiliationName) > BusinessCard.MAX_AFFILIATION_NAME_LENGTH
        if (affiliationName != null && (request.affiliationType == null || affiliationNameTooLong)) {
            throw BusinessException(BusinessCardExceptionCode.INVALID_AFFILIATION)
        }
        val introduction = request.introduction.trimToNull()
        if (BusinessCard.codePoints(introduction) > BusinessCard.MAX_INTRODUCTION_LENGTH) {
            throw BusinessException(BusinessCardExceptionCode.INTRODUCTION_TOO_LONG)
        }
        val interests = normalizeInterests(request.interests.orEmpty())

        val profile = memberProfileCardQueryService.getProfile(memberId)
        val saved =
            businessCardPersistencePort.save(
                BusinessCard.create(
                    memberId = memberId,
                    affiliationType = request.affiliationType,
                    affiliationName = affiliationName,
                    introduction = introduction,
                    interests = interests,
                ),
            )
        return MyBusinessCardResponse.of(
            profile = profile,
            card = saved,
            socialBadges = socialBadgePersistencePort.findAllByMemberId(memberId),
        )
    }

    private fun normalizeInterests(items: List<String?>): List<String> {
        if (items.size > BusinessCard.MAX_INTEREST_COUNT) {
            throw BusinessException(BusinessCardExceptionCode.TOO_MANY_INTERESTS)
        }
        val interests =
            items.map { item ->
                item.trimToNull()
                    ?.takeIf { BusinessCard.codePoints(it) <= BusinessCard.MAX_INTEREST_LENGTH }
                    ?: throw BusinessException(BusinessCardExceptionCode.INVALID_INTEREST)
            }
        if (interests.distinct().size != interests.size) {
            throw BusinessException(BusinessCardExceptionCode.DUPLICATE_INTEREST)
        }
        return interests
    }

    private fun String?.trimToNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}
