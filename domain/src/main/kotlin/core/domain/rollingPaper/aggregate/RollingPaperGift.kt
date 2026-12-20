package core.domain.rollingPaper.aggregate

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperGiftId
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import java.time.Instant

/**
 * 롤페와 함께 초대장(gift) 한 건. "롤페와 함께 초대장 보내기"(#832, 보내는 쪽 #836).
 *
 * 받는 사람을 모른 채 롤페를 먼저 쓰고 링크([token])로 공유한다. 받히면 실제 [RollingPaper] 로 전환된다(받기는 다음 PR).
 * - [senderId] 는 보낸 사람의 **참여자 id**([RollingPaperMemberId], 회원·외부인 공통). 받는 사람은 아직 이름 문자열([recipientName])뿐이다.
 * - 한 사람이 여러 gift 를 만들 수 있고 gift 마다 [token] 이 다르다. 중복 전송 방지는 UNIQUE(sender_id, request_key) 로만 막는다.
 * - 상태 전이: [RollingPaperGiftStatus] DRAFT → SENT([confirm]) → CLAIMED(다음 PR). 보낸 탭에는 SENT 만 보인다.
 */
class RollingPaperGift(
    val id: RollingPaperGiftId? = null,
    val cohortId: CohortId,
    val senderId: RollingPaperMemberId,
    val recipientName: String,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val content: String,
    val token: String,
    val requestKey: String,
    status: RollingPaperGiftStatus = RollingPaperGiftStatus.DRAFT,
    rollingPaperId: RollingPaperId? = null,
    sentAt: Instant? = null,
    claimedAt: Instant? = null,
    createdAt: Instant? = null,
    updatedAt: Instant? = null,
    hiddenAt: Instant? = null,
) {
    var status: RollingPaperGiftStatus = status
        private set

    var rollingPaperId: RollingPaperId? = rollingPaperId
        private set

    var sentAt: Instant? = sentAt
        private set

    var claimedAt: Instant? = claimedAt
        private set

    var createdAt: Instant? = createdAt
        private set

    var updatedAt: Instant? = updatedAt
        private set

    /** 보낸 목록에서 숨긴 시각. null 이면 pendingRollingPapers 에 노출, 값이 있으면 목록에서만 제외(링크·받기는 그대로). */
    var hiddenAt: Instant? = hiddenAt
        private set

    /**
     * 공유 완료 확인. DRAFT 일 때만 SENT 로 바꾸고 [sentAt] 을 채운다. 이미 SENT·CLAIMED 면 아무것도 하지 않는다(멱등).
     * 실제로 바뀌었으면 true(저장 필요), 아니면 false 를 돌려준다.
     */
    fun confirm(now: Instant): Boolean {
        if (status != RollingPaperGiftStatus.DRAFT) return false
        status = RollingPaperGiftStatus.SENT
        sentAt = now
        updatedAt = now
        return true
    }

    /**
     * 받기. 받히면 CLAIMED 로 바꾸고 연결된 [RollingPaper] id 와 [claimedAt] 을 채운다.
     * DRAFT(공유만 하고 '완료'를 안 누른 경우)에서도 받을 수 있다. 이미 CLAIMED 면 멱등·충돌 판정은 서비스가
     * 미리 끝내고 호출하므로, 여기서는 CLAIMED 재진입을 허용하지 않는다(상태 불변식 위반 → IllegalStateException).
     */
    fun claim(
        rollingPaperId: RollingPaperId,
        now: Instant,
    ) {
        check(status != RollingPaperGiftStatus.CLAIMED) { "이미 받힌 gift 는 다시 받을 수 없습니다: id=$id" }
        status = RollingPaperGiftStatus.CLAIMED
        this.rollingPaperId = rollingPaperId
        claimedAt = now
        updatedAt = now
    }

    /**
     * 보낸 목록에서 지우기(숨기기). 상태·링크는 건드리지 않고 [hiddenAt] 만 채워 목록에서만 뺀다.
     * - 이미 받힌(CLAIMED) gift 는 일반 보낸 롤페라 지울 수 없다 → 상태 불변식 위반(IllegalStateException).
     *   멱등·충돌 판정(409-04)은 서비스가 미리 끝내고 호출하므로, 여기서는 방어적으로 막기만 한다.
     * - 이미 숨겼으면 아무것도 하지 않고 false(변화 없음 → 저장 불필요), 처음 숨기면 true 를 돌려준다.
     */
    fun hide(now: Instant): Boolean {
        check(status != RollingPaperGiftStatus.CLAIMED) { "이미 받힌 gift 는 숨길 수 없습니다: id=$id" }
        if (hiddenAt != null) return false
        hiddenAt = now
        updatedAt = now
        return true
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RollingPaperGift) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String = "RollingPaperGift(id=$id, senderId=$senderId, token=$token, status=$status)"

    companion object {
        /**
         * 만들기. [recipientName] 은 서비스에서 [core.domain.rollingPaper.service.RollingPaperRecipientName] 로 정규화한 값,
         * [token] 은 [core.domain.rollingPaper.service.InviteSlugGenerator] 로 만든 값을 넣는다. 상태는 DRAFT 로 시작한다.
         */
        fun create(
            cohortId: CohortId,
            senderId: RollingPaperMemberId,
            recipientName: String,
            stationery: RollingPaperStationery,
            visibility: RollingPaperVisibility,
            content: String,
            token: String,
            requestKey: String,
            now: Instant,
        ): RollingPaperGift =
            RollingPaperGift(
                cohortId = cohortId,
                senderId = senderId,
                recipientName = recipientName,
                stationery = stationery,
                visibility = visibility,
                content = content,
                token = token,
                requestKey = requestKey,
                status = RollingPaperGiftStatus.DRAFT,
                createdAt = now,
            )
    }
}
