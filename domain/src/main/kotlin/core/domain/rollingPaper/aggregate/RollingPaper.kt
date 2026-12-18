package core.domain.rollingPaper.aggregate

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.inbound.command.RollingPaperWriteCommand
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import java.time.Instant

/**
 * 롤링페이퍼(RollingPaper) 도메인 모델.
 *
 * 한 장의 메시지를 나타낸다. 보낸/받는 사람은 회원 id 가 아니라 **참여자 id**([RollingPaperMemberId])다
 * (회원·외부인 모두 참여자 1행을 가진다 — [RollingPaperMember] 참고).
 * - 같은 사람에게 여러 장 작성할 수 있다(발신자-수신자 UNIQUE 없음).
 * - 수정·삭제 API 는 없다. [deletedAt] 은 운영진이 신고된 글을 숨길 때만 쓰며 조회는 `deletedAt IS NULL` 을 건다.
 * - 답장은 추론하지 않고 원본 글([replyToId])을 명시해 표현한다. [isReply] 는 그 유무로 계산한다.
 */
class RollingPaper(
    val id: RollingPaperId? = null,
    val senderId: RollingPaperMemberId,
    val receiverId: RollingPaperMemberId,
    val cohortId: CohortId,
    val stationery: RollingPaperStationery,
    val visibility: RollingPaperVisibility,
    val content: String,
    val replyToId: RollingPaperId? = null,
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

    init {
        require(senderId != receiverId) { "본인에게는 작성할 수 없습니다. participantId=$senderId" }
    }

    /** 답장 여부. 원본 글 참조([replyToId])가 있으면 답장이다. */
    val isReply: Boolean
        get() = replyToId != null

    /** 받은 사람이 상세(07-2)를 열 때 한 장 읽음 처리. 이미 읽었으면 덮어쓰지 않는다(여러 번 호출해도 결과 동일). */
    fun markRead() {
        if (readAt == null) readAt = Instant.now()
    }

    /**
     * 보는 사람 기준 내용 공개 여부(viewFor 마스킹).
     * 공개글(PUBLIC)이거나 보는 사람이 작성자·수신자 **참여자**이면 보인다.
     * [viewerId] 가 null(참여자 행이 없는 비로그인·미참여자)이면 제3자로 보고 PUBLIC 만 공개한다.
     */
    fun isContentVisibleTo(viewerId: RollingPaperMemberId?): Boolean =
        visibility == RollingPaperVisibility.PUBLIC || viewerId == senderId || viewerId == receiverId

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RollingPaper) return false
        // 저장 전(id == null) 서로 다른 인스턴스는 참조 동일성(this === other)으로만 같다고 본다.
        return id != null && id == other.id
    }

    override fun hashCode(): Int = id?.hashCode() ?: 0

    override fun toString(): String =
        "RollingPaper(id=$id, senderId=$senderId, receiverId=$receiverId, replyToId=$replyToId)"

    companion object {
        /** rolling_papers.content 컬럼 길이(코드포인트 기준). 컬럼과 묶여 있어 설정값이 아닌 도메인 상수로 둔다. */
        const val MAX_CONTENT_LENGTH = 200

        /**
         * 작성. 답장이면 [RollingPaperWriteCommand.replyToId] 에 원본 글 id 가 들어 있다(판정은 호출 측에서 끝낸다).
         * 내용 길이·형식 검증은 서비스에서 [MAX_CONTENT_LENGTH] 로 수행한다.
         */
        fun create(command: RollingPaperWriteCommand): RollingPaper = create(command, Instant.now())

        /**
         * 작성 시각을 지정해 만든다. '롤페와 함께 초대장' 받기처럼 작성 시각이 **보낸 사람이 쓴 시각**이어야 하는 경우에 쓴다
         * (받는 사람이 받은 시각이 아니라). 그 외에는 [createdAt] 을 생략한 오버로드가 now 를 쓴다.
         */
        fun create(
            command: RollingPaperWriteCommand,
            createdAt: Instant,
        ): RollingPaper =
            RollingPaper(
                senderId = command.senderId,
                receiverId = command.receiverId,
                cohortId = command.cohortId,
                stationery = command.stationery,
                visibility = command.visibility,
                content = command.content,
                replyToId = command.replyToId,
                requestKey = command.requestKey,
                createdAt = createdAt,
            )
    }
}
