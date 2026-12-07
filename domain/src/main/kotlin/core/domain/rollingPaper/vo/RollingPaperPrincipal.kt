package core.domain.rollingPaper.vo

import core.domain.externalMember.vo.ExternalMemberId
import core.domain.member.vo.MemberId

/**
 * 롤링페이퍼 API 의 현재 요청자. 회원(디퍼·OB·PENDING 포함) 또는 외부인.
 *
 * 롤페 API 는 두 주체를 모두 받기 때문에 `MemberId` 하나로 표현할 수 없다.
 * - 디퍼 여부([Member.isDeeper])는 애플리케이션 레이어에서 `member_cohort_activities` 로 매 요청 판단한다.
 * - 외부인은 디퍼 개념이 없으므로 항상 `isDeeper = false`.
 *
 * 롤페 기능 종료 시 이 파일과 관련 컨트롤러·리졸버를 통째로 삭제하면 된다.
 */
sealed class RollingPaperPrincipal {
    /** 토큰의 subject 값(회원 id 또는 외부인 id). */
    abstract val subjectId: Long

    data class Member(val memberId: MemberId) : RollingPaperPrincipal() {
        override val subjectId: Long get() = memberId.value
    }

    data class External(val externalMemberId: ExternalMemberId) : RollingPaperPrincipal() {
        override val subjectId: Long get() = externalMemberId.value
    }
}
