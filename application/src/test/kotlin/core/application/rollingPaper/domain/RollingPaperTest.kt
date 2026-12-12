package core.application.rollingPaper.domain

import core.domain.cohort.vo.CohortId
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.vo.RollingPaperId
import core.domain.rollingPaper.vo.RollingPaperMemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/**
 * 롤링페이퍼 도메인 규칙: 답장 여부(replyToId), 본인(참여자) 작성 금지, viewFor 내용 공개.
 * 보낸/받는 사람은 참여자 id 다.
 */
class RollingPaperTest {
    private val sender = RollingPaperMemberId(1)
    private val receiver = RollingPaperMemberId(2)

    @Test
    fun `replyToId 가 없으면 답장이 아니고 있으면 답장이다`() {
        assertThat(paper(replyToId = null).isReply).isFalse()
        assertThat(paper(replyToId = RollingPaperId(99)).isReply).isTrue()
    }

    @Test
    fun `보내는 참여자와 받는 참여자가 같으면 생성할 수 없다`() {
        assertThatThrownBy { paper(receiver = sender) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `마스킹 7종 - 관계 3종 x 공개 2종 + 보는 사람 참여자 없음`() {
        val other = RollingPaperMemberId(3)
        val public = paper(visibility = RollingPaperVisibility.PUBLIC)
        val private = paper(visibility = RollingPaperVisibility.PRIVATE)

        // PUBLIC: 받은 사람·보낸 사람·제3자 모두 보인다
        assertThat(public.isContentVisibleTo(receiver)).isTrue()
        assertThat(public.isContentVisibleTo(sender)).isTrue()
        assertThat(public.isContentVisibleTo(other)).isTrue()

        // PRIVATE: 받은 사람·보낸 사람만 보이고 제3자는 가려진다
        assertThat(private.isContentVisibleTo(receiver)).isTrue()
        assertThat(private.isContentVisibleTo(sender)).isTrue()
        assertThat(private.isContentVisibleTo(other)).isFalse()

        // 보는 사람 참여자 행이 없으면(null) 제3자로 보고 PUBLIC 만 공개
        assertThat(public.isContentVisibleTo(null)).isTrue()
        assertThat(private.isContentVisibleTo(null)).isFalse()
    }

    private fun paper(
        receiver: RollingPaperMemberId = this.receiver,
        visibility: RollingPaperVisibility = RollingPaperVisibility.PUBLIC,
        replyToId: RollingPaperId? = null,
    ): RollingPaper =
        RollingPaper(
            senderId = sender,
            receiverId = receiver,
            cohortId = CohortId(19),
            stationery = RollingPaperStationery.HOLLY,
            visibility = visibility,
            content = "메리 크리스마스",
            replyToId = replyToId,
            requestKey = "key",
        )
}
