package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.service.InviteSlugGenerator
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/**
 * 현재 요청자(회원)의 롤링페이퍼 참여자 행을 다룬다.
 *
 * 1차에서는 회원 토큰만 처리한다(외부인 분기는 다음 이슈에서 이 클래스 한곳에만 추가한다).
 * - [find] 는 조회용이라 참여자 행을 **만들지 않는다**(조회 API 가 참여자를 늘리지 않도록).
 * - [getOrCreate] 는 작성·초대장용이다. 없으면 만들고, 동시 생성이 UNIQUE 로 겹치면 재조회·재시도 없이
 *   409 충돌로 끝낸다(로그인 OAuth 저장과 같은 방식). slug 충돌도 같은 에러로 끝난다(16자라 사실상 없음).
 */
@Component
class CurrentRollingPaperMemberResolver(
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
) {
    fun find(memberId: MemberId): RollingPaperMember? = rollingPaperMemberPersistencePort.findByMemberId(memberId)

    fun getOrCreate(memberId: MemberId): RollingPaperMember =
        rollingPaperMemberPersistencePort.findByMemberId(memberId)
            ?: try {
                rollingPaperMemberPersistencePort.save(
                    RollingPaperMember.ofMember(memberId, InviteSlugGenerator.generate()),
                )
            } catch (_: DataIntegrityViolationException) {
                throw BusinessException(RollingPaperExceptionCode.PARTICIPANT_CONFLICT)
            }
}
