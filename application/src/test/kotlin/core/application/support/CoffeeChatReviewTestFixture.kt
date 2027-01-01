package core.application.support

import core.application.coffeeChat.review.application.service.CoffeeChatReviewCommandService
import core.application.coffeeChat.review.application.service.CoffeeChatReviewQueryService
import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.port.outbound.CoffeeChatReviewPersistencePort
import core.domain.coffeeChat.review.vo.CoffeeChatReviewId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 커피챗 후기 작성과 작성 상태 조회를 Fake 포트 위에 조립한다. 두 서비스와 도메인 규칙은 실제 구현이다.
 *
 * 기본 약속은 2027-01-04(월) 19:00 KST 다. 작성 기간은 2027-01-05(화) 00:00 KST 부터 2027-01-07(목) 00:00 KST 직전까지이고,
 * 기준 시각 [NOW] 는 그 안인 2027-01-05(화) 12:00 KST 다.
 * 실제 행 잠금·트랜잭션·유니크 제약·외래키는 MySQL 통합 테스트에서 검증한다.
 */
class CoffeeChatReviewTestFixture {
    val clock = MutableClock(NOW)

    /** 회원 행 잠금과 저장소 호출을 순서대로 남긴다. */
    val events = mutableListOf<String>()
    val members = FakeMemberProfileLockPort(events)
    val requests = FakeCoffeeChatRequestPersistencePort(events)
    val reviews = FakeCoffeeChatReviewPersistencePort(events)
    val commandService = CoffeeChatReviewCommandService(requests, reviews, members, clock)
    val queryService = CoffeeChatReviewQueryService(requests, reviews, clock)

    /** 회원 행을 만든다. */
    fun member(
        memberId: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: Instant? = null,
        testAccount: Boolean = false,
    ): MemberId {
        members.profiles[memberId] =
            MemberProfile(
                memberId = memberId,
                name = "디퍼$memberId",
                part = MemberPart.SERVER,
                status = status,
                deletedAt = deletedAt,
                completedAt = Instant.parse("2026-01-01T00:00:00Z"),
                isTestAccount = testAccount,
            )
        return MemberId(memberId)
    }

    /** 신청 한 건을 직접 넣는다. 기본은 [MEETING_AT] 에 만나기로 확정된 약속이다. */
    fun appointment(
        requesterId: Long,
        receiverId: Long,
        status: CoffeeChatRequestStatus = CoffeeChatRequestStatus.CONFIRMED,
        confirmedStartAt: Instant? = MEETING_AT.takeIf { status == CoffeeChatRequestStatus.CONFIRMED },
    ): CoffeeChatRequest =
        requests.put(
            cohortId = CoffeeChatRequestTestFixture.COHORT,
            requesterId = MemberId(requesterId),
            receiverId = MemberId(receiverId),
            status = status,
            requestedAt = REQUESTED_AT,
            statusChangedAt = REQUESTED_AT,
            responseDueAt = REQUESTED_AT.plus(CoffeeChatRequest.RESPONSE_PERIOD),
            requestKey = null,
            firstProposedAt = MEETING_AT,
            secondProposedAt = MEETING_AT.plusSeconds(3600),
            confirmedStartAt = confirmedStartAt,
        )

    companion object {
        /** 2027-01-04(월) 19:00 KST */
        val MEETING_AT: Instant = Instant.parse("2027-01-04T10:00:00Z")

        /** 2027-01-05(화) 00:00 KST. 작성 기간의 시작(포함). */
        val OPENS_AT: Instant = Instant.parse("2027-01-04T15:00:00Z")

        /** 2027-01-07(목) 00:00 KST. 작성 기한(이 시각부터 쓸 수 없다). */
        val CLOSES_AT: Instant = Instant.parse("2027-01-06T15:00:00Z")

        /** 2027-01-05(화) 12:00 KST */
        val NOW: Instant = Instant.parse("2027-01-05T03:00:00Z")
        val REQUESTED_AT: Instant = Instant.parse("2026-12-29T03:00:00Z")
        const val COMMENT = "포트폴리오 구성에 대한 이야기가 큰 도움이 됐어요."

        fun met(
            keywords: List<CoffeeChatReviewKeyword?>? = listOf(CoffeeChatReviewKeyword.COMFORTABLE),
            comment: String? = null,
        ) = CoffeeChatReviewWriteRequest(CoffeeChatReviewType.MET, keywords, comment)

        fun noShow(
            keywords: List<CoffeeChatReviewKeyword?>? = null,
            comment: String? = null,
        ) = CoffeeChatReviewWriteRequest(CoffeeChatReviewType.NO_SHOW, keywords, comment)
    }
}

/**
 * 인메모리 커피챗 후기 저장소. (신청, 작성자) 유니크 키를 흉내 내 이미 있으면 저장하지 않고 null 을 돌려준다.
 * [events] 에 호출을 남겨 회원 행 잠금보다 먼저 판정용 조회를 하지 않는지 확인할 수 있게 한다.
 */
class FakeCoffeeChatReviewPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatReviewPersistencePort {
    /**
     * true 로 두면 조회가 빈 결과를 돌려준다. 서비스의 조회가 보지 못한 후기를 유니크 키가 막는 상황
     * (회원 행 잠금을 거치지 않은 저장이 먼저 끼어든 경우)을 만들 때 쓴다.
     */
    var hideFromQueries = false

    private var sequence = 0L
    private val rows = linkedMapOf<Long, CoffeeChatReview>()

    @Synchronized
    override fun save(review: CoffeeChatReview): CoffeeChatReview? {
        events += "saveReview:${review.requestId}:${review.writerId}"
        if (rows.values.any { it.requestId == review.requestId && it.writerId == review.writerId }) return null
        val saved = review.withId(CoffeeChatReviewId(++sequence))
        rows[sequence] = saved
        return saved
    }

    @Synchronized
    override fun findAllByRequestId(requestId: CoffeeChatRequestId): List<CoffeeChatReview> {
        events += "findReviews:$requestId"
        if (hideFromQueries) return emptyList()
        return rows.values.filter { it.requestId == requestId }
    }

    @Synchronized
    fun all(): List<CoffeeChatReview> = rows.values.toList()
}
