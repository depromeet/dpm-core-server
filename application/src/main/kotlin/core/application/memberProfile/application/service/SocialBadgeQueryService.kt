package core.application.memberProfile.application.service

import core.application.memberProfile.presentation.response.SocialBadgesResponse
import core.domain.member.vo.MemberId
import core.domain.memberProfile.socialBadge.port.outbound.SocialBadgePersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true)
class SocialBadgeQueryService(
    private val socialBadgePersistencePort: SocialBadgePersistencePort,
) {
    fun getMySocialBadges(memberId: MemberId): SocialBadgesResponse {
        val badges = socialBadgePersistencePort.findAllByMemberId(memberId)
        return SocialBadgesResponse.from(badges)
    }
}
