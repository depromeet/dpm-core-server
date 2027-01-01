package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.member.application.service.MemberProfileCardQueryService
import core.application.member.presentation.response.MemberProfileCardResponse
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.application.memberProfile.presentation.response.MyBusinessCardResponse
import core.domain.coffeeChat.setting.port.outbound.CoffeeChatSettingPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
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
 * READ_COMMITTED 에서는 그 잠금 조회와 삭제가 갭 잠금을 걸지 않아 INSERT 끼리의 교착이 나지 않는다.
 * 서로 다른 회원의 저장이 전혀 기다리지 않는다는 뜻은 아니다. 관심사를 지우고 같은 (명함, 순서)로 다시 넣을 때
 * 유니크 중복 검사가 잡는 잠금 때문에, 다른 회원의 저장이 앞선 저장의 커밋까지 잠시 기다릴 수 있다.
 * 같은 회원의 동시 저장은 회원 행 잠금으로 한 줄로 세운다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class BusinessCardCommandService(
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val memberProfileCardQueryService: MemberProfileCardQueryService,
    private val coffeeChatSettingPersistencePort: CoffeeChatSettingPersistencePort,
) {
    /**
     * 내 명함을 요청 내용으로 저장한다. 처음이면 만들고, 있으면 소속·소개를 덮어쓰고 관심사를 전부 교체한다.
     * 처음 만든 명함은 공개다. 이미 있는 명함의 공개 여부는 이 저장으로 바뀌지 않는다([changeMyVisibility]).
     * 저장 대상은 로그인한 회원 본인뿐이며, 이름·파트·기수·팀은 저장하지 않는다(회원 활동 정보에서 조회).
     *
     * 순서: 입력 검증 → 회원 행 잠금 → 현재 기수 활동 자격 확인 → 저장.
     * 자격을 잠금 뒤에 확인하므로 회원 영구 삭제·활동 정지·역할 변경처럼 회원 행을 잠그는 변경과 순서가 정해진다.
     * 그 변경이 먼저 커밋되면 이 저장은 MEMBER-404-04 로 끝나고, 이 저장이 먼저 잠그면 그 변경이 저장 커밋을 기다린다.
     *
     * - 소속명·소개·관심사는 앞뒤 공백을 제거한다. 소속명·소개가 공백뿐이면 비어 있는 것(null)으로 저장한다.
     * - 소속 구분과 소속명은 서로 묶이지 않는다. 한쪽만 보내도 저장한다.
     * - 소속명이 한도를 넘으면 BUSINESS_CARD-400-01.
     * - 소개가 300자를 넘으면 BUSINESS_CARD-400-02.
     * - 관심사가 null·공백이거나 한도를 넘으면 BUSINESS_CARD-400-03, 같은 값이 둘 이상이면 BUSINESS_CARD-400-04,
     *   개수가 한도를 넘으면 BUSINESS_CARD-400-05.
     * - 회원이 없거나(영구 삭제) 현재 기수 활동 회원이 아니면 MEMBER-404-04 (프로필 카드와 같은 기준).
     */
    fun saveMyBusinessCard(
        memberId: MemberId,
        request: BusinessCardSaveRequest,
    ): MyBusinessCardResponse {
        val affiliationName = request.affiliationName.trimToNull()
        if (BusinessCard.codePoints(affiliationName) > BusinessCard.MAX_AFFILIATION_NAME_LENGTH) {
            throw BusinessException(BusinessCardExceptionCode.AFFILIATION_NAME_TOO_LONG)
        }
        val introduction = request.introduction.trimToNull()
        if (BusinessCard.codePoints(introduction) > BusinessCard.MAX_INTRODUCTION_LENGTH) {
            throw BusinessException(BusinessCardExceptionCode.INTRODUCTION_TOO_LONG)
        }
        val interests = normalizeInterests(request.interests.orEmpty())

        val profile = lockAndGetProfile(memberId)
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

    /**
     * 내 명함의 공개 여부를 바꾼다. 같은 값을 다시 보내도 결과가 같다.
     * 자격과 잠금 순서는 [saveMyBusinessCard] 와 같다(회원 행 잠금 → 자격 확인 → 변경). 명함이 없으면 BUSINESS_CARD-404-01.
     *
     * 비공개로 바꾸면 열어 둔 커피챗도 같은 트랜잭션에서 닫는다. 커피챗 열기도 같은 회원 행을 먼저 잠그고 명함을 확인하므로,
     * 두 요청이 겹쳐도 비공개인데 커피챗이 열린 상태는 남지 않는다. 이미 받은 신청과 확정된 약속은 바꾸지 않는다.
     * 다시 공개해도 커피챗은 열지 않는다. 커피챗을 닫는 것은 명함의 공개 여부를 바꾸지 않는다.
     */
    fun changeMyVisibility(
        memberId: MemberId,
        isPublic: Boolean,
    ): MyBusinessCardResponse {
        val profile = lockAndGetProfile(memberId)
        val card =
            businessCardPersistencePort.changeVisibility(memberId, isPublic)
                ?: throw BusinessException(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND)
        if (!isPublic) coffeeChatSettingPersistencePort.closeAll(memberId)
        return MyBusinessCardResponse.of(
            profile = profile,
            card = card,
            socialBadges = socialBadgePersistencePort.findAllByMemberId(memberId),
        )
    }

    /** 잠금이 자격 확인보다 먼저다. 순서를 바꾸면 확인과 저장 사이에 영구 삭제·활동 정지가 끼어든다. */
    private fun lockAndGetProfile(memberId: MemberId): MemberProfileCardResponse {
        memberProfilePersistencePort.lockProfile(memberId.value)
            ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        return memberProfileCardQueryService.getProfile(memberId)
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
