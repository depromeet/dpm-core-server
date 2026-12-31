package core.domain.coffeeChat.request.aggregate

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRequestContent
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 커피챗 신청 한 건. 신청자가 상대에게 이야기·장소·오픈채팅 링크와 함께 후보 일시 두 개를 제안한 기록이다.
 *
 * - 신청이 만들어진 기수를 함께 남긴다([cohortId]). 대기 한도·중복·재신청 제한은 기수로 나누지 않고 회원 기준으로 따진다.
 * - 일정 제안은 회차([CoffeeChatProposalRound])로 따로 쌓는다. 이 객체는 최초 회차([firstRound])와
 *   지금 응답을 기다리는 회차의 번호·기한([currentRoundNo], [responseDueAt])을 함께 들고 있다.
 * - [statusChangedAt] 은 지금 상태가 된 시각이다. 거절된 신청의 재신청 제한은 이 시각부터 센다.
 * - 오픈채팅 링크는 일정이 확정된 뒤 두 당사자에게만 보여 준다. 대기 중인 신청의 어떤 응답에도 넣지 않는다.
 * - [requesterIsTestAccount] 는 신청할 때 신청자가 QA 계정이었는지다. 통계에서 QA 계정의 신청을 빼는 데만 쓰고 응답에는 넣지 않는다.
 *   탈퇴하면 가입 이메일이 익명 주소로 바뀌어 나중에는 알 수 없으므로 신청할 때 남기고, 그 뒤로는 바꾸지 않는다.
 *
 * 로그에 이야기와 링크가 남지 않도록 [toString] 은 식별에 필요한 값만 내보낸다.
 */
class CoffeeChatRequest private constructor(
    val id: CoffeeChatRequestId?,
    val cohortId: CohortId,
    val requesterId: MemberId,
    val requesterIsTestAccount: Boolean,
    val receiverId: MemberId,
    val status: CoffeeChatRequestStatus,
    val statusChangedAt: Instant,
    val story: String,
    val place: CoffeeChatPlace,
    val openChatUrl: CoffeeChatOpenChatUrl,
    val requestKey: CoffeeChatRequestKey?,
    val requestedAt: Instant,
    val currentRoundNo: Int,
    val responseDueAt: Instant,
    val firstRound: CoffeeChatProposalRound,
) {
    /** 저장된 신청의 ID. 저장 전에는 없다. */
    fun requireId(): CoffeeChatRequestId = checkNotNull(id) { "coffee chat request is not saved yet" }

    fun withId(id: CoffeeChatRequestId): CoffeeChatRequest =
        CoffeeChatRequest(
            id = id,
            cohortId = cohortId,
            requesterId = requesterId,
            requesterIsTestAccount = requesterIsTestAccount,
            receiverId = receiverId,
            status = status,
            statusChangedAt = statusChangedAt,
            story = story,
            place = place,
            openChatUrl = openChatUrl,
            requestKey = requestKey,
            requestedAt = requestedAt,
            currentRoundNo = currentRoundNo,
            responseDueAt = responseDueAt,
            firstRound = firstRound,
        )

    /**
     * [now] 에 보여 줄 상태. 응답 기한이 지난 대기 신청은 저장된 값이 아직 PENDING 이어도 만료다.
     * 신청 이력 판정([core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy])과 같은 경계를 쓴다.
     */
    fun statusAt(now: Instant): CoffeeChatRequestStatus =
        if (status == CoffeeChatRequestStatus.PENDING && !responseDueAt.isAfter(now)) {
            CoffeeChatRequestStatus.EXPIRED
        } else {
            status
        }

    /**
     * 처음 신청할 때 보낸 내용이 [content] 와 같은지. 같은 요청 키로 다시 들어온 요청이 재전송인지 가릴 때 쓴다.
     * 일정은 최초 회차의 두 후보를 순서까지 비교한다. 그 뒤에 오간 되제안은 처음 보낸 내용이 아니므로 보지 않는다.
     */
    fun wasSubmittedWith(content: CoffeeChatRequestContent): Boolean =
        receiverId == content.receiverId &&
            story == content.story &&
            firstRound.firstProposedAt == content.firstProposedAt &&
            firstRound.secondProposedAt == content.secondProposedAt &&
            place == content.place &&
            openChatUrl == content.openChatUrl

    override fun toString(): String =
        "CoffeeChatRequest(id=$id, cohortId=$cohortId, requesterId=$requesterId, receiverId=$receiverId, " +
            "status=$status, currentRoundNo=$currentRoundNo)"

    companion object {
        /**
         * 최초 신청에 상대가 응답할 수 있는 기간. 응답 기한은 신청 시각에 이 기간을 더한 시각이다.
         * 날짜 경계(자정)로 올리거나 내리지 않고 시각 그대로 더한다.
         */
        val RESPONSE_PERIOD: Duration = Duration.ofDays(7)

        /**
         * 새 신청을 만든다. 상태는 대기, 1회차의 제안자는 신청자, 응답자는 상대다.
         * 시각은 DB 정밀도(마이크로초)에 맞춰 자른다. 저장한 값과 다시 읽은 값이 같아야 하기 때문이다.
         */
        fun submit(
            cohortId: CohortId,
            requesterId: MemberId,
            requesterIsTestAccount: Boolean,
            content: CoffeeChatRequestContent,
            requestKey: CoffeeChatRequestKey?,
            now: Instant,
        ): CoffeeChatRequest {
            require(requesterId != content.receiverId) { "requester and receiver must differ" }
            val requestedAt = now.truncatedTo(ChronoUnit.MICROS)
            val responseDueAt = requestedAt.plus(RESPONSE_PERIOD)
            return CoffeeChatRequest(
                id = null,
                cohortId = cohortId,
                requesterId = requesterId,
                requesterIsTestAccount = requesterIsTestAccount,
                receiverId = content.receiverId,
                status = CoffeeChatRequestStatus.PENDING,
                statusChangedAt = requestedAt,
                story = content.story,
                place = content.place,
                openChatUrl = content.openChatUrl,
                requestKey = requestKey,
                requestedAt = requestedAt,
                currentRoundNo = CoffeeChatProposalRound.FIRST_ROUND_NO,
                responseDueAt = responseDueAt,
                firstRound =
                    CoffeeChatProposalRound(
                        roundNo = CoffeeChatProposalRound.FIRST_ROUND_NO,
                        proposerId = requesterId,
                        responderId = content.receiverId,
                        firstProposedAt = content.firstProposedAt,
                        secondProposedAt = content.secondProposedAt,
                        responseDueAt = responseDueAt,
                    ),
            )
        }

        /** 저장소에서 읽은 값을 그대로 복원한다. */
        fun restore(
            id: CoffeeChatRequestId,
            cohortId: CohortId,
            requesterId: MemberId,
            requesterIsTestAccount: Boolean,
            receiverId: MemberId,
            status: CoffeeChatRequestStatus,
            statusChangedAt: Instant,
            story: String,
            place: CoffeeChatPlace,
            openChatUrl: CoffeeChatOpenChatUrl,
            requestKey: CoffeeChatRequestKey?,
            requestedAt: Instant,
            currentRoundNo: Int,
            responseDueAt: Instant,
            firstRound: CoffeeChatProposalRound,
        ): CoffeeChatRequest =
            CoffeeChatRequest(
                id = id,
                cohortId = cohortId,
                requesterId = requesterId,
                requesterIsTestAccount = requesterIsTestAccount,
                receiverId = receiverId,
                status = status,
                statusChangedAt = statusChangedAt,
                story = story,
                place = place,
                openChatUrl = openChatUrl,
                requestKey = requestKey,
                requestedAt = requestedAt,
                currentRoundNo = currentRoundNo,
                responseDueAt = responseDueAt,
                firstRound = firstRound,
            )
    }
}
