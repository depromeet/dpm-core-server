package core.domain.rollingPaper.port.outbound.query

import core.domain.member.enums.MemberPart

/**
 * 롤링페이퍼를 보낼 수 있는 대상 회원 한 명.
 *
 * 대상 기준(현재 기수 ACTIVE 소속·QA 제외)은 [core.domain.rollingPaper.port.outbound.RollingPaperRecipientPersistencePort] 가 정의한다.
 * alreadyWritten 은 영속 값이 아니라 조회 측에서 '내가 쓴 수신자 집합'으로 계산한다(여기에 담지 않는다).
 */
data class RollingPaperRecipient(
    val memberId: Long,
    /** 실명 */
    val name: String,
    /** 현재 기수 팀 번호. 없으면 null */
    val teamNumber: Int?,
    /** 파트. 없으면 null */
    val part: MemberPart?,
)
