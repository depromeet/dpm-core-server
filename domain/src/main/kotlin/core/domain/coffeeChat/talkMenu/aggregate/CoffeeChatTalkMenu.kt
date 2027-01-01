package core.domain.coffeeChat.talkMenu.aggregate

import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.vo.CohortId

/**
 * 한 기수의 토크 메뉴(이야기 주제) 한 개.
 *
 * - 문구([content])는 만들어진 뒤 바뀌지 않는다. 문구를 고치면 다른 메뉴가 새로 생기고 이전 메뉴는 세트에서 내려간다.
 *   그래서 참여자가 남긴 선택 기록은 언제 읽어도 그때 고른 문구를 가리킨다.
 * - [displayOrder] 가 있으면 지금 세트에 올라와 있는 메뉴이고, 그 값이 화면의 자리(1 부터)다.
 *   null 이면 세트에서 내려간 메뉴다. 내려간 메뉴와 그 선택 기록은 지우지 않고 남겨 둔다.
 *   같은 문구가 다시 세트에 들어오면 내려갔던 그 메뉴가 다시 올라온다.
 */
class CoffeeChatTalkMenu(
    val id: CoffeeChatTalkMenuId,
    val cohortId: CohortId,
    val content: String,
    val displayOrder: Int?,
) {
    /** 지금 세트에 올라와 있는지. */
    val isActive: Boolean get() = displayOrder != null

    /** [cohortId] 기수의 약속에서 지금 고를 수 있는 메뉴인지. 다른 기수의 메뉴와 세트에서 내려간 메뉴는 고를 수 없다. */
    fun isSelectableIn(cohortId: CohortId): Boolean = isActive && this.cohortId == cohortId

    override fun toString(): String = "CoffeeChatTalkMenu(id=$id, cohortId=$cohortId, displayOrder=$displayOrder)"

    companion object {
        /**
         * 한 세트의 메뉴 개수. 디자인(3 x 3 자판기)의 개수이며, 세트 등록·교체와 완료 판정이 모두 이 값을 쓴다.
         * DB 에는 이 숫자를 제약으로 넣지 않는다.
         */
        const val SET_SIZE = 9

        /** 문구의 최대 길이(유니코드 코드포인트). 기획에서 정한 글자 수가 아니라 저장 컬럼에 맞춘 기술적 한도다. */
        const val MAX_CONTENT_LENGTH = 100
    }
}
