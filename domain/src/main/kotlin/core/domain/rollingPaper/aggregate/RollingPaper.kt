package core.domain.rollingPaper.aggregate

import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.inbound.command.RollingPaperWriteCommand
import core.domain.rollingPaper.vo.RollingPaperId
import java.time.Instant

/**
 * 롤링페이퍼(RollingPaper) 도메인 모델.
 *
 * 디퍼가 다른 디퍼에게 보낸 한 장의 메시지를 나타낸다.
 * - 같은 사람에게 여러 장 작성할 수 있다(발신자-수신자 UNIQUE 없음).
 * - 수정·삭제 API 는 없다. [deletedAt] 은 운영진이 신고된 글을 숨길 때만 쓰며 조회는 `deletedAt IS NULL` 을 건다.
 * - [isReply] 는 작성 시점에 서버가 판정해 저장한다([write] 참고).
 */
class RollingPaper(
    val id: RollingPaperId? = null,
    val senderId: MemberId,
    val receiverId: MemberId,
    val cohortId: CohortId,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val content: String,
    val isReply: Boolean,
    val requestKey: String,
    readAt: Instant? = null,
    createdAt: Instant? = null,
    updatedAt: Instant? = null,
    deletedAt: Instant? = null,
) {
    var readAt: Instant? = readAt
        private set

    var createdAt: Instant? = createdAt
        private set

    var updatedAt: Instant? = updatedAt
        private set

    var deletedAt: Instant? = deletedAt
        private set

    /**
     * 보는 사람 기준 내용 공개 여부.
     * 공개글(PUBLIC)이거나 보는 사람이 작성자·수신자이면 내용이 보인다(viewFor 마스킹).
     */
    fun isContentVisibleTo(viewerId: MemberId): Boolean =
        visibility == RollingPaperVisibility.PUBLIC || viewerId == senderId || viewerId == receiverId

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RollingPaper) return false
        // 저장 전(id == null) 서로 다른 인스턴스는 참조 동일성(this === other)으로만 같다고 본다.
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String =
        "RollingPaper(id=$id, senderId=$senderId, receiverId=$receiverId, isReply=$isReply)"

    companion object {
        /** rolling_papers.content 컬럼 길이(코드포인트 기준). 컬럼과 묶여 있어 설정값이 아닌 도메인 상수로 둔다. */
        const val MAX_CONTENT_LENGTH = 200

        /**
         * 작성. [latestBetween] 은 두 사람 사이(양방향) 가장 최근 1건이며, 그게 '받는 사람 → 보내는 사람'이면
         * 이번 글을 답장으로 판정한다. 내용 길이·형식 검증은 서비스에서 [MAX_CONTENT_LENGTH] 로 수행한다.
         */
        fun write(
            command: RollingPaperWriteCommand,
            latestBetween: RollingPaper?,
        ): RollingPaper =
            RollingPaper(
                senderId = command.senderId,
                receiverId = command.receiverId,
                cohortId = command.cohortId,
                stationery = command.stationery,
                visibility = command.visibility,
                content = command.content,
                isReply = isReplyTo(command, latestBetween),
                requestKey = command.requestKey,
                createdAt = Instant.now(),
            )

        private fun isReplyTo(
            command: RollingPaperWriteCommand,
            latestBetween: RollingPaper?,
        ): Boolean =
            latestBetween != null &&
                latestBetween.senderId == command.receiverId &&
                latestBetween.receiverId == command.senderId
    }
}
