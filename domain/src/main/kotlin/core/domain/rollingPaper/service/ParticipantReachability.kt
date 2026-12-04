package core.domain.rollingPaper.service

import core.domain.externalMember.aggregate.ExternalMember
import core.domain.member.aggregate.Member
import core.domain.member.enums.MemberStatus

/**
 * 롤링페이퍼 참여자가 '로그인해서 받을 수 있는' 상태인지 판정하는 순수 규칙.
 *
 * 작성 답장 검증(#782 writeReply)과 조회의 canReply·사람 표시(#768)가 **같은 규칙**을 쓰도록 한곳에 둔다.
 * 규칙이 갈라지면 답장 버튼은 보이는데 누르면 400 이 나는 불일치가 생긴다.
 * 조회는 주어진 객체(묶음 조회 결과)로 판정하고, 작성은 단건 조회 후 같은 함수를 호출한다(N+1 방지).
 */
object ParticipantReachability {
    /** 회원 참여자: 존재하고 탈퇴(WITHDRAWN)·소프트삭제(deletedAt) 가 아니어야 한다. null(없음/영구삭제)은 불가. */
    fun isReachable(member: Member?): Boolean =
        member != null && member.status != MemberStatus.WITHDRAWN && member.deletedAt == null

    /** 외부인 참여자: 존재하고 삭제되지 않아야 한다. */
    fun isReachable(external: ExternalMember?): Boolean = external != null && external.deletedAt == null
}
