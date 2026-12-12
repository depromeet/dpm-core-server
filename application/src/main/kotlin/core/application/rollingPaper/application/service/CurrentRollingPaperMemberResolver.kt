package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.vo.RollingPaperMemberId
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/**
 * 현재 요청자(회원 또는 외부인)의 롤링페이퍼 참여자 행을 다룬다.
 *
 * - [find] 는 조회용이라 참여자 행을 **만들지 않는다**(조회 API 가 참여자를 늘리지 않도록).
 * - [getOrCreate] 는 작성·초대장용이다. 없으면 만들고, 동시 생성이 UNIQUE 로 겹치면 재조회·재시도 없이
 *   409 충돌로 끝낸다(로그인 OAuth 저장과 같은 방식). slug 충돌도 같은 에러로 끝난다(16자라 사실상 없음).
 */
@Component
class CurrentRollingPaperMemberResolver(
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
) {
    fun find(memberId: MemberId): RollingPaperMember? = rollingPaperMemberPersistencePort.findByMemberId(memberId)

    fun find(externalMemberId: ExternalMemberId): RollingPaperMember? =
        rollingPaperMemberPersistencePort.findByExternalMemberId(externalMemberId)

    fun find(principal: RollingPaperPrincipal): RollingPaperMember? =
        when (principal) {
            is RollingPaperPrincipal.Member -> find(principal.memberId)
            is RollingPaperPrincipal.External -> find(principal.externalMemberId)
        }

    /** 받은 글 삭제가 끝난 뒤에 신고나 읽음 표시가 저장되지 않도록 수신 계정을 확인한다. */
    fun requireReceiverForUpdate(id: RollingPaperMemberId) {
        val receiver =
            rollingPaperMemberPersistencePort.findById(id)
                ?: throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)
        val externalId = receiver.externalMemberId ?: return
        if (!rollingPaperMemberPersistencePort.lockActiveExternalMember(externalId)) {
            throw BusinessException(RollingPaperExceptionCode.ROLLING_PAPER_NOT_FOUND)
        }
    }

    fun getOrCreate(memberId: MemberId): RollingPaperMember =
        rollingPaperMemberPersistencePort.findByMemberId(memberId)
            ?: try {
                rollingPaperMemberPersistencePort.save(
                    RollingPaperMember.ofMember(memberId, InviteSlugGenerator.generate()),
                )
            } catch (_: DataIntegrityViolationException) {
                throw BusinessException(RollingPaperExceptionCode.PARTICIPANT_CONFLICT)
            }

    fun getOrCreate(externalMemberId: ExternalMemberId): RollingPaperMember {
        if (!rollingPaperMemberPersistencePort.lockActiveExternalMember(externalMemberId)) {
            throw BusinessException(RollingPaperExceptionCode.EXTERNAL_MEMBER_NOT_FOUND)
        }
        return rollingPaperMemberPersistencePort.findByExternalMemberId(externalMemberId)
            ?: try {
                rollingPaperMemberPersistencePort.save(
                    RollingPaperMember.ofExternal(externalMemberId, InviteSlugGenerator.generate()),
                )
            } catch (_: DataIntegrityViolationException) {
                throw BusinessException(RollingPaperExceptionCode.PARTICIPANT_CONFLICT)
            }
    }

    fun getOrCreate(principal: RollingPaperPrincipal): RollingPaperMember =
        when (principal) {
            is RollingPaperPrincipal.Member -> getOrCreate(principal.memberId)
            is RollingPaperPrincipal.External -> getOrCreate(principal.externalMemberId)
        }
}
