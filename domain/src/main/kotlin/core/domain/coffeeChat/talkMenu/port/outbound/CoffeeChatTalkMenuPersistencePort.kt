package core.domain.coffeeChat.talkMenu.port.outbound

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.vo.CohortId
import java.time.Instant

/**
 * 기수별 토크 메뉴 저장소. 메뉴 행은 지우지 않는다. 세트에서 내려간 메뉴는 자리 값만 비운 채 남는다.
 *
 * 쓰기([retireAll], [place], [add])는 세트 교체가 기수 잠금을 잡은 트랜잭션 안에서 순서대로 부른다.
 * 한 기수의 같은 자리에는 메뉴가 하나만 올라갈 수 있으므로, 교체는 먼저 모두 내린 뒤([retireAll]) 자리에 올린다.
 * 트랜잭션 밖에서 부르면 예외가 난다. 잠금 조회([lockById])도 같다.
 */
interface CoffeeChatTalkMenuPersistencePort {
    /** [cohortId] 기수의 지금 세트. 자리 순서대로다. 등록된 세트가 없으면 빈 목록이다. */
    fun findActiveByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu>

    /** [cohortId] 기수의 모든 메뉴(세트에서 내려간 메뉴 포함). ID 오름차순이다. */
    fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu>

    /**
     * 메뉴 한 개를 공유 잠금(FOR SHARE)으로 읽는다. 기수와 세트에 올라와 있는지는 따지지 않는다. 없으면 null.
     *
     * 참여자의 선택·해제가 이 반환값으로 메뉴가 지금 세트에 있는지 판정한다. 잠금은 트랜잭션이 끝날 때까지 유지되므로
     * 그동안 세트 교체([retireAll], [place])는 이 메뉴의 자리를 바꾸지 못하고 기다린다. 교체가 먼저 이 행을 바꾸는 중이면
     * 이 조회가 교체의 커밋을 기다린 뒤 바뀐 자리 값을 읽는다. 여러 선택·해제가 같은 메뉴를 함께 잠글 수 있다.
     * 트랜잭션 밖에서 부르면 예외가 난다.
     */
    fun lockById(id: CoffeeChatTalkMenuId): CoffeeChatTalkMenu?

    /** [cohortId] 기수의 세트에 올라와 있는 메뉴를 모두 내린다(자리 값을 비운다). 행과 선택 기록은 그대로다. */
    fun retireAll(
        cohortId: CohortId,
        now: Instant,
    )

    /** 이미 있는 메뉴를 [displayOrder] 자리에 올린다. */
    fun place(
        id: CoffeeChatTalkMenuId,
        displayOrder: Int,
        now: Instant,
    )

    /** 새 메뉴를 만들어 [displayOrder] 자리에 올리고, ID 가 채워진 메뉴를 돌려준다. */
    fun add(
        cohortId: CohortId,
        content: String,
        displayOrder: Int,
        now: Instant,
    ): CoffeeChatTalkMenu
}
