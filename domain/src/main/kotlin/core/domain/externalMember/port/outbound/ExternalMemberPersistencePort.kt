package core.domain.externalMember.port.outbound

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.enums.OAuthProvider

/**
 * 외부인 영속성 포트.
 *
 * 같은 소셜 계정은 (provider, externalId) UNIQUE 로 한 행만 존재한다.
 * 조회→없으면 생성 흐름에서 동시 생성이 충돌하면, 같은 트랜잭션에서 재조회하지 않고(rollback-only·스냅샷 문제)
 * 409 충돌 에러로 요청을 끝낸다(로그인 OAuth 저장과 같은 방식). 이 처리는 호출 측(로그인·작성·초대장, #782)에서 한다.
 */
interface ExternalMemberPersistencePort {
    fun save(externalMember: ExternalMember): ExternalMember

    fun findById(id: ExternalMemberId): ExternalMember?

    /** 외부인 묶음 조회(사람 표시 조립, N+1 방지). */
    fun findByIds(ids: Set<ExternalMemberId>): List<ExternalMember>

    fun findLockedByProviderAndExternalId(
        provider: OAuthProvider,
        externalId: String,
    ): ExternalMember?

    /** 탈퇴와 토큰 발급이 같은 외부인 행을 먼저 잠근다. */
    fun findByIdForUpdate(id: ExternalMemberId): ExternalMember?

    /** 답장과 초대장 작성 중 수신 계정의 탈퇴를 막는 공유 잠금 조회. */
    fun findByIdForShare(id: ExternalMemberId): ExternalMember?

    /** 외부인 계정과 받은 글·관련 신고·참여자 행을 영구 삭제한다. 상대방에게 보낸 글은 남는다. */
    fun hardDelete(id: ExternalMemberId)
}
