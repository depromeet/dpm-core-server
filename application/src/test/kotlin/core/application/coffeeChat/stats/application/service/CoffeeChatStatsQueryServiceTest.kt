package core.application.coffeeChat.stats.application.service

import core.application.coffeeChat.stats.presentation.response.CoffeeChatStatsResponse
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.support.CoffeeChatStatsTestFixture
import core.application.support.CoffeeChatStatsTestFixture.Companion.MEETING_AT
import core.application.support.CoffeeChatStatsTestFixture.Companion.NOW
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.CONFIRMED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.EXPIRED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.PENDING
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.REJECTED
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus.WITHDRAWN
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

class CoffeeChatStatsQueryServiceTest {
    private val fixture = CoffeeChatStatsTestFixture()
    private val stats = fixture.stats
    private val me = fixture.deeper(ME)

    init {
        (2L..6L).forEach { fixture.deeper(it) }
    }

    // ---------- 응답 통계 ----------

    @Test
    fun `받은 신청과 받은 후기가 없으면 신청 건수는 0 이고 비율·평균·요약과 후기 건수는 null, 키워드는 빈 리스트다`() {
        val response = get(me)

        assertThat(response.response.settledRequestCount).isZero()
        assertThat(response.response.respondedInTimeCount).isZero()
        assertThat(response.response.responseRate).isNull()
        assertThat(response.response.averageResponseSeconds).isNull()
        assertReviewsHidden(response)
        assertThat(response.summary).isNull()
    }

    @Test
    fun `수락과 거절을 모두 응답으로 세고 평균 응답 시간은 신청부터 응답까지의 평균이다`() {
        stats.request(2, ME, CONFIRMED, REQUESTED_AT, respondedAfter = Duration.ofHours(2), confirmedStartAt = MEETING_AT)
        stats.request(3, ME, REJECTED, REQUESTED_AT, respondedAfter = Duration.ofHours(5))
        stats.request(4, ME, REJECTED, REQUESTED_AT, respondedAfter = Duration.ofMinutes(30))

        val response = get(me).response

        assertThat(response.settledRequestCount).isEqualTo(3)
        assertThat(response.respondedInTimeCount).isEqualTo(3)
        assertThat(response.responseRate).isEqualTo(100)
        // (2시간 + 5시간 + 30분) ÷ 3 = 2시간 30분
        assertThat(response.averageResponseSeconds).isEqualTo(9_000)
    }

    @Test
    fun `응답 없이 기한이 지난 신청은 저장된 상태가 대기여도 무응답으로 분모에 든다`() {
        stats.request(2, ME, CONFIRMED, REQUESTED_AT, respondedAfter = Duration.ofHours(1), confirmedStartAt = MEETING_AT)
        // 만료 전환이 돌지 않아 대기로 남은 신청과, 만료로 저장된 신청
        stats.request(3, ME, PENDING, REQUESTED_AT)
        stats.request(4, ME, EXPIRED, REQUESTED_AT, respondedAfter = Duration.ofDays(7))

        val response = get(me).response

        assertThat(response.settledRequestCount).isEqualTo(3)
        assertThat(response.respondedInTimeCount).isEqualTo(1)
        assertThat(response.responseRate).isEqualTo(33)
        // 평균은 응답한 한 건만으로 낸다. 만료까지 걸린 7일은 들어가지 않는다.
        assertThat(response.averageResponseSeconds).isEqualTo(3_600)
    }

    @Test
    fun `기한이 남은 대기 신청과 응답 전에 철회된 신청은 분모에서 빠진다`() {
        stats.request(2, ME, REJECTED, REQUESTED_AT, respondedAfter = Duration.ofHours(4))
        stats.request(3, ME, PENDING, requestedAt = NOW.minus(Duration.ofDays(1)))
        stats.request(4, ME, WITHDRAWN, REQUESTED_AT, respondedAfter = Duration.ofHours(1))
        stats.request(5, ME, WITHDRAWN, requestedAt = NOW.minus(Duration.ofDays(1)), respondedAfter = Duration.ofHours(1))

        val response = get(me).response

        assertThat(response.settledRequestCount).isEqualTo(1)
        assertThat(response.respondedInTimeCount).isEqualTo(1)
        assertThat(response.responseRate).isEqualTo(100)
        assertThat(response.averageResponseSeconds).isEqualTo(14_400)
    }

    @Test
    fun `대기와 철회만 있으면 분모가 0 이라 비율과 평균이 null 이다`() {
        stats.request(2, ME, PENDING, requestedAt = NOW.minus(Duration.ofDays(1)))
        stats.request(3, ME, WITHDRAWN, REQUESTED_AT, respondedAfter = Duration.ofHours(1))

        val response = get(me).response

        assertThat(response.settledRequestCount).isZero()
        assertThat(response.respondedInTimeCount).isZero()
        assertThat(response.responseRate).isNull()
        assertThat(response.averageResponseSeconds).isNull()
    }

    @Test
    fun `대기 신청은 응답 기한 정각부터 무응답이고 그 직전까지는 분모에 없다`() {
        val dueAt = NOW.plus(Duration.ofHours(3))
        stats.request(2, ME, PENDING, requestedAt = dueAt.minus(Duration.ofDays(7)), responseDueAt = dueAt)

        fixture.clock.now = dueAt.minus(1, ChronoUnit.MICROS)
        assertThat(get(me).response.settledRequestCount).isZero()
        assertThat(get(me).response.responseRate).isNull()

        fixture.clock.now = dueAt
        assertThat(get(me).response.settledRequestCount).isEqualTo(1)
        assertThat(get(me).response.respondedInTimeCount).isZero()
        assertThat(get(me).response.responseRate).isEqualTo(0)
        assertThat(get(me).response.averageResponseSeconds).isNull()
    }

    @Test
    fun `내가 보낸 신청은 내 통계에 들지 않고 받은 회원의 통계에 든다`() {
        stats.request(ME, 2, REJECTED, REQUESTED_AT, respondedAfter = Duration.ofHours(6))
        stats.request(ME, 3, EXPIRED, REQUESTED_AT)

        assertThat(get(me).response.settledRequestCount).isZero()
        assertThat(get(me).response.responseRate).isNull()
        val receiver = get(MemberId(2)).response
        assertThat(receiver.settledRequestCount).isEqualTo(1)
        assertThat(receiver.averageResponseSeconds).isEqualTo(21_600)
        assertThat(get(MemberId(3)).response.responseRate).isEqualTo(0)
    }

    // ---------- 받은 후기 ----------

    @Test
    fun `한 줄 후기를 남겼는지와 무관하게 후기 수와 작성자 수, 키워드 건수를 준다`() {
        stats.review(stats.appointment(2, ME), writerId = 2, keywords = listOf(COMFORTABLE, NEW_PERSPECTIVE))
        stats.review(stats.appointment(3, ME), writerId = 3, keywords = listOf(COMFORTABLE), comment = "이야기가 유익했어요")
        stats.review(stats.appointment(ME, 4), writerId = 4, keywords = listOf(WELL_PREPARED), comment = "준비를 잘해 오셨어요")

        val response = get(me)

        assertThat(response.reviewKeywords.reviewCount).isEqualTo(3)
        assertThat(response.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(response.reviewKeywords.keywords.map { Triple(it.keyword, it.count, it.rate) })
            .containsExactly(
                Triple(COMFORTABLE, 2L, 67),
                Triple(NEW_PERSPECTIVE, 1L, 33),
                Triple(WELL_PREPARED, 1L, 33),
                Triple(CLEAR_EXPLANATION, 0L, 0),
                Triple(INDUSTRY_INSIGHT, 0L, 0),
            )
        // 한 줄 후기가 있어도 요약은 만들지 않는다.
        assertThat(response.summary).isNull()
    }

    @Test
    fun `같은 작성자가 여러 약속에서 쓴 후기는 건수대로 세고 작성자 수는 한 명이다`() {
        stats.review(stats.appointment(2, ME), writerId = 2, keywords = listOf(COMFORTABLE), comment = "첫 만남")
        stats.review(stats.appointment(ME, 2, MEETING_AT.plus(Duration.ofDays(1))), writerId = 2, keywords = listOf(COMFORTABLE, INDUSTRY_INSIGHT), comment = "두 번째 만남")
        stats.review(stats.appointment(3, ME), writerId = 3, keywords = listOf(INDUSTRY_INSIGHT))
        // 후기는 세 건이지만 작성자는 두 명이라 아직 공개하지 않는다.
        assertReviewsHidden(get(me))
        stats.review(stats.appointment(4, ME), writerId = 4, keywords = listOf(CLEAR_EXPLANATION))

        val response = get(me)

        assertThat(response.reviewKeywords.reviewCount).isEqualTo(4)
        assertThat(response.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(response.reviewKeywords.keywords.take(2).map { it.keyword to it.count })
            .containsExactly(COMFORTABLE to 2L, INDUSTRY_INSIGHT to 2L)
    }

    @Test
    fun `작성자가 0명 1명 2명일 때는 후기를 몇 건 썼든 응답이 모두 같고 3명째부터 공개한다`() {
        val none = get(me)
        assertReviewsHidden(none)

        // 서로 다른 약속에서 같은 두 사람이 한 줄 후기까지 여러 번 쓴다.
        val seen =
            listOf(2L, 2L, 3L, 3L).mapIndexed { index, writer ->
                // 내가 보낸 약속이라 응답 통계는 움직이지 않는다.
                val appointment = stats.appointment(ME, writer, MEETING_AT.minus(Duration.ofDays(index.toLong())))
                stats.review(appointment, writerId = writer, keywords = listOf(COMFORTABLE), comment = "후기 $index")
                get(me)
            }
        assertThat(seen).allMatch { it == none }
        // 공개하지 않을 때는 키워드를 읽지도 않는다.
        assertThat(stats.calls).noneMatch { it.startsWith("keywords:") }

        stats.review(stats.appointment(ME, 4), writerId = 4, keywords = listOf(NEW_PERSPECTIVE))
        val disclosed = get(me)
        assertThat(disclosed.reviewKeywords.reviewCount).isEqualTo(5)
        assertThat(disclosed.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(disclosed.reviewKeywords.keywords.take(2).map { it.keyword to it.count })
            .containsExactly(COMFORTABLE to 4L, NEW_PERSPECTIVE to 1L)
    }

    @Test
    fun `노쇼 접수는 작성자로도 세지 않아 응답에 흔적이 없다`() {
        stats.review(stats.appointment(ME, 2), writerId = 2)
        stats.review(stats.appointment(ME, 3), writerId = 3)
        val fourth = stats.appointment(ME, 4)
        val before = get(me)

        // 노쇼 접수가 세 번째 작성자가 되지 않는다.
        stats.review(fourth, writerId = 4, type = CoffeeChatReviewType.NO_SHOW)
        assertThat(get(me)).isEqualTo(before)
        assertReviewsHidden(before)

        // 공개된 뒤에도 노쇼 접수로는 값이 바뀌지 않는다.
        stats.review(stats.appointment(ME, 5), writerId = 5)
        val disclosed = get(me)
        assertThat(disclosed.reviewKeywords.writerCount).isEqualTo(3)
        stats.review(stats.appointment(ME, 6), writerId = 6, type = CoffeeChatReviewType.NO_SHOW)
        assertThat(get(me)).isEqualTo(disclosed)
    }

    @Test
    fun `작성 기간이 끝나지 않은 약속의 후기는 작성자로 세지 않고 기한 정각부터 센다`() {
        // 2027-01-18(월) 19:00 KST 약속. 작성 기한은 2027-01-21(목) 00:00 KST 다.
        val meetingAt = Instant.parse("2027-01-18T10:00:00Z")
        val closesAt = Instant.parse("2027-01-20T15:00:00Z")
        stats.review(stats.appointment(3, ME), writerId = 3)
        stats.review(stats.appointment(4, ME), writerId = 4)
        stats.review(stats.appointment(2, ME, meetingAt), writerId = 2, keywords = listOf(CLEAR_EXPLANATION), comment = "설명이 좋았어요")

        listOf(NOW, closesAt.minus(1, ChronoUnit.MICROS)).forEach { now ->
            fixture.clock.now = now
            assertReviewsHidden(get(me))
        }

        fixture.clock.now = closesAt
        val after = get(me)
        assertThat(after.reviewKeywords.reviewCount).isEqualTo(3)
        assertThat(after.reviewKeywords.keywords.first { it.keyword == CLEAR_EXPLANATION }.count).isEqualTo(1)
    }

    @Test
    fun `내가 쓴 후기는 내 집계에 들지 않고 상대의 집계에 든다`() {
        stats.review(stats.appointment(ME, 2), writerId = ME, keywords = listOf(WELL_PREPARED), comment = "준비를 잘해 오셨어요")
        listOf(ME, 2L).forEach { target ->
            stats.review(stats.appointment(target, 3), writerId = 3)
            stats.review(stats.appointment(target, 4), writerId = 4)
        }

        // 나는 두 사람에게만 받았다. 내가 쓴 후기가 세 번째 작성자가 되지 않는다.
        assertReviewsHidden(get(me))

        val counterpart = get(MemberId(2))
        assertThat(counterpart.reviewKeywords.reviewCount).isEqualTo(3)
        assertThat(counterpart.reviewKeywords.writerCount).isEqualTo(3)
        assertThat(counterpart.reviewKeywords.keywords.first { it.keyword == WELL_PREPARED }.count).isEqualTo(1)
    }

    @Test
    fun `다른 회원끼리의 신청과 후기는 섞이지 않는다`() {
        stats.request(2, 3, REJECTED, REQUESTED_AT, respondedAfter = Duration.ofHours(1))
        val others = stats.appointment(4, 5)
        stats.review(others, writerId = 4, keywords = listOf(COMFORTABLE), comment = "좋았어요")
        stats.review(others, writerId = 5, keywords = listOf(NEW_PERSPECTIVE))

        val response = get(me)

        assertThat(response.response.settledRequestCount).isZero()
        assertReviewsHidden(response)
    }

    // ---------- 접근 규칙과 조회 방식 ----------

    @Test
    fun `대상이 명함을 등록하지 않았으면 BUSINESS_CARD-404-01 이고 집계를 읽지 않는다`() {
        val noCard = fixture.deeper(7, card = false)
        stats.request(2, 7, REJECTED, REQUESTED_AT)

        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.getCode()) { get(noCard) }
        assertThat(stats.calls).isEmpty()
    }

    @Test
    fun `대상이 현재 기수 활동 회원이 아니면 명함이 있어도 MEMBER-404-04 이고 집계를 읽지 않는다`() {
        val inactive = fixture.deeper(7)
        fixture.cards.loseEligibility(inactive)
        stats.request(2, 7, REJECTED, REQUESTED_AT)

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.getCode()) { get(inactive) }
        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.getCode()) { get(MemberId(9_999_999)) }
        assertThat(stats.calls).isEmpty()
    }

    @Test
    fun `대상이 명함을 비공개로 두었으면 다른 회원에게는 BUSINESS_CARD-404-01 이고 본인에게는 그대로 보인다`() {
        val hidden = fixture.deeper(7)
        fixture.cards.commandService.changeMyVisibility(hidden, isPublic = false)
        stats.request(2, 7, REJECTED, REQUESTED_AT)

        assertCode(BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND.getCode()) { get(hidden) }
        assertThat(stats.calls).isEmpty()

        assertThat(get(hidden, viewerId = hidden).response.settledRequestCount).isEqualTo(1)
    }

    @Test
    fun `조회하는 회원이 현재 기수 활동 회원이 아니면 MEMBER-404-04 이고 집계를 읽지 않는다`() {
        val viewer = fixture.deeper(7)
        fixture.cards.loseEligibility(viewer)

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND.getCode()) { get(me, viewerId = viewer) }
        assertThat(stats.calls).isEmpty()
    }

    @Test
    fun `한 요청은 판정 시각을 한 번만 읽어 모든 집계에 쓰고 집계마다 한 번씩만 조회한다`() {
        val ticking =
            object : Clock() {
                var reads = 0

                override fun getZone(): ZoneId = ZoneOffset.UTC

                override fun withZone(zone: ZoneId?): Clock = this

                // 읽을 때마다 하루씩 흐른다. 두 번 읽으면 집계마다 시각이 달라진다.
                override fun instant(): Instant = NOW.plus(Duration.ofDays(reads++.toLong()))
            }
        val service = CoffeeChatStatsQueryService(fixture.cards.queryService, stats, ticking)
        (2L..4L).forEach { stats.review(stats.appointment(ME, it), writerId = it) }

        service.getStats(me, me)

        assertThat(ticking.reads).isEqualTo(1)
        // 2027-01-20 12:00 KST 의 경계는 2027-01-18 00:00 KST 다.
        assertThat(stats.calls)
            .containsExactly(
                "requests:$NOW",
                "reviews:2027-01-17T15:00:00Z",
                "keywords:2027-01-17T15:00:00Z",
            )
    }

    private fun get(
        memberId: MemberId,
        viewerId: MemberId = MemberId(2),
    ): CoffeeChatStatsResponse = fixture.service.getStats(viewerId, memberId)

    /** 받은 후기의 집계가 공개되지 않은 응답. 건수는 0 이 아니라 null 이다. */
    private fun assertReviewsHidden(response: CoffeeChatStatsResponse) {
        assertThat(response.reviewKeywords.reviewCount).isNull()
        assertThat(response.reviewKeywords.writerCount).isNull()
        assertThat(response.reviewKeywords.keywords).isEmpty()
    }

    private fun assertCode(
        code: String,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode().getCode()).isEqualTo(code) }
    }

    private companion object {
        const val ME = 1L

        /** 기준 시각의 15일 전. 기본 응답 기한(7일)이 이미 지났다. */
        val REQUESTED_AT: Instant = NOW.minus(Duration.ofDays(15))
    }
}
