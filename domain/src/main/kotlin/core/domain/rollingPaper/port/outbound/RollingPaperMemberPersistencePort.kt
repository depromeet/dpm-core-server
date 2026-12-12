package core.domain.rollingPaper.port.outbound

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.vo.RollingPaperMemberId

/**
 * 롤링페이퍼 참여자 영속성 포트.
 *
 * 참여자는 회원/외부인/slug 로 조회하고, 1인 1행은 UNIQUE(member_id)·UNIQUE(external_member_id) 로 보장한다.
 * 조회→없으면 생성 흐름에서 동시 생성이 충돌하면, 같은 트랜잭션에서 재조회하지 않고(rollback-only·스냅샷 문제)
 * 409 충돌 에러로 요청을 끝낸다(로그인 OAuth 저장과 같은 방식). slug 충돌도 같은 에러로 끝낸다(16자라 사실상 없음, 재시도 루프 없음).
 * 이 처리는 호출 측(작성·초대장, #782)에서 한다.
 */
interface RollingPaperMemberPersistencePort {
    /** 쓰기 트랜잭션 동안 외부인 탈퇴와 참여자 생성·글 저장의 경합을 막는다. */
    fun lockActiveExternalMember(id: ExternalMemberId): Boolean

    fun save(rollingPaperMember: RollingPaperMember): RollingPaperMember

    fun findById(id: RollingPaperMemberId): RollingPaperMember?

    /** 참여자 묶음 조회(상대 참여자 id 집합 → 사람 표시 조립, N+1 방지). */
    fun findByIds(ids: Set<RollingPaperMemberId>): List<RollingPaperMember>

    fun findByMemberId(memberId: MemberId): RollingPaperMember?

    fun findByExternalMemberId(externalMemberId: ExternalMemberId): RollingPaperMember?

    fun findByInviteSlug(inviteSlug: String): RollingPaperMember?
}
