package core.domain.notification.port.outbound

import core.domain.member.vo.MemberId
import core.domain.notification.aggregate.NotificationToken
import core.domain.notification.vo.NotificationTokenId

interface NotificationPersistencePort {
    fun save(notificationToken: NotificationToken): NotificationToken

    fun findByMemberId(memberId: MemberId): List<NotificationToken>

    fun findByMemberIdAndToken(
        memberId: MemberId,
        token: String,
    ): NotificationToken?

    fun deleteByToken(token: String)

    /** 같은 기기 토큰이 다른 회원에게 남아 있으면 지운다(한 기기 = 마지막 로그인 계정). */
    fun deleteByTokenExceptMember(
        token: String,
        memberId: MemberId,
    )

    /** 해당 회원이 등록한 그 토큰 행만 지운다(같은 기기의 다른 회원 행은 보존). */
    fun deleteByMemberIdAndToken(
        memberId: MemberId,
        token: String,
    )

    /**
     * 등록 행 ID 가 [id] 이고 주인이 [memberId] 인 행만 삭제 한 문장으로 지운다.
     * 같은 토큰을 지웠다가 다시 등록한 행은 ID 가 달라 지워지지 않는다.
     *
     * @return 지운 행 수(0 또는 1)
     */
    fun deleteByIdAndMemberId(
        id: NotificationTokenId,
        memberId: MemberId,
    ): Int

    fun deleteByMemberId(memberId: MemberId)

    fun findById(id: NotificationTokenId): NotificationToken?

    /** 한 기기가 수신 대상 외의 계정에도 등록된 경우 개인 알림을 보내지 않는다. */
    fun findTokensForRecipients(memberIds: List<MemberId>): List<String>

    fun findByMemberIdIn(memberIds: List<MemberId>): List<NotificationToken>
}
