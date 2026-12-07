package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 롤링페이퍼 초대링크 발급. 내 참여자 행을 확보하고(없으면 생성) slug 를 돌려준다.
 * 작성과 동일하게 이벤트 진행 중(OPEN)에만 허용한다(종료 후엔 쓸모없는 참여자 행만 생기므로).
 */
@Service
@Transactional
class RollingPaperInviteService(
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val eventProperties: RollingPaperEventProperties,
    private val clock: Clock,
) {
    fun createMyInvite(principal: RollingPaperPrincipal): String {
        if (!eventProperties.period.isOpenAt(clock.instant())) {
            throw BusinessException(RollingPaperExceptionCode.EVENT_NOT_OPEN)
        }
        return currentMemberResolver.getOrCreate(principal).inviteSlug
    }
}
