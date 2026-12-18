package core.application.memberProfile.application.service

import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.memberProfile.application.exception.DuplicateSocialBadgeTypeException
import core.application.memberProfile.application.exception.InvalidSocialBadgeUrlException
import core.application.memberProfile.application.exception.SocialBadgeNotFoundException
import core.application.memberProfile.presentation.request.SocialBadgeItemRequest
import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.aggregate.SocialBadge
import core.domain.memberProfile.socialBadge.enums.SocialBadgeType
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional
class SocialBadgeCommandService(
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
) {
    /**
     * 멤버의 링크 세트를 요청 바디로 완전히 덮어쓴다.
     * - 리스트 안에 같은 소셜 타입(GENERAL 제외) 이 둘 이상 있으면 SOCIAL_BADGE-409-01.
     *   GENERAL 타입은 여러 개 등록할 수 있어 중복 검사에서 제외한다.
     * - 각 항목의 url 이 공백·2048자 초과면 SOCIAL_BADGE-400-01.
     * - 빈 리스트면 멤버의 모든 링크를 지운다.
     */
    fun replaceAll(
        memberId: MemberId,
        items: List<SocialBadgeItemRequest>,
    ): SocialBadgesResponse {
        val normalized = items.map(::requireValidItem)
        val socialTypes = normalized.map { it.first }.filter { it != SocialBadgeType.GENERAL }
        if (socialTypes.distinct().size != socialTypes.size) {
            throw DuplicateSocialBadgeTypeException()
        }
        val toSave =
            normalized.map { (type, url) ->
                SocialBadge.create(memberId = memberId, type = type, url = url)
            }
        val saved =
            try {
                socialBadgePersistencePort.replaceAll(memberId, toSave)
            } catch (e: DataIntegrityViolationException) {
                throw DuplicateSocialBadgeTypeException()
            }
        return SocialBadgesResponse.from(saved)
    }

    /**
     * 특정 타입 삭제. 멤버가 그 타입을 갖고 있지 않으면 SOCIAL_BADGE-404-01.
     */
    fun deleteByType(
        memberId: MemberId,
        type: SocialBadgeType,
    ) {
        val deleted = socialBadgePersistencePort.deleteByMemberIdAndType(memberId, type)
        if (deleted == 0) throw SocialBadgeNotFoundException()
    }

    private fun requireValidItem(item: SocialBadgeItemRequest): Pair<SocialBadgeType, String> {
        val type = item.type ?: throw BusinessException(GlobalExceptionCode.INVALID_INPUT)
        val url = item.url ?: throw InvalidSocialBadgeUrlException()
        if (url.isBlank() || url.length > SocialBadge.MAX_URL_LENGTH) {
            throw InvalidSocialBadgeUrlException()
        }
        return type to url
    }
}
