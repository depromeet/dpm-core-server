package core.application.coffeeChat.review.domain

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.aggregate.CoffeeChatReviewBoard
import core.domain.coffeeChat.review.enums.CoffeeChatReviewKeyword
import core.domain.coffeeChat.review.enums.CoffeeChatReviewStatus
import core.domain.coffeeChat.review.enums.CoffeeChatReviewType
import core.domain.coffeeChat.review.service.CoffeeChatReviewVisibilityRule
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.coffeeChat.review.vo.CoffeeChatReviewId
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class CoffeeChatReviewBoardTest {
    private val me = MemberId(1)
    private val counterpart = MemberId(2)

    // 2027-01-04(월) 19:00 KST 약속. 작성 기간은 01-05 00:00 KST ~ 01-07 00:00 KST 직전.
    private val period = CoffeeChatReviewPeriod.of(Instant.parse("2027-01-04T10:00:00Z"))
    private val beforeOpen = period.opensAt.minus(1, ChronoUnit.MICROS)
    private val open = period.opensAt
    private val lastMoment = period.closesAt.minus(1, ChronoUnit.MICROS)
    private val closed = period.closesAt

    @Test
    fun `아무도 쓰지 않았으면 기한 전까지 둘 다 작성 전이고 기한이 지나면 둘 다 기한 지남이다`() {
        val board = board()

        listOf(beforeOpen, open, lastMoment).forEach { now ->
            assertThat(board.myStatusAt(now)).describedAs(now.toString()).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
            assertThat(board.counterpartStatusAt(now)).describedAs(now.toString()).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
        }
        listOf(closed, closed.plusSeconds(86_400 * 30)).forEach { now ->
            assertThat(board.myStatusAt(now)).isEqualTo(CoffeeChatReviewStatus.EXPIRED)
            assertThat(board.counterpartStatusAt(now)).isEqualTo(CoffeeChatReviewStatus.EXPIRED)
        }
    }

    @Test
    fun `작성 기간 안이고 아직 쓰지 않았을 때만 쓸 수 있다`() {
        assertThat(board().canWriteAt(beforeOpen)).isFalse()
        assertThat(board().canWriteAt(open)).isTrue()
        assertThat(board().canWriteAt(lastMoment)).isTrue()
        assertThat(board().canWriteAt(closed)).isFalse()
        // 내가 이미 썼으면 기간 안이어도 쓸 수 없다. 상대가 쓴 것은 상관없다.
        assertThat(board(review(me)).canWriteAt(open)).isFalse()
        assertThat(board(review(counterpart)).canWriteAt(open)).isTrue()
    }

    @Test
    fun `두 참여자의 상태는 서로 독립이다`() {
        val onlyMine = board(review(me))
        val onlyTheirs = board(review(counterpart))

        assertThat(onlyMine.myStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(onlyMine.counterpartStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
        assertThat(onlyMine.counterpartStatusAt(closed)).isEqualTo(CoffeeChatReviewStatus.EXPIRED)
        assertThat(onlyTheirs.myStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.NOT_WRITTEN)
        assertThat(onlyTheirs.myStatusAt(closed)).isEqualTo(CoffeeChatReviewStatus.EXPIRED)
        assertThat(onlyTheirs.counterpartStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
    }

    @Test
    fun `쓴 후기는 기한이 지나도 작성 완료다`() {
        val board = board(review(me), review(counterpart))

        listOf(open, lastMoment, closed, closed.plusSeconds(86_400 * 365)).forEach { now ->
            assertThat(board.myStatusAt(now)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
            assertThat(board.counterpartStatusAt(now)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        }
    }

    @Test
    fun `노쇼 접수도 작성 완료다`() {
        val board = board(review(me, CoffeeChatReviewType.NO_SHOW), review(counterpart, CoffeeChatReviewType.NO_SHOW))

        assertThat(board.myStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
        assertThat(board.counterpartStatusAt(open)).isEqualTo(CoffeeChatReviewStatus.WRITTEN)
    }

    @Test
    fun `내 후기와 상대 후기는 작성자로 가르고 두 참여자의 것이 아닌 후기는 무시한다`() {
        val mine = review(me)
        val theirs = review(counterpart)
        val board = board(theirs, review(MemberId(99)), mine)

        assertThat(board.mine).isSameAs(mine)
        assertThat(board.counterpart).isSameAs(theirs)
        assertThat(board(review(MemberId(99))).mine).isNull()
        assertThat(board(review(MemberId(99))).counterpart).isNull()
    }

    @Test
    fun `내가 쓴 후기의 내용은 내가 볼 수 있다`() {
        val mine = review(me)
        val board = board(mine, review(counterpart))

        assertThat(CoffeeChatReviewVisibilityRule.canViewContent(me, mine)).isTrue()
        assertThat(board.visibleContentOf(mine)).isSameAs(mine.content)
    }

    @Test
    fun `상대가 쓴 후기의 내용은 어떤 경우에도 볼 수 없다`() {
        val theirs = review(counterpart)
        val theirNoShow = review(counterpart, CoffeeChatReviewType.NO_SHOW)

        // 나도 썼든 안 썼든, 노쇼 접수든 만난 후기든 같다. 판정 시각(기한 전후)은 규칙의 입력이 아니다.
        listOf(
            board(theirs),
            board(theirs, review(me)),
            board(theirNoShow),
            board(theirNoShow, review(me, CoffeeChatReviewType.NO_SHOW)),
        ).forEach { board ->
            val counterpartReview = requireNotNull(board.counterpart)
            assertThat(CoffeeChatReviewVisibilityRule.canViewContent(me, counterpartReview)).isFalse()
            assertThat(board.visibleContentOf(counterpartReview)).isNull()
        }
        // 당사자가 아닌 회원도 볼 수 없다.
        assertThat(CoffeeChatReviewVisibilityRule.canViewContent(MemberId(99), theirs)).isFalse()
    }

    @Test
    fun `후기의 문자열 표현에는 내용이 없다`() {
        val review = review(me)

        assertThat(review.toString())
            .contains("requestId=7", "writerId=1")
            .doesNotContain("한 줄", "COMFORTABLE", "MET")
    }

    @Test
    fun `새 후기의 작성 시각은 마이크로초까지만 남긴다`() {
        val written =
            CoffeeChatReview.write(
                requestId = CoffeeChatRequestId(7),
                writerId = me,
                content = CoffeeChatReviewContent.of(CoffeeChatReviewType.NO_SHOW, null, null),
                now = Instant.parse("2027-01-05T03:00:00.123456789Z"),
            )

        assertThat(written.id).isNull()
        assertThat(written.writtenAt).isEqualTo(Instant.parse("2027-01-05T03:00:00.123456Z"))
    }

    private fun board(vararg reviews: CoffeeChatReview) = CoffeeChatReviewBoard(viewerId = me, counterpartId = counterpart, period = period, reviews = reviews.toList())

    private var sequence = 0L

    private fun review(
        writerId: MemberId,
        type: CoffeeChatReviewType = CoffeeChatReviewType.MET,
    ): CoffeeChatReview =
        CoffeeChatReview.restore(
            id = CoffeeChatReviewId(++sequence),
            requestId = CoffeeChatRequestId(7),
            writerId = writerId,
            content =
                if (type == CoffeeChatReviewType.MET) {
                    CoffeeChatReviewContent.of(type, listOf(CoffeeChatReviewKeyword.COMFORTABLE), "한 줄 후기")
                } else {
                    CoffeeChatReviewContent.of(type, null, null)
                },
            writtenAt = Instant.parse("2027-01-05T03:00:00Z"),
        )
}
