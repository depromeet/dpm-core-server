package core.application.member.application.service

import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.member.presentation.response.MemberProfileCardResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 디퍼 프로필 카드 조회(04 마이페이지 상단).
 * 조회 대상 자격은 롤페 받는 사람 목록(#770)과 같은 기준(현재 기수 ACTIVE·역할 보유 등)을 공유해,
 * 목록에 뜬 사람을 눌렀을 때 프로필이 404 나지 않게 한다. 대상이 아니면 MEMBER-404-04.
 */
@Service
class MemberProfileCardQueryService(
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
) {
    @Transactional(readOnly = true)
    fun getProfile(memberId: MemberId): MemberProfileCardResponse {
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        val card =
            memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, cohortId)
                ?: throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        // 활성 활동 기수의 value 는 기수 숫자("19")다. 프로필 대상은 현재 기수 소속이라 이 값이 곧 그 사람의 기수.
        val cohort = cohortQueryUseCase.getActiveCohortValue().toInt()
        return MemberProfileCardResponse(
            memberId = card.memberId,
            name = card.name,
            cohort = cohort,
            teamNumber = card.teamNumber,
            part = card.part,
        )
    }
}
