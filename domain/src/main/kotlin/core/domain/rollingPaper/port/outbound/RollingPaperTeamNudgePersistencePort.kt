package core.domain.rollingPaper.port.outbound

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 롤링페이퍼 팀 격려 푸시(#773) 전용 영속성 포트. 팀 조회·집계·발송 기록을 한곳에 모은다.
 * (기존 [RollingPaperRecipientPersistencePort] 를 늘리면 테스트의 가짜 구현들이 깨지고 #789 와 충돌하므로 분리한다.)
 */
interface RollingPaperTeamNudgePersistencePort {
    /** [memberId] 의 현재 기수 팀 team_id(최신 1건). 팀 미배정이면 null. */
    fun findCurrentCohortTeamId(
        memberId: MemberId,
        cohortId: CohortId,
    ): Long?

    /** [teamId] 팀의 현재 기수 디퍼 회원 id 목록(롤페 대상 자격과 동일). */
    fun findTeamMemberIds(
        teamId: Long,
        cohortId: CohortId,
    ): List<MemberId>

    /**
     * [senderMemberId] 가 **같은 팀원([teamMemberIds])에게** 쓴 글(숨김 deleted_at 제외) 중 가장 작은 롤페 id. 없으면 null.
     * "이 글이 같은 팀원에게 쓴 첫 글일 때만 계산"하는 트리거 판정용.
     */
    fun findMinWrittenIdWithinTeam(
        senderMemberId: MemberId,
        teamMemberIds: List<MemberId>,
        cohortId: CohortId,
    ): Long?

    /** 같은 팀원([teamMemberIds]) 안에서 같은 팀원에게 한 장 이상 쓴 회원 id 목록(중복 없음, 숨김 제외). 기준 판정+발송 대상 계산용. */
    fun findTeamMembersWhoWroteWithinTeam(
        teamMemberIds: List<MemberId>,
        cohortId: CohortId,
    ): List<MemberId>

    /**
     * [teamId] 발송 기록을 저장한다. INSERT IGNORE(중복 무시)로, 처음 저장이면 true, 이미 있으면(UNIQUE) false.
     * 예외 없이 결과로 판단하므로 별도 트랜잭션이 필요 없다.
     */
    fun recordNudgeIfAbsent(
        teamId: Long,
        sentAt: Instant,
    ): Boolean
}
