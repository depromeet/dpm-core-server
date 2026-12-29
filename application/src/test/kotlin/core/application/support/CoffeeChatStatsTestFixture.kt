package core.application.support

import core.application.coffeeChat.stats.application.service.CoffeeChatStatsQueryService
import core.application.memberProfile.presentation.request.BusinessCardSaveRequest
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.stats.port.outbound.CoffeeChatStatsPersistencePort
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedRequestTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReceivedReviewTally
import core.domain.coffeeChat.stats.port.outbound.query.CoffeeChatReviewAggregationCriteria
import core.domain.member.vo.MemberId
import java.time.Duration
import java.time.Instant

/**
 * 명함의 커피챗 지표 조회를 Fake 포트 위에 조립한다. 서비스와 도메인 규칙, 명함 접근 규칙은 실제 구현이다.
 *
 * 기준 시각 [NOW] 는 2027-01-20(수) 12:00 KST 다. 작성 기간이 끝난 약속의 기본 일시는 2027-01-04(월) 19:00 KST
 * (작성 기한 2027-01-07 00:00 KST)다.
 * 집계 SQL(방향, 묶어 세기, 인덱스)은 MySQL 통합 테스트가 검증한다. 여기서는 규칙과 응답 조립을 본다.
 */
class CoffeeChatStatsTestFixture {
    val clock = MutableClock(NOW)
    val cards = BusinessCardTestFixture()
    val stats = FakeCoffeeChatStatsPersistencePort()
    val service = CoffeeChatStatsQueryService(cards.queryService, stats, clock)

    /** 현재 기수 활동 회원. [card] 가 true 면 명함을 등록한다. */
    fun deeper(
        memberId: Long,
        card: Boolean = true,
    ): MemberId {
        val id = cards.deeper(memberId)
        if (card) {
            cards.commandService.saveMyBusinessCard(id, BusinessCardSaveRequest(null, null, null, emptyList()))
        }
        return id
    }

    companion object {
        /** 2027-01-20(수) 12:00 KST */
        val NOW: Instant = Instant.parse("2027-01-20T03:00:00Z")

        /** 2027-01-04(월) 19:00 KST. 작성 기한은 2027-01-07 00:00 KST 다. */
        val MEETING_AT: Instant = Instant.parse("2027-01-04T10:00:00Z")
    }
}

/**
 * 인메모리 커피챗 지표 저장소. 신청과 후기를 직접 넣고, 저장소가 맡은 일(방향을 가려 묶어 세기, 넘겨받은 조건 걸기)만 흉내 낸다.
 * 무엇을 응답으로 보고 어떤 후기를 넣을지는 실제 도메인 규칙이 정한다.
 * [calls] 에 조회마다 받은 판정 시각과 조건을 남겨, 한 요청이 같은 시각으로 조회마다 한 번씩만 부르는지 볼 수 있게 한다.
 */
class FakeCoffeeChatStatsPersistencePort : CoffeeChatStatsPersistencePort {
    data class RequestRow(
        val requesterId: Long,
        val receiverId: Long,
        val status: CoffeeChatRequestStatus,
        val requestedAt: Instant,
        val statusChangedAt: Instant,
        val responseDueAt: Instant,
        val confirmedStartAt: Instant?,
    )

    data class ReviewRow(
        val requestId: Long,
        val writerId: Long,
        val type: CoffeeChatReviewType,
        val keywords: List<CoffeeChatReviewKeyword>,
        val comment: String?,
    )

    val calls = mutableListOf<String>()

    private var sequence = 0L
    private val requests = linkedMapOf<Long, RequestRow>()
    private val reviews = mutableListOf<ReviewRow>()

    /** 신청 한 건. [respondedAfter] 는 신청 시각부터 지금 상태가 될 때까지 걸린 시간이다. */
    @Synchronized
    fun request(
        requesterId: Long,
        receiverId: Long,
        status: CoffeeChatRequestStatus,
        requestedAt: Instant,
        respondedAfter: Duration = Duration.ZERO,
        responseDueAt: Instant = requestedAt.plus(CoffeeChatRequest.RESPONSE_PERIOD),
        confirmedStartAt: Instant? = null,
    ): Long {
        requests[++sequence] =
            RequestRow(
                requesterId = requesterId,
                receiverId = receiverId,
                status = status,
                requestedAt = requestedAt,
                statusChangedAt = requestedAt.plus(respondedAfter),
                responseDueAt = responseDueAt,
                confirmedStartAt = confirmedStartAt,
            )
        return sequence
    }

    /** [meetingAt] 에 만나기로 확정된 약속. */
    @Synchronized
    fun appointment(
        requesterId: Long,
        receiverId: Long,
        meetingAt: Instant = CoffeeChatStatsTestFixture.MEETING_AT,
    ): Long =
        request(
            requesterId = requesterId,
            receiverId = receiverId,
            status = CoffeeChatRequestStatus.CONFIRMED,
            requestedAt = meetingAt.minus(Duration.ofDays(5)),
            respondedAfter = Duration.ofHours(1),
            confirmedStartAt = meetingAt,
        )

    @Synchronized
    fun review(
        requestId: Long,
        writerId: Long,
        type: CoffeeChatReviewType = CoffeeChatReviewType.MET,
        keywords: List<CoffeeChatReviewKeyword> =
            if (type == CoffeeChatReviewType.MET) listOf(CoffeeChatReviewKeyword.COMFORTABLE) else emptyList(),
        comment: String? = null,
    ) {
        reviews += ReviewRow(requestId, writerId, type, keywords, comment)
    }

    @Synchronized
    override fun tallyReceivedRequests(
        receiverId: MemberId,
        now: Instant,
    ): List<CoffeeChatReceivedRequestTally> {
        calls += "requests:$now"
        return requests.values
            .filter { it.receiverId == receiverId.value }
            .groupBy { it.status to !it.responseDueAt.isAfter(now) }
            .map { (key, rows) ->
                CoffeeChatReceivedRequestTally(
                    status = key.first,
                    responseDuePassed = key.second,
                    count = rows.size.toLong(),
                    timeToStatusChange =
                        rows.fold(Duration.ZERO) { total, row ->
                            total.plus(Duration.between(row.requestedAt, row.statusChangedAt))
                        },
                )
            }
    }

    @Synchronized
    override fun tallyReceivedReviews(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): CoffeeChatReceivedReviewTally {
        calls += "reviews:${criteria.confirmedStartBefore}"
        val received = receivedReviews(targetId, criteria)
        val withComment = received.filter { it.comment != null }
        return CoffeeChatReceivedReviewTally(
            reviewCount = received.size.toLong(),
            writerCount = received.map { it.writerId }.distinct().size.toLong(),
            commentCount = withComment.size.toLong(),
            commentWriterCount = withComment.map { it.writerId }.distinct().size.toLong(),
        )
    }

    @Synchronized
    override fun countReceivedReviewKeywords(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): Map<CoffeeChatReviewKeyword, Long> {
        calls += "keywords:${criteria.confirmedStartBefore}"
        return receivedReviews(targetId, criteria)
            .flatMap { it.keywords }
            .groupingBy { it }
            .eachCount()
            .mapValues { it.value.toLong() }
    }

    /** [targetId] 가 당사자인 확정 약속에서 상대가 쓴 후기 가운데 조건에 맞는 것. */
    private fun receivedReviews(
        targetId: MemberId,
        criteria: CoffeeChatReviewAggregationCriteria,
    ): List<ReviewRow> =
        reviews.filter { review ->
            val request = requests.getValue(review.requestId)
            val counterpartId =
                when (targetId.value) {
                    request.requesterId -> request.receiverId
                    request.receiverId -> request.requesterId
                    else -> return@filter false
                }
            val startAt = request.confirmedStartAt
            request.status == CoffeeChatRequestStatus.CONFIRMED &&
                startAt != null &&
                startAt.isBefore(criteria.confirmedStartBefore) &&
                review.writerId == counterpartId &&
                review.type in criteria.types
        }
}
