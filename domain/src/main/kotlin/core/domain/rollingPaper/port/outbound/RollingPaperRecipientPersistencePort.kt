package core.domain.rollingPaper.port.outbound

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.port.outbound.query.RollingPaperRecipient

/**
 * 롤링페이퍼 대상 회원 조회 포트.
 *
 * '현재 기수 롤페 대상 회원' 자격 기준을 한곳에서 정의한다: 삭제되지 않은 ACTIVE 회원이면서 [cohortId] 기수에 소속되고
 * 현재 기수 역할(DEEPER/ORGANIZER/CORE)이 있는 회원. 역할이 없으면 read:member 권한이 없어 받은 롤페를 못 보므로 제외한다.
 * 받는 사람 목록(#770)·작성 시 수신자 검증(#767)·프로필(#776)이 같은 자격 기준을 쓰도록 [findRecipients] 와 [isRecipient] 가 공유한다.
 * QA(@dpm.test) 제외는 자격이 아니라 '사람이 보는 목록'의 표시용 필터라 [findRecipients] 에만 적용되고 [isRecipient] 에는 걸지 않는다
 * (QA 계정도 롤페를 받을 수 있어 QA 끼리 작성 테스트가 가능하다).
 */
interface RollingPaperRecipientPersistencePort {
    /** 받는 사람 목록(현재 기수 대상 회원 중 QA 제외). 본인 제외·정렬은 호출 측(조회 서비스)에서 한다. */
    fun findRecipients(cohortId: CohortId): List<RollingPaperRecipient>

    /** [memberId] 가 [cohortId] 기수 롤페 대상 회원인지(QA 포함). 본인 여부는 보지 않는다(작성 시 본인 금지는 별도 검증). */
    fun isRecipient(
        memberId: MemberId,
        cohortId: CohortId,
    ): Boolean

    /** [memberId] 의 [cohortId] 기수 팀 번호(myTeamNumber). 팀이 없으면 null. 대상 여부·QA 여부와 무관하게 조회한다. */
    fun findTeamNumber(
        memberId: MemberId,
        cohortId: CohortId,
    ): Int?

    /**
     * [memberIds] 중 현재 기수 디퍼(= [findRecipients]·[isRecipient] 와 같은 자격)인 회원만 골라 팀 번호를 함께 준다.
     * 디퍼면 **반드시 키가 존재**하고(팀 미배정이면 값만 null), 비디퍼는 키가 없다 → 디퍼 여부는 `containsKey` 로 판단한다.
     * 사람 표시 조립에서 id 집합을 한 번에 디퍼 판정하기 위한 묶음 조회(한 명씩 isRecipient 호출 금지).
     */
    fun findDeeperTeamNumbers(
        memberIds: Set<Long>,
        cohortId: CohortId,
    ): Map<Long, Int?>
}
