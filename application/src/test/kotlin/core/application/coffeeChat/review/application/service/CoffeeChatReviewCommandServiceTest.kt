package core.application.coffeeChat.review.application.service

import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatReviewTestFixture
import core.application.support.CoffeeChatReviewTestFixture.Companion.CLOSES_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.COMMENT
import core.application.support.CoffeeChatReviewTestFixture.Companion.NOW
import core.application.support.CoffeeChatReviewTestFixture.Companion.OPENS_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.met
import core.application.support.CoffeeChatReviewTestFixture.Companion.noShow
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.COMFORTABLE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.INDUSTRY_INSIGHT
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.NEW_PERSPECTIVE
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatReviewCommandServiceTest {
    private val fixture = CoffeeChatReviewTestFixture()
    private val service = fixture.commandService
    private val requester = fixture.member(1)
    private val receiver = fixture.member(2)
    private val stranger = fixture.member(3)

    // ---------- 작성 ----------

    @Test
    fun `만난 후기를 쓰면 키워드와 한 줄 후기가 저장되고 작성 뒤의 상태를 돌려준다`() {
        val request = appointment()

        val response = service.write(requester, request.requireId(), met(listOf(INDUSTRY_INSIGHT, COMFORTABLE), COMMENT))

        val saved = fixture.reviews.all().single()
        assertThat(saved.requestId).isEqualTo(request.requireId())
        assertThat(saved.writerId).isEqualTo(requester)
        assertThat(saved.content.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(saved.content.keywords).containsExactly(COMFORTABLE, INDUSTRY_INSIGHT)
        assertThat(saved.content.comment).isEqualTo(COMMENT)
        assertThat(saved.writtenAt).isEqualTo(NOW)

        assertThat(response.requestId).isEqualTo(request.requireId().value)
        assertThat(response.writableFrom).isEqualTo(OPENS_AT)
        assertThat(response.writableUntil).isEqualTo(CLOSES_AT)
        assertThat(response.writable).isFalse()
        assertThat(response.myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(response.myReview.keywords).containsExactly(COMFORTABLE, INDUSTRY_INSIGHT)
        assertThat(response.myReview.comment).isEqualTo(COMMENT)
        assertThat(response.myReview.writtenAt).isEqualTo(NOW)
    }

    @Test
    fun `작성자가 QA 계정이면 후기에 남기고 상대가 QA 계정인 것은 남기지 않으며 다시 써도 바뀌지 않는다`() {
        val request = appointment()
        fixture.member(requester.value, testAccount = true)
        service.write(requester, request.requireId(), met())
        service.write(receiver, request.requireId(), met())
        fixture.member(requester.value, testAccount = false)

        assertThat(codeOf { service.write(requester, request.requireId(), met()) }).isEqualTo("COFFEE_CHAT_REVIEW-409-04")

        val saved = fixture.reviews.all().associateBy { it.writerId }
        assertThat(saved).hasSize(2)
        assertThat(saved.getValue(requester).writerIsTestAccount).isTrue()
        assertThat(saved.getValue(receiver).writerIsTestAccount).isFalse()
        // 로그에 남을 수 있는 문자열에는 QA 여부가 없다.
        assertThat(saved.getValue(requester).toString()).doesNotContainIgnoringCase("testAccount")
    }

    @Test
    fun `한 줄 후기 없이 키워드만으로 쓸 수 있다`() {
        val request = appointment()

        val response = service.write(receiver, request.requireId(), met(listOf(NEW_PERSPECTIVE)))

        assertThat(fixture.reviews.all().single().content.comment).isNull()
        assertThat(response.myReview.comment).isNull()
        assertThat(response.myReview.keywords).containsExactly(NEW_PERSPECTIVE)
    }

    @Test
    fun `노쇼는 키워드와 한 줄 후기 없이 접수되고 신청은 그대로다`() {
        val request = appointment()

        val response = service.write(requester, request.requireId(), noShow())

        val saved = fixture.reviews.all().single()
        assertThat(saved.content.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(saved.content.keywords).isEmpty()
        assertThat(saved.content.comment).isNull()
        assertThat(response.myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(response.myReview.keywords).isEmpty()
        // 접수만 한다. 신청의 상태와 확정 일시는 바뀌지 않는다.
        val stored = fixture.requests.get(request.requireId())
        assertThat(stored.status).isEqualTo(CoffeeChatRequestStatus.CONFIRMED)
        assertThat(stored.statusChangedAt).isEqualTo(request.statusChangedAt)
        assertThat(stored.confirmedStartAt).isEqualTo(request.confirmedStartAt)
        assertThat(fixture.events).noneMatch { it.startsWith("confirm:") || it.startsWith("reject:") || it.startsWith("withdraw:") }
    }

    @Test
    fun `노쇼의 빈 키워드 배열은 보내지 않은 것으로 받는다`() {
        val request = appointment()

        service.write(requester, request.requireId(), noShow(keywords = emptyList()))

        assertThat(fixture.reviews.all().single().content.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
    }

    @Test
    fun `두 당사자가 각각 한 건씩 쓰고 응답에는 자기 것만 있다`() {
        val request = appointment()
        service.write(requester, request.requireId(), met(listOf(COMFORTABLE), "신청자가 남긴 글"))
        fixture.clock.now = NOW.plusSeconds(3600)

        val response = service.write(receiver, request.requireId(), noShow())

        assertThat(fixture.reviews.all().map { it.writerId }).containsExactly(requester, receiver)
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(response.myReview.keywords).isEmpty()
        assertThat(response.myReview.comment).isNull()
        assertThat(response.myReview.writtenAt).isEqualTo(NOW.plusSeconds(3600))
    }

    @Test
    fun `상대가 먼저 썼든 노쇼를 접수했든 쓰지 않았든 작성 응답은 같다`() {
        val responses =
            listOf(null, met(listOf(COMFORTABLE), "상대가 남긴 글"), noShow()).map { theirs ->
                val request = appointment()
                fixture.clock.now = NOW
                theirs?.let { service.write(requester, request.requireId(), it) }
                fixture.clock.now = NOW.plusSeconds(60)

                // 신청 ID 만 다르다. 나머지는 통째로 비교한다.
                service.write(receiver, request.requireId(), met(listOf(NEW_PERSPECTIVE), "내 글")).copy(requestId = 0)
            }

        assertThat(responses.distinct()).hasSize(1)
        assertThat(responses.first().myReview.comment).isEqualTo("내 글")
    }

    @Test
    fun `같은 약속에 두 번 쓰면 409-04 이고 처음 쓴 내용이 남는다`() {
        val request = appointment()
        service.write(requester, request.requireId(), met(listOf(COMFORTABLE), "처음 쓴 글"))

        // 같은 내용의 재전송도, 다른 내용도, 노쇼로 바꾸는 것도 받지 않는다.
        listOf(met(listOf(COMFORTABLE), "처음 쓴 글"), met(listOf(NEW_PERSPECTIVE), "고친 글"), noShow()).forEach { body ->
            assertThat(codeOf { service.write(requester, request.requireId(), body) }).isEqualTo(ALREADY_WRITTEN)
        }

        val saved = fixture.reviews.all().single()
        assertThat(saved.content.comment).isEqualTo("처음 쓴 글")
        assertThat(saved.content.keywords).containsExactly(COMFORTABLE)
        assertThat(fixture.events.count { it.startsWith("saveReview:") }).isEqualTo(1)
    }

    @Test
    fun `기한이 지난 뒤에 다시 보내도 이미 쓴 후기는 409-04 다`() {
        val request = appointment()
        service.write(requester, request.requireId(), met())
        fixture.clock.now = CLOSES_AT.plusSeconds(60)

        assertThat(codeOf { service.write(requester, request.requireId(), met()) }).isEqualTo(ALREADY_WRITTEN)
        // 쓰지 않은 상대는 기한 지남이다.
        assertThat(codeOf { service.write(receiver, request.requireId(), met()) }).isEqualTo(PERIOD_ENDED)
    }

    @Test
    fun `같은 두 사람의 다른 약속에는 따로 쓴다`() {
        val first = appointment()
        val second = appointment()

        service.write(requester, first.requireId(), met(comment = "첫 약속"))
        val response = service.write(requester, second.requireId(), met(comment = "둘째 약속"))

        assertThat(fixture.reviews.all().map { it.requestId.value to it.content.comment })
            .containsExactly(first.requireId().value to "첫 약속", second.requireId().value to "둘째 약속")
        assertThat(response.myReview.comment).isEqualTo("둘째 약속")
    }

    // ---------- 작성 기간 ----------

    @Test
    fun `작성 기간은 다음 날 0시 KST 정각에 열리고 그 직전에는 409-02 다`() {
        val request = appointment()

        listOf(
            // 약속 시각(확정 직후에는 아직 만나기 전이다)
            Instant.parse("2027-01-04T10:00:00Z"),
            // 약속 당일 23:59:59.999999 KST
            OPENS_AT.minus(1, ChronoUnit.MICROS),
        ).forEach { now ->
            fixture.clock.now = now
            assertThat(codeOf { service.write(requester, request.requireId(), met()) }).describedAs(now.toString()).isEqualTo(PERIOD_NOT_STARTED)
        }
        assertThat(fixture.reviews.all()).isEmpty()

        fixture.clock.now = OPENS_AT
        service.write(requester, request.requireId(), met())

        assertThat(fixture.reviews.all().single().writtenAt).isEqualTo(OPENS_AT)
    }

    @Test
    fun `작성 기한 직전 마이크로초까지 쓸 수 있고 사흘째 0시 KST 정각부터는 409-03 이다`() {
        val request = appointment()
        val lastMoment = CLOSES_AT.minus(1, ChronoUnit.MICROS)

        fixture.clock.now = lastMoment
        service.write(requester, request.requireId(), met())
        assertThat(fixture.reviews.all().single().writtenAt).isEqualTo(lastMoment)

        listOf(CLOSES_AT, CLOSES_AT.plusSeconds(1), CLOSES_AT.plusSeconds(86_400 * 30)).forEach { now ->
            fixture.clock.now = now
            assertThat(codeOf { service.write(receiver, request.requireId(), met()) }).describedAs(now.toString()).isEqualTo(PERIOD_ENDED)
            assertThat(codeOf { service.write(receiver, request.requireId(), noShow()) }).describedAs(now.toString()).isEqualTo(PERIOD_ENDED)
        }
        assertThat(fixture.reviews.all()).hasSize(1)
    }

    @Test
    fun `판정 시각은 마이크로초 아래를 버린 값이다`() {
        val request = appointment()
        // 기한 직전 마이크로초 안의 나노초. 버리면 기한 전이다.
        fixture.clock.now = CLOSES_AT.minusNanos(1)

        service.write(requester, request.requireId(), met())

        assertThat(fixture.reviews.all().single().writtenAt).isEqualTo(CLOSES_AT.minus(1, ChronoUnit.MICROS))
    }

    @Test
    fun `자정 근처의 약속은 KST 날짜에 따라 기간이 하루 다르다`() {
        // 2027-01-04 23:30 KST 와 2027-01-05 00:00 KST
        val beforeMidnight = fixture.appointment(1, 2, confirmedStartAt = Instant.parse("2027-01-04T14:30:00Z"))
        val atMidnight = fixture.appointment(1, 2, confirmedStartAt = Instant.parse("2027-01-04T15:00:00Z"))

        // 2027-01-05 00:00 KST: 앞 약속만 열렸다.
        fixture.clock.now = Instant.parse("2027-01-04T15:00:00Z")
        service.write(requester, beforeMidnight.requireId(), met())
        assertThat(codeOf { service.write(requester, atMidnight.requireId(), met()) }).isEqualTo(PERIOD_NOT_STARTED)

        // 2027-01-07 00:00 KST: 앞 약속은 닫혔고 뒤 약속은 아직 하루 남았다.
        fixture.clock.now = Instant.parse("2027-01-06T15:00:00Z")
        assertThat(codeOf { service.write(receiver, beforeMidnight.requireId(), met()) }).isEqualTo(PERIOD_ENDED)
        val response = service.write(receiver, atMidnight.requireId(), met())
        assertThat(response.writableFrom).isEqualTo(Instant.parse("2027-01-05T15:00:00Z"))
        assertThat(response.writableUntil).isEqualTo(Instant.parse("2027-01-07T15:00:00Z"))
    }

    // ---------- 당사자와 신청 상태 ----------

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 같은 404 이고 회원 행을 잠그지 않는다`() {
        val request = appointment()

        assertThat(codeOf { service.write(stranger, request.requireId(), met()) }).isEqualTo(NOT_FOUND)
        assertThat(codeOf { service.write(requester, CoffeeChatRequestId(999), met()) }).isEqualTo(NOT_FOUND)

        assertThat(fixture.reviews.all()).isEmpty()
        assertThat(fixture.events).containsExactly("findById:${request.requireId()}", "findById:999")
    }

    @Test
    fun `확정되지 않은 신청에는 쓸 수 없다`() {
        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = fixture.appointment(1, 2, status = status)

            assertThat(codeOf { service.write(requester, request.requireId(), met()) }).describedAs(status.name).isEqualTo(NOT_CONFIRMED)
            assertThat(codeOf { service.write(receiver, request.requireId(), noShow()) }).describedAs(status.name).isEqualTo(NOT_CONFIRMED)
        }
        assertThat(fixture.reviews.all()).isEmpty()
    }

    @Test
    fun `확정 상태가 아니면 확정 일시가 남아 있어도 쓸 수 없다`() {
        // 확정된 약속의 취소가 생기면 확정 일시가 남은 채 상태만 바뀔 수 있다.
        val request = fixture.appointment(1, 2, status = CoffeeChatRequestStatus.WITHDRAWN, confirmedStartAt = CoffeeChatReviewTestFixture.MEETING_AT)

        assertThat(codeOf { service.write(requester, request.requireId(), met()) }).isEqualTo(NOT_CONFIRMED)
    }

    // ---------- 잠금 순서와 경합 ----------

    @Test
    fun `두 회원 행을 ID 오름차순으로 잠근 뒤에 신청과 후기를 다시 읽고 저장한다`() {
        val request = fixture.appointment(requesterId = 2, receiverId = 1)
        val id = request.requireId()

        // 받은 회원(ID 1)이 써도, 신청한 회원(ID 2)이 써도 잠금 순서는 같다.
        service.write(MemberId(1), id, met())
        service.write(MemberId(2), id, met())

        val expected = { writer: Long -> listOf("findById:$id", "lock:1", "lock:2", "findById:$id", "findReviews:$id", "saveReview:$id:$writer") }
        assertThat(fixture.events).containsExactlyElementsOf(expected(1) + expected(2))
    }

    @Test
    fun `잠금을 기다리는 동안 같은 작성자의 다른 요청이 먼저 쓰면 409-04 이고 한 건만 남는다`() {
        val request = appointment()
        whenLocked { fixture.reviews.save(reviewBy(requester, request, "먼저 끝난 요청")) }

        assertThat(codeOf { service.write(requester, request.requireId(), met(comment = "늦은 요청")) }).isEqualTo(ALREADY_WRITTEN)

        assertThat(fixture.reviews.all().single().content.comment).isEqualTo("먼저 끝난 요청")
    }

    @Test
    fun `조회가 보지 못한 후기가 있어도 유니크 키가 막으면 409-04 다`() {
        val request = appointment()
        fixture.reviews.save(reviewBy(requester, request, "먼저 저장된 글"))
        fixture.reviews.hideFromQueries = true

        assertThat(codeOf { service.write(requester, request.requireId(), met(comment = "늦은 요청")) }).isEqualTo(ALREADY_WRITTEN)

        assertThat(fixture.reviews.all().single().content.comment).isEqualTo("먼저 저장된 글")
    }

    @Test
    fun `잠금을 기다리는 동안 상대가 영구 삭제돼 신청이 사라지면 404 이고 아무것도 저장하지 않는다`() {
        val request = appointment()
        whenLocked {
            fixture.requests.delete(request.requireId())
            fixture.members.profiles.remove(receiver.value)
        }

        assertThat(codeOf { service.write(requester, request.requireId(), met()) }).isEqualTo(NOT_FOUND)

        assertThat(fixture.reviews.all()).isEmpty()
        assertThat(fixture.events).noneMatch { it.startsWith("saveReview:") }
    }

    @Test
    fun `잠금을 얻었을 때 내가 탈퇴했거나 지워졌으면 MEMBER-404-04 이고 신청을 다시 읽지 않는다`() {
        val withdrawn = appointment()
        fixture.member(requester.value, status = MemberStatus.WITHDRAWN, deletedAt = NOW)
        assertThat(codeOf { service.write(requester, withdrawn.requireId(), met()) }).isEqualTo(MEMBER_GONE)

        fixture.member(requester.value, deletedAt = NOW)
        assertThat(codeOf { service.write(requester, withdrawn.requireId(), met()) }).isEqualTo(MEMBER_GONE)

        fixture.members.profiles.remove(requester.value)
        assertThat(codeOf { service.write(requester, withdrawn.requireId(), met()) }).isEqualTo(MEMBER_GONE)

        assertThat(fixture.reviews.all()).isEmpty()
        // 세 번 모두 잠금 뒤에 바로 끝났다.
        assertThat(fixture.events.filterNot { it.startsWith("lock:") }).containsOnly("findById:${withdrawn.requireId()}")
        assertThat(fixture.events.count { it.startsWith("findById:") }).isEqualTo(3)
    }

    @Test
    fun `상대가 탈퇴했어도 회원 행이 남아 있으면 남은 참여자는 쓸 수 있다`() {
        val request = appointment()
        fixture.member(receiver.value, status = MemberStatus.WITHDRAWN, deletedAt = NOW)

        val response = service.write(requester, request.requireId(), met())

        assertThat(response.myReview.status).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(codeOf { service.write(receiver, request.requireId(), met()) }).isEqualTo(MEMBER_GONE)
    }

    // ---------- 입력 ----------

    @Test
    fun `본문이 틀리면 신청을 읽기 전에 400 으로 끝난다`() {
        val request = appointment()
        val id = request.requireId()

        assertThat(codeOf { service.write(requester, id, met(keywords = emptyList())) }).isEqualTo(INVALID_KEYWORDS)
        assertThat(codeOf { service.write(requester, id, met(keywords = null)) }).isEqualTo(INVALID_KEYWORDS)
        assertThat(codeOf { service.write(requester, id, met(keywords = listOf(COMFORTABLE, COMFORTABLE))) }).isEqualTo(INVALID_KEYWORDS)
        assertThat(codeOf { service.write(requester, id, met(comment = "")) }).isEqualTo(INVALID_COMMENT)
        assertThat(codeOf { service.write(requester, id, met(comment = "   ")) }).isEqualTo(INVALID_COMMENT)
        assertThat(codeOf { service.write(requester, id, met(comment = "가".repeat(301))) }).isEqualTo(INVALID_COMMENT)
        assertThat(codeOf { service.write(requester, id, met(comment = "글\uD83D")) }).isEqualTo(INVALID_COMMENT)
        assertThat(codeOf { service.write(requester, id, noShow(keywords = listOf(COMFORTABLE))) }).isEqualTo(NO_SHOW_CONTENT)
        assertThat(codeOf { service.write(requester, id, noShow(comment = "오지 않았어요")) }).isEqualTo(NO_SHOW_CONTENT)
        assertThat(codeOf { service.write(requester, id, noShow(comment = "")) }).isEqualTo(NO_SHOW_CONTENT)
        // 종류가 없거나 키워드 배열에 null 이 있으면 공통 입력 오류다.
        assertThat(codeOf { service.write(requester, id, CoffeeChatReviewWriteRequest(null)) })
            .isEqualTo(INVALID_INPUT)
        assertThat(codeOf { service.write(requester, id, met(keywords = listOf(COMFORTABLE, null))) }).isEqualTo(INVALID_INPUT)
        // 당사자가 아닌 회원에게도 본문 오류가 먼저다(신청이 있는지 드러나지 않는다).
        assertThat(codeOf { service.write(stranger, id, met(keywords = emptyList())) }).isEqualTo(INVALID_KEYWORDS)

        assertThat(fixture.events).isEmpty()
        assertThat(fixture.reviews.all()).isEmpty()
    }

    @Test
    fun `300자 한 줄 후기는 그대로 저장된다`() {
        val request = appointment()
        val max = "\uD83D\uDE00".repeat(300)

        service.write(requester, request.requireId(), met(comment = max))

        assertThat(fixture.reviews.all().single().content.comment).isEqualTo(max)
    }

    private fun appointment(): CoffeeChatRequest = fixture.appointment(requester.value, receiver.value)

    private fun reviewBy(
        writerId: MemberId,
        request: CoffeeChatRequest,
        comment: String,
    ) = CoffeeChatReview.write(
        requestId = request.requireId(),
        writerId = writerId,
        writerIsTestAccount = false,
        content = CoffeeChatReviewContent.of(CoffeeChatReviewType.MET, listOf(COMFORTABLE), comment),
        now = NOW,
    )

    /** 두 회원 행을 모두 잠근 직후(신청을 다시 읽기 전)에 [change] 를 한 번 실행한다. */
    private fun whenLocked(change: () -> Unit) {
        var locked = 0
        fixture.members.onLock = {
            if (++locked == 2) change()
        }
    }

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }

    private companion object {
        const val NOT_FOUND = "COFFEE_CHAT_REQUEST-404-02"
        const val MEMBER_GONE = "MEMBER-404-04"
        const val INVALID_INPUT = "GLOBAL-400-01"
        const val INVALID_KEYWORDS = "COFFEE_CHAT_REVIEW-400-01"
        const val INVALID_COMMENT = "COFFEE_CHAT_REVIEW-400-02"
        const val NO_SHOW_CONTENT = "COFFEE_CHAT_REVIEW-400-03"
        const val NOT_CONFIRMED = "COFFEE_CHAT_REVIEW-409-01"
        const val PERIOD_NOT_STARTED = "COFFEE_CHAT_REVIEW-409-02"
        const val PERIOD_ENDED = "COFFEE_CHAT_REVIEW-409-03"
        const val ALREADY_WRITTEN = "COFFEE_CHAT_REVIEW-409-04"
    }
}
