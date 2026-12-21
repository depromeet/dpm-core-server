package core.domain.rollingPaper.event

import core.domain.cohort.vo.CohortId

/**
 * 롤링페이퍼가 작성됐다는 도메인 사실 이벤트.
 * 알림 전용이 아니라 롤페 도메인의 사실이며, 도착 푸시(#771)·격려 푸시(#773) 등 여러 리스너가 듣는다.
 *
 * 보낸/받는 사람은 참여자 id 로 싣고, 회원 id 도 함께 싣는다(외부인이면 null — 푸시 대상·이름 조회는 회원만 가능).
 * [replyToId] 가 있으면 답장이다.
 * [fromGift] 는 '롤페와 함께 초대장' 받기로 생긴 글이다. 이때 보낸 사람은 현재 로그인 주체가 아니라 gift 를 만든 사람이며,
 * 도착 푸시는 보내지 않는다(받는 사람이 이미 직접 받기 동작을 했으므로). 팀 격려 판정은 일반 글과 똑같이 한다.
 */
data class RollingPaperWrittenEvent(
    val rollingPaperId: Long,
    val cohortId: CohortId,
    val senderParticipantId: Long,
    val receiverParticipantId: Long,
    val senderMemberId: Long?,
    val receiverMemberId: Long?,
    val senderName: String,
    val replyToId: Long?,
    val fromGift: Boolean = false,
)
