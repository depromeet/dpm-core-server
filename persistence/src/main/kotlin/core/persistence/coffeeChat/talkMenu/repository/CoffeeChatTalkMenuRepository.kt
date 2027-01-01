package core.persistence.coffeeChat.talkMenu.repository

import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenu
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.vo.CohortId
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.dsl.tables.references.COFFEE_CHAT_TALK_MENUS
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * 기수별 토크 메뉴 저장소. 읽기와 쓰기를 모두 jOOQ 로 하고, 시각은 다른 테이블과 같이 UTC 기준 DATETIME(6) 으로 쓴다.
 *
 * 메뉴 행은 지우지 않는다. 세트에서 내리는 것은 display_order 를 NULL 로 바꾸는 것이다.
 * 쓰기는 세트 교체가 기수 잠금을 잡은 트랜잭션 안에서만 부른다. 서비스를 거치지 않고 불러도 트랜잭션 없이는 실행되지 않는다.
 * 선택·해제가 쓰는 잠금 조회([lockById])도 트랜잭션 안에서만 실행된다.
 */
@Repository
class CoffeeChatTalkMenuRepository(
    private val dsl: DSLContext,
) : CoffeeChatTalkMenuPersistencePort {
    override fun findActiveByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu> =
        dsl
            .select(MENU_FIELDS)
            .from(COFFEE_CHAT_TALK_MENUS)
            .where(COFFEE_CHAT_TALK_MENUS.COHORT_ID.eq(cohortId.value))
            .and(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER.isNotNull)
            .orderBy(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER.asc())
            .fetch(::toMenu)

    override fun findAllByCohortId(cohortId: CohortId): List<CoffeeChatTalkMenu> =
        dsl
            .select(MENU_FIELDS)
            .from(COFFEE_CHAT_TALK_MENUS)
            .where(COFFEE_CHAT_TALK_MENUS.COHORT_ID.eq(cohortId.value))
            .orderBy(COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID.asc())
            .fetch(::toMenu)

    /**
     * PK 한 행만 공유 잠금으로 읽는다. 선택·해제는 READ_COMMITTED 로 실행되므로 간격 잠금 없이 그 행만 잠기고,
     * 없는 ID 는 아무것도 잠그지 않는다. 세트 교체의 UPDATE 가 잡는 배타 잠금과 서로 기다린다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lockById(id: CoffeeChatTalkMenuId): CoffeeChatTalkMenu? =
        dsl
            .select(MENU_FIELDS)
            .from(COFFEE_CHAT_TALK_MENUS)
            .where(COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID.eq(id.value))
            .forShare()
            .fetchOne(::toMenu)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun retireAll(
        cohortId: CohortId,
        now: Instant,
    ) {
        dsl
            .update(COFFEE_CHAT_TALK_MENUS)
            .setNull(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER)
            .set(COFFEE_CHAT_TALK_MENUS.UPDATED_AT, now.toUtc())
            .where(COFFEE_CHAT_TALK_MENUS.COHORT_ID.eq(cohortId.value))
            .and(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER.isNotNull)
            .execute()
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun place(
        id: CoffeeChatTalkMenuId,
        displayOrder: Int,
        now: Instant,
    ) {
        val updated =
            dsl
                .update(COFFEE_CHAT_TALK_MENUS)
                .set(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER, displayOrder)
                .set(COFFEE_CHAT_TALK_MENUS.UPDATED_AT, now.toUtc())
                .where(COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID.eq(id.value))
                .execute()
        check(updated == 1) { "coffee chat talk menu to place was not found: $id" }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun add(
        cohortId: CohortId,
        content: String,
        displayOrder: Int,
        now: Instant,
    ): CoffeeChatTalkMenu {
        val createdAt = now.toUtc()
        val id =
            requireNotNull(
                dsl
                    .insertInto(COFFEE_CHAT_TALK_MENUS)
                    .set(COFFEE_CHAT_TALK_MENUS.COHORT_ID, cohortId.value)
                    .set(COFFEE_CHAT_TALK_MENUS.CONTENT, content)
                    .set(COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER, displayOrder)
                    .set(COFFEE_CHAT_TALK_MENUS.CREATED_AT, createdAt)
                    .set(COFFEE_CHAT_TALK_MENUS.UPDATED_AT, createdAt)
                    .returningResult(COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID)
                    .fetchOne(COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID),
            ) { "coffee chat talk menu id was not generated" }
        return CoffeeChatTalkMenu(
            id = CoffeeChatTalkMenuId(id),
            cohortId = cohortId,
            content = content,
            displayOrder = displayOrder,
        )
    }

    private fun toMenu(record: Record): CoffeeChatTalkMenu =
        CoffeeChatTalkMenu(
            id = CoffeeChatTalkMenuId(requireNotNull(record[COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID])),
            cohortId = CohortId(requireNotNull(record[COFFEE_CHAT_TALK_MENUS.COHORT_ID])),
            content = requireNotNull(record[COFFEE_CHAT_TALK_MENUS.CONTENT]),
            displayOrder = record[COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER],
        )

    // DATETIME(6) 에 맞춰 마이크로초 아래는 버린다.
    private fun Instant.toUtc(): LocalDateTime = LocalDateTime.ofInstant(truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC)

    companion object {
        private val MENU_FIELDS =
            listOf(
                COFFEE_CHAT_TALK_MENUS.COFFEE_CHAT_TALK_MENU_ID,
                COFFEE_CHAT_TALK_MENUS.COHORT_ID,
                COFFEE_CHAT_TALK_MENUS.CONTENT,
                COFFEE_CHAT_TALK_MENUS.DISPLAY_ORDER,
            )
    }
}
