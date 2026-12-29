package core.domain.coffeeChat.request.vo

import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException
import core.domain.coffeeChat.request.service.CoffeeChatProposedTimeRule
import core.domain.member.vo.MemberId
import java.time.Instant

/**
 * 신청자가 보낸 신청 내용 한 벌. 본문만 보고 판단할 수 있는 규칙을 모두 통과한 값이다.
 *
 * 여기서 확인하는 것
 * - 이야기: 공백만으로는 안 되고 1 ~ 300자다. 글자 수는 유니코드 코드포인트로 세므로 이모지 한 개는 한 글자다
 *   (여러 코드포인트를 이어 붙인 이모지는 그 개수만큼 센다). 받은 그대로 저장하고 앞뒤를 다듬지 않는다.
 *   짝이 없는 서로게이트가 있으면 저장할 수 없는 글자라 거절한다([hasUnpairedSurrogate]).
 * - 제안 일시 두 개: 30분 단위여야 하고 서로 달라야 한다. 순서는 신청자가 보낸 그대로 둔다.
 * - 장소와 오픈채팅 링크: [CoffeeChatPlace], [CoffeeChatOpenChatUrl].
 * 현재 시각이나 상대의 상태에 따라 달라지는 규칙(지난 일시, 상대의 가능한 시간, 신청 자격)은 여기서 보지 않는다.
 *
 * 로그에 이야기와 링크가 남지 않도록 [toString] 은 식별에 필요한 값만 내보낸다.
 */
class CoffeeChatRequestContent private constructor(
    val receiverId: MemberId,
    val story: String,
    val firstProposedAt: Instant,
    val secondProposedAt: Instant,
    val place: CoffeeChatPlace,
    val openChatUrl: CoffeeChatOpenChatUrl,
) {
    val proposedTimes: List<Instant> get() = listOf(firstProposedAt, secondProposedAt)

    override fun toString(): String =
        "CoffeeChatRequestContent(receiverId=$receiverId, firstProposedAt=$firstProposedAt, " +
            "secondProposedAt=$secondProposedAt)"

    companion object {
        const val MAX_STORY_LENGTH = 300

        fun of(
            receiverId: MemberId,
            story: String,
            firstProposedAt: Instant,
            secondProposedAt: Instant,
            place: CoffeeChatPlace,
            openChatUrl: CoffeeChatOpenChatUrl,
        ): CoffeeChatRequestContent {
            if (story.isBlank()) violation(CoffeeChatRequestViolation.STORY_BLANK)
            if (story.hasUnpairedSurrogate()) violation(CoffeeChatRequestViolation.STORY_MALFORMED)
            if (story.codePointLength() > MAX_STORY_LENGTH) violation(CoffeeChatRequestViolation.STORY_TOO_LONG)
            if (!CoffeeChatProposedTimeRule.isOnGrid(firstProposedAt) ||
                !CoffeeChatProposedTimeRule.isOnGrid(secondProposedAt)
            ) {
                violation(CoffeeChatRequestViolation.PROPOSED_TIME_NOT_HALF_HOUR_UNIT)
            }
            if (firstProposedAt == secondProposedAt) violation(CoffeeChatRequestViolation.PROPOSED_TIMES_DUPLICATED)
            return CoffeeChatRequestContent(receiverId, story, firstProposedAt, secondProposedAt, place, openChatUrl)
        }

        private fun violation(violation: CoffeeChatRequestViolation): Nothing =
            throw InvalidCoffeeChatRequestException(violation)
    }
}
