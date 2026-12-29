package core.application.coffeeChat.review.application.service

import core.application.common.exception.BusinessException
import core.application.support.CoffeeChatReviewTestFixture
import core.application.support.CoffeeChatReviewTestFixture.Companion.CLOSES_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.COMMENT
import core.application.support.CoffeeChatReviewTestFixture.Companion.MEETING_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.NOW
import core.application.support.CoffeeChatReviewTestFixture.Companion.OPENS_AT
import core.application.support.CoffeeChatReviewTestFixture.Companion.met
import core.application.support.CoffeeChatReviewTestFixture.Companion.noShow
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.CLEAR_EXPLANATION
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword.WELL_PREPARED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus.EXPIRED
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus.NOT_WRITTEN
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus.WRITTEN
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.member.enums.MemberStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.temporal.ChronoUnit

class CoffeeChatReviewQueryServiceTest {
    private val fixture = CoffeeChatReviewTestFixture()
    private val service = fixture.queryService
    private val requester = fixture.member(1)
    private val receiver = fixture.member(2)
    private val stranger = fixture.member(3)

    @Test
    fun `아무도 쓰지 않은 약속은 둘 다 작성 전이고 작성 기간의 시작과 끝을 준다`() {
        val request = appointment()

        listOf(requester, receiver).forEach { viewer ->
            val response = service.getStatus(viewer, request.requireId())

            assertThat(response.requestId).isEqualTo(request.requireId().value)
            assertThat(response.writableFrom).isEqualTo(OPENS_AT)
            assertThat(response.writableUntil).isEqualTo(CLOSES_AT)
            assertThat(response.writable).isTrue()
            assertThat(response.myReview.status).isEqualTo(NOT_WRITTEN)
            assertThat(response.myReview.type).isNull()
            assertThat(response.myReview.keywords).isEmpty()
            assertThat(response.myReview.comment).isNull()
            assertThat(response.myReview.writtenAt).isNull()
            assertThat(response.counterpartReview.status).isEqualTo(NOT_WRITTEN)
            assertThat(response.counterpartReview.writtenAt).isNull()
        }
    }

    @Test
    fun `작성 기간 전에는 작성 전이지만 쓸 수 없다`() {
        val request = appointment()

        listOf(MEETING_AT.minusSeconds(86_400), MEETING_AT, OPENS_AT.minus(1, ChronoUnit.MICROS)).forEach { now ->
            fixture.clock.now = now
            val response = service.getStatus(requester, request.requireId())

            assertThat(response.writable).describedAs(now.toString()).isFalse()
            assertThat(response.myReview.status).isEqualTo(NOT_WRITTEN)
            assertThat(response.counterpartReview.status).isEqualTo(NOT_WRITTEN)
        }
        fixture.clock.now = OPENS_AT
        assertThat(service.getStatus(requester, request.requireId()).writable).isTrue()
    }

    @Test
    fun `기한 직전까지는 작성 전이고 기한 정각부터는 기한 지남이다`() {
        val request = appointment()

        fixture.clock.now = CLOSES_AT.minus(1, ChronoUnit.MICROS)
        val before = service.getStatus(requester, request.requireId())
        assertThat(before.writable).isTrue()
        assertThat(before.myReview.status).isEqualTo(NOT_WRITTEN)
        assertThat(before.counterpartReview.status).isEqualTo(NOT_WRITTEN)

        fixture.clock.now = CLOSES_AT
        val after = service.getStatus(requester, request.requireId())
        assertThat(after.writable).isFalse()
        assertThat(after.myReview.status).isEqualTo(EXPIRED)
        assertThat(after.counterpartReview.status).isEqualTo(EXPIRED)
        assertThat(after.writableFrom).isEqualTo(OPENS_AT)
        assertThat(after.writableUntil).isEqualTo(CLOSES_AT)
    }

    @Test
    fun `내가 쓴 후기는 내용과 작성 시각까지 보인다`() {
        val request = appointment()
        fixture.commandService.write(requester, request.requireId(), met(listOf(CLEAR_EXPLANATION, WELL_PREPARED), COMMENT))
        fixture.clock.now = NOW.plusSeconds(600)

        val response = service.getStatus(requester, request.requireId())

        assertThat(response.writable).isFalse()
        assertThat(response.myReview.status).isEqualTo(WRITTEN)
        assertThat(response.myReview.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(response.myReview.keywords).containsExactly(WELL_PREPARED, CLEAR_EXPLANATION)
        assertThat(response.myReview.comment).isEqualTo(COMMENT)
        assertThat(response.myReview.writtenAt).isEqualTo(NOW)
        assertThat(response.counterpartReview.status).isEqualTo(NOT_WRITTEN)
    }

    @Test
    fun `상대가 쓴 후기는 상태와 작성 시각만 보이고 내 후기 칸에 섞이지 않는다`() {
        val request = appointment()
        fixture.commandService.write(requester, request.requireId(), met(listOf(CLEAR_EXPLANATION), "상대가 남긴 비밀 글"))

        val response = service.getStatus(receiver, request.requireId())

        assertThat(response.counterpartReview.status).isEqualTo(WRITTEN)
        assertThat(response.counterpartReview.writtenAt).isEqualTo(NOW)
        // 나는 아직 쓰지 않았다. 상대의 내용이 내 후기 칸으로 넘어오지 않는다.
        assertThat(response.writable).isTrue()
        assertThat(response.myReview.status).isEqualTo(NOT_WRITTEN)
        assertThat(response.myReview.type).isNull()
        assertThat(response.myReview.keywords).isEmpty()
        assertThat(response.myReview.comment).isNull()
        assertThat(response.myReview.writtenAt).isNull()
    }

    @Test
    fun `둘 다 쓴 뒤에도 서로의 내용은 보이지 않고 각자 자기 내용만 본다`() {
        val request = appointment()
        fixture.commandService.write(requester, request.requireId(), met(listOf(CLEAR_EXPLANATION), "신청자의 글"))
        fixture.clock.now = NOW.plusSeconds(60)
        fixture.commandService.write(receiver, request.requireId(), noShow())
        // 기한이 지난 뒤에도 같다.
        fixture.clock.now = CLOSES_AT.plusSeconds(86_400)

        val asRequester = service.getStatus(requester, request.requireId())
        val asReceiver = service.getStatus(receiver, request.requireId())

        assertThat(asRequester.myReview.type).isEqualTo(CoffeeChatReviewType.MET)
        assertThat(asRequester.myReview.comment).isEqualTo("신청자의 글")
        assertThat(asRequester.myReview.writtenAt).isEqualTo(NOW)
        assertThat(asRequester.counterpartReview.status).isEqualTo(WRITTEN)
        assertThat(asRequester.counterpartReview.writtenAt).isEqualTo(NOW.plusSeconds(60))
        assertThat(asReceiver.myReview.type).isEqualTo(CoffeeChatReviewType.NO_SHOW)
        assertThat(asReceiver.myReview.keywords).isEmpty()
        assertThat(asReceiver.myReview.comment).isNull()
        assertThat(asReceiver.myReview.writtenAt).isEqualTo(NOW.plusSeconds(60))
        assertThat(asReceiver.counterpartReview.status).isEqualTo(WRITTEN)
        assertThat(asReceiver.counterpartReview.writtenAt).isEqualTo(NOW)
        listOf(asRequester, asReceiver).forEach { assertThat(it.writable).isFalse() }
    }

    @Test
    fun `한쪽만 쓰고 기한이 지나면 쓴 쪽은 작성 완료이고 안 쓴 쪽은 기한 지남이다`() {
        val request = appointment()
        fixture.commandService.write(receiver, request.requireId(), met())
        fixture.clock.now = CLOSES_AT

        val asRequester = service.getStatus(requester, request.requireId())
        val asReceiver = service.getStatus(receiver, request.requireId())

        assertThat(asRequester.myReview.status).isEqualTo(EXPIRED)
        assertThat(asRequester.counterpartReview.status).isEqualTo(WRITTEN)
        assertThat(asReceiver.myReview.status).isEqualTo(WRITTEN)
        assertThat(asReceiver.counterpartReview.status).isEqualTo(EXPIRED)
    }

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 같은 404 이고 후기를 읽지 않는다`() {
        val request = appointment()
        fixture.commandService.write(requester, request.requireId(), met())
        fixture.events.clear()

        assertThat(codeOf { service.getStatus(stranger, request.requireId()) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(codeOf { service.getStatus(requester, CoffeeChatRequestId(999)) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")

        assertThat(fixture.events).containsExactly("findById:${request.requireId()}", "findById:999")
    }

    @Test
    fun `확정되지 않은 신청은 409-01 이다`() {
        listOf(
            CoffeeChatRequestStatus.PENDING,
            CoffeeChatRequestStatus.REJECTED,
            CoffeeChatRequestStatus.EXPIRED,
            CoffeeChatRequestStatus.WITHDRAWN,
        ).forEach { status ->
            val request = fixture.appointment(1, 2, status = status)

            listOf(requester, receiver).forEach { viewer ->
                assertThat(codeOf { service.getStatus(viewer, request.requireId()) }).describedAs(status.name).isEqualTo("COFFEE_CHAT_REVIEW-409-01")
            }
        }
        assertThat(fixture.events).noneMatch { it.startsWith("findReviews:") }
    }

    @Test
    fun `확정 상태가 아니면 확정 일시가 남아 있어도 409-01 이다`() {
        // 확정된 약속의 취소가 생기면 확정 일시가 남은 채 상태만 바뀔 수 있다.
        val request = fixture.appointment(1, 2, status = CoffeeChatRequestStatus.WITHDRAWN, confirmedStartAt = MEETING_AT)

        assertThat(codeOf { service.getStatus(requester, request.requireId()) }).isEqualTo("COFFEE_CHAT_REVIEW-409-01")
    }

    @Test
    fun `조회는 회원 행을 잠그지 않고 상대가 탈퇴해도 볼 수 있다`() {
        val request = appointment()
        fixture.member(receiver.value, status = MemberStatus.WITHDRAWN, deletedAt = NOW)

        val response = service.getStatus(requester, request.requireId())

        assertThat(response.counterpartReview.status).isEqualTo(NOT_WRITTEN)
        assertThat(fixture.events).containsExactly("findById:${request.requireId()}", "findReviews:${request.requireId()}")
    }

    private fun appointment(): CoffeeChatRequest = fixture.appointment(requester.value, receiver.value)

    private fun codeOf(block: () -> Unit): String {
        val thrown = catchThrowable { block() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
