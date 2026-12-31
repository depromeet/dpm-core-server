package core.domain.coffeeChat.request.aggregate

import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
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
 *   지금 응답을 기다리는 회차([currentRound])를 함께 들고 있다. [currentRoundNo], [responseDueAt] 은 지금 회차의 값이다.
 *   되제안 기능이 생기기 전까지 두 회차는 같다.
 * - 신청 방향(누가 보냈고 누가 받았는지)은 [requesterId], [receiverId] 로 고정이고, 지금 누가 응답할 차례인지는
 *   지금 회차의 응답자로 본다. 둘은 서로 다른 값이다.
 * - [statusChangedAt] 은 지금 상태가 된 시각이다. 거절된 신청의 재신청 제한은 이 시각부터 센다.
 * - [firstViewedAt] 은 받은 회원이 신청을 처음 열어 본 시각이다. 알림을 읽은 것과는 별개이며 한 번 남으면 바뀌지 않는다.
 * - [confirmedStartAt] 은 확정된 약속의 시작 시각이다. 확정되기 전에는 없다.
 * - 오픈채팅 링크는 일정이 확정된 동안 두 당사자에게만 보여 준다([openChatUrlFor]).
 * - 거절 사유는 이 객체에 싣지 않는다. 저장만 하는 값이라 다시 읽을 일이 없다.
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
    val currentRound: CoffeeChatProposalRound,
    val firstViewedAt: Instant?,
    val confirmedStartAt: Instant?,
) {
    /** 저장된 신청의 ID. 저장 전에는 없다. */
    fun requireId(): CoffeeChatRequestId = checkNotNull(id) { "coffee chat request is not saved yet" }

    fun withId(id: CoffeeChatRequestId): CoffeeChatRequest = copy(id = id)

    /**
     * [now] 에 보여 줄 상태. 응답 기한이 지난 대기 신청은 저장된 값이 아직 PENDING 이어도 만료다.
     * 신청 이력 판정([core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy])과 같은 경계를 쓴다.
     * 상세 응답, 응답·철회·열람의 기한 판정, 알림함의 행동 조회가 모두 이 값을 쓴다.
     */
    fun statusAt(now: Instant): CoffeeChatRequestStatus =
        if (status == CoffeeChatRequestStatus.PENDING && !responseDueAt.isAfter(now)) {
            CoffeeChatRequestStatus.EXPIRED
        } else {
            status
        }

    /** [memberId] 가 이 신청의 두 당사자(신청자, 받은 회원) 중 한 명인지. */
    fun isParty(memberId: MemberId): Boolean = memberId == requesterId || memberId == receiverId

    /** 당사자 [memberId] 의 상대. 당사자가 아니면 예외다. */
    fun counterpartOf(memberId: MemberId): MemberId {
        require(isParty(memberId)) { "member is not a party of this coffee chat request" }
        return if (memberId == requesterId) receiverId else requesterId
    }

    /** 당사자 [memberId] 가 본 신청의 방향. 회차가 바뀌어도 처음 신청한 쪽을 기준으로 한다. */
    fun directionFor(memberId: MemberId): CoffeeChatRequestDirection {
        require(isParty(memberId)) { "member is not a party of this coffee chat request" }
        return if (memberId == requesterId) CoffeeChatRequestDirection.SENT else CoffeeChatRequestDirection.RECEIVED
    }

    /** [memberId] 가 지금 회차의 응답자인지. 상태와 무관하게 회차만 본다(끝난 신청에서는 마지막 회차의 응답자다). */
    fun isCurrentResponder(memberId: MemberId): Boolean = memberId == currentRound.responderId

    /**
     * 당사자 [memberId] 가 [now] 에 할 수 있는 행동. 화면 표시용이며 실제 요청에서는 서비스가 다시 판정한다.
     * 이 신청의 상태·회차·후보 일시만 본다. 두 당사자의 활동 자격과 다른 확정 약속과의 충돌은 여기서 보지 않으므로,
     * 수락이 목록에 있어도 수락 요청은 자격·충돌 검사에서 거절될 수 있다.
     *
     * - 응답을 기다리는 신청([statusAt] 이 PENDING)에서만 행동이 있다.
     * - 지금 회차의 응답자는 거절할 수 있고, 아직 지나지 않은 후보 일시가 하나라도 있으면 수락할 수 있다.
     *   두 후보가 모두 지났어도 신청은 응답 기한까지 대기로 남는다(일찍 만료시키지 않는다).
     * - 처음 신청한 회원은 철회할 수 있다.
     * 당사자가 아니면 빈 목록이다.
     */
    fun availableActionsFor(
        memberId: MemberId,
        now: Instant,
    ): List<CoffeeChatRequestAction> {
        if (!isParty(memberId) || statusAt(now) != CoffeeChatRequestStatus.PENDING) return emptyList()
        val actions = mutableListOf<CoffeeChatRequestAction>()
        if (isCurrentResponder(memberId)) {
            if (currentRound.proposedTimes.any { it.isAfter(now) }) actions += CoffeeChatRequestAction.ACCEPT
            actions += CoffeeChatRequestAction.REJECT
        }
        if (memberId == requesterId) actions += CoffeeChatRequestAction.WITHDRAW
        return actions
    }

    /**
     * 당사자 [memberId] 에게 보여 줄 오픈채팅 링크. 일정이 확정된 상태에서만 준다.
     * 대기·거절·철회·만료 상태이거나 당사자가 아니면 null 이다.
     */
    fun openChatUrlFor(memberId: MemberId): CoffeeChatOpenChatUrl? =
        openChatUrl.takeIf { status == CoffeeChatRequestStatus.CONFIRMED && isParty(memberId) }

    /** 지금 회차의 후보 [startAt] 으로 일정을 확정한 신청. 응답을 기다리는 신청에서만 부른다. */
    fun confirmed(
        startAt: Instant,
        now: Instant,
    ): CoffeeChatRequest {
        requirePendingAt(now)
        require(currentRound.offers(startAt)) { "start time is not offered in the current round" }
        return copy(
            status = CoffeeChatRequestStatus.CONFIRMED,
            statusChangedAt = now.truncatedTo(ChronoUnit.MICROS),
            confirmedStartAt = startAt,
        )
    }

    /** 응답자가 거절한 신청. 응답을 기다리는 신청에서만 부른다. */
    fun rejected(now: Instant): CoffeeChatRequest = closed(CoffeeChatRequestStatus.REJECTED, now)

    /** 신청자가 거둔 신청. 응답을 기다리는 신청에서만 부른다. */
    fun withdrawn(now: Instant): CoffeeChatRequest = closed(CoffeeChatRequestStatus.WITHDRAWN, now)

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

    private fun closed(
        status: CoffeeChatRequestStatus,
        now: Instant,
    ): CoffeeChatRequest {
        requirePendingAt(now)
        return copy(status = status, statusChangedAt = now.truncatedTo(ChronoUnit.MICROS))
    }

    private fun requirePendingAt(now: Instant) {
        check(statusAt(now) == CoffeeChatRequestStatus.PENDING) { "coffee chat request is not pending" }
    }

    private fun copy(
        id: CoffeeChatRequestId? = this.id,
        status: CoffeeChatRequestStatus = this.status,
        statusChangedAt: Instant = this.statusChangedAt,
        confirmedStartAt: Instant? = this.confirmedStartAt,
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
            currentRound = currentRound,
            firstViewedAt = firstViewedAt,
            confirmedStartAt = confirmedStartAt,
        )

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
            val firstRound =
                CoffeeChatProposalRound(
                    roundNo = CoffeeChatProposalRound.FIRST_ROUND_NO,
                    proposerId = requesterId,
                    responderId = content.receiverId,
                    firstProposedAt = content.firstProposedAt,
                    secondProposedAt = content.secondProposedAt,
                    responseDueAt = responseDueAt,
                )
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
                currentRoundNo = firstRound.roundNo,
                responseDueAt = responseDueAt,
                firstRound = firstRound,
                currentRound = firstRound,
                firstViewedAt = null,
                confirmedStartAt = null,
            )
        }

        /**
         * 저장소에서 읽은 값을 그대로 복원한다.
         * [currentRound] 를 주지 않으면 최초 회차가 지금 회차다(되제안이 없는 신청).
         */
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
            currentRound: CoffeeChatProposalRound = firstRound,
            firstViewedAt: Instant? = null,
            confirmedStartAt: Instant? = null,
        ): CoffeeChatRequest {
            require(currentRound.roundNo == currentRoundNo) { "current round does not match current round number" }
            return CoffeeChatRequest(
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
                currentRound = currentRound,
                firstViewedAt = firstViewedAt,
                confirmedStartAt = confirmedStartAt,
            )
        }
    }
}
