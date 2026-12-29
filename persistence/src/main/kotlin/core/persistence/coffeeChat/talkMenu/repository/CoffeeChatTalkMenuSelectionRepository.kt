package core.persistence.coffeeChat.talkMenu.repository

import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.vo.MemberId
import org.jooq.DSLContext
import org.jooq.dsl.tables.references.COFFEE_CHAT_TALK_MENU_SELECTIONS
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 토크 메뉴 선택 기록 저장소. 고른 메뉴만 행으로 남긴다.
 *
 * 조회에는 트랜잭션 선언을 붙이지 않는다. 호출자의 트랜잭션(두 회원 행을 잠근 READ_COMMITTED 트랜잭션)에 그대로 참여해
 * 방금 바꾼 선택까지 읽어야 하기 때문이다. 쓰기는 트랜잭션 없이는 실행되지 않는다.
 */
@Repository
class CoffeeChatTalkMenuSelectionRepository(
    private val dsl: DSLContext,
) : CoffeeChatTalkMenuSelectionPersistencePort {
    override fun findSelectedMenuIds(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
    ): Set<CoffeeChatTalkMenuId> =
        dsl
            .select(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_TALK_MENU_ID)
            .from(COFFEE_CHAT_TALK_MENU_SELECTIONS)
            .where(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_REQUEST_ID.eq(requestId.value))
            .and(COFFEE_CHAT_TALK_MENU_SELECTIONS.MEMBER_ID.eq(memberId.value))
            .fetch { CoffeeChatTalkMenuId(requireNotNull(it.value1())) }
            .toSet()

    /**
     * (약속, 참여자, 메뉴)가 이미 있으면 아무것도 바꾸지 않는다. 중복 키 오류가 나지 않으므로 호출한 트랜잭션이
     * 롤백 전용으로 바뀌지 않는다. INSERT IGNORE 는 외래키 위반 같은 다른 오류까지 삼켜서 쓰지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun select(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
        now: Instant,
    ) {
        dsl
            .insertInto(COFFEE_CHAT_TALK_MENU_SELECTIONS)
            .set(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_REQUEST_ID, requestId.value)
            .set(COFFEE_CHAT_TALK_MENU_SELECTIONS.MEMBER_ID, memberId.value)
            .set(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_TALK_MENU_ID, menuId.value)
            .set(COFFEE_CHAT_TALK_MENU_SELECTIONS.CREATED_AT, now.toUtc())
            .onDuplicateKeyUpdate()
            .set(
                COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_TALK_MENU_SELECTION_ID,
                COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_TALK_MENU_SELECTION_ID,
            )
            .execute()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deselect(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
    ) {
        dsl
            .deleteFrom(COFFEE_CHAT_TALK_MENU_SELECTIONS)
            .where(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_REQUEST_ID.eq(requestId.value))
            .and(COFFEE_CHAT_TALK_MENU_SELECTIONS.MEMBER_ID.eq(memberId.value))
            .and(COFFEE_CHAT_TALK_MENU_SELECTIONS.COFFEE_CHAT_TALK_MENU_ID.eq(menuId.value))
            .execute()
    }

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)
}
