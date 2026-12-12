package core.domain.member.port.outbound

import core.domain.cohort.vo.CohortId
import core.domain.member.port.outbound.query.MemberProfileCard
import core.domain.member.vo.MemberId

/**
 * 디퍼 프로필 카드 조회 포트.
 *
 * 대상 자격(ACTIVE·현재 기수 소속·현재 기수 역할 보유·삭제 아님)은 롤페 받는 사람 목록(#770)과 같은 기준을 공유한다
 * (persistence 의 currentCohortActiveMemberCondition). 목록에 뜬 사람을 눌렀을 때 프로필이 404 나지 않도록 기준이 반드시 같다.
 * QA 계정도 조회 가능하다(QA 는 목록에서만 숨기는 표시용 필터).
 */
interface MemberProfileCardPersistencePort {
    /** [memberId] 가 [cohortId] 기수 활동 회원이면 프로필 카드, 아니면 null. */
    fun findCurrentCohortProfile(
        memberId: MemberId,
        cohortId: CohortId,
    ): MemberProfileCard?
}
