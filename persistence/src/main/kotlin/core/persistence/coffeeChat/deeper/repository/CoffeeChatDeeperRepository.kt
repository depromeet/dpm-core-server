package core.persistence.coffeeChat.deeper.repository

import core.domain.coffeeChat.deeper.port.outbound.CoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeper
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import core.domain.coffeeChat.deeper.vo.CoffeeChatDeeperPartRotation
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import core.persistence.member.repository.currentCohortActiveMemberCondition
import core.persistence.member.repository.currentCohortTeamNumberField
import core.persistence.member.repository.notTestAccountEmail
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.dsl.tables.references.BUSINESS_CARDS
import org.jooq.dsl.tables.references.COFFEE_CHAT_SETTINGS
import org.jooq.dsl.tables.references.MEMBERS
import org.jooq.impl.DSL
import org.jooq.impl.DSL.exists
import org.jooq.impl.DSL.inline
import org.jooq.impl.DSL.partitionBy
import org.jooq.impl.DSL.rowNumber
import org.jooq.impl.DSL.selectOne
import org.springframework.stereotype.Repository

/**
 * 커피챗을 열어둔 디퍼 목록 조회(jOOQ). 대상 조건·전체 수·페이지를 이 한 곳에서 만든다.
 *
 * 회원 자격은 디퍼 프로필 카드·명함·커피챗 설정과 같은 [currentCohortActiveMemberCondition] 을 쓴다.
 * 쿼리는 요청 한 번에 최대 두 번(전체 수 한 번, 페이지 한 번)이고 페이지에 담기는 행 수와 무관하다.
 * 이름·파트·팀·소속은 페이지 쿼리가 함께 읽으므로 행마다 따로 조회하지 않는다.
 */
@Repository
class CoffeeChatDeeperRepository(
    private val dsl: DSLContext,
) : CoffeeChatDeeperPersistencePort {
    override fun findOpenDeepers(
        cohortId: CohortId,
        viewerId: MemberId,
        part: MemberPart?,
        offset: Long,
        limit: Int,
    ): CoffeeChatDeeperPage {
        val target = openDeeperCondition(cohortId.value, viewerId.value, part)
        val totalCount = dsl.selectCount().from(MEMBERS).where(target).fetchOne(0, Long::class.java) ?: 0L
        if (totalCount <= offset) return CoffeeChatDeeperPage(totalCount, emptyList())
        val deepers =
            if (part == null) {
                findRotatedByPart(cohortId.value, target, offset, limit)
            } else {
                findInMemberIdOrder(cohortId.value, target, offset, limit)
            }
        return CoffeeChatDeeperPage(totalCount, deepers)
    }

    /**
     * 전체 조회. 대상만 남긴 뒤 파트 안에서 회원 ID 순으로 순번을 매기고(1, 2, 3 …),
     * 미배정 여부 → 순번 → 파트 순서 → 회원 ID 로 정렬한다.
     * 순번이 같은 줄끼리 파트 순서대로 나오므로 파트가 한 명씩 번갈아 노출되고, 인원이 소진된 파트는 그 순번에 줄이 없어 저절로 건너뛴다.
     * 미배정 회원은 맨 앞 정렬 키로 다섯 파트 전체의 뒤에 두므로 순환에 끼지 않고, 그 안에서는 순번이 곧 회원 ID 순서다.
     * 순번은 대상 전체에 대해 매긴 뒤에 자르고 마지막 정렬 키가 회원 ID 라 순서가 하나로 정해진다. 페이지를 넘겨도 순서가 이어진다.
     *
     * 안쪽 조회는 페이지에 들어갈 회원 ID 만 고르고, 표시할 정보는 그 회원들만 바깥에서 읽는다.
     */
    private fun findRotatedByPart(
        cohortId: Long,
        target: Condition,
        offset: Long,
        limit: Int,
    ): List<CoffeeChatDeeper> {
        val rotationOrder = partRotationOrder()
        val partOrder = rotationOrder.`as`("part_order")
        val partSequence =
            rowNumber().over(partitionBy(rotationOrder).orderBy(MEMBERS.MEMBER_ID)).`as`("part_sequence")
        val unassignedLast =
            DSL.`when`(rotationOrder.gt(inline(CoffeeChatDeeperPartRotation.ORDER.size)), inline(1))
                .otherwise(inline(0))
                .`as`("unassigned_last")
        val page =
            dsl.select(MEMBERS.MEMBER_ID, unassignedLast, partOrder, partSequence)
                .from(MEMBERS)
                .where(target)
                .orderBy(unassignedLast, partSequence, partOrder, MEMBERS.MEMBER_ID)
                .limit(limit)
                .offset(offset)
                .asTable("page")
        val pageMemberId = requireNotNull(page.field(MEMBERS.MEMBER_ID))
        val teamNumber = currentCohortTeamNumberField(cohortId)
        return dsl.select(deeperFields(teamNumber))
            .from(page)
            .join(MEMBERS).on(MEMBERS.MEMBER_ID.eq(pageMemberId))
            // 대상 조건이 명함 등록을 요구하므로 안쪽 조회로 줄지 않는다. 회원당 명함은 하나(UNIQUE)라 행이 늘지도 않는다.
            .join(BUSINESS_CARDS).on(BUSINESS_CARDS.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
            .orderBy(page.field(unassignedLast), page.field(partSequence), page.field(partOrder), MEMBERS.MEMBER_ID)
            .fetch { it.toDeeper(teamNumber) }
    }

    /** 단일 파트 조회. 한 파트 안에서는 번갈아 낼 것이 없어 회원 ID 순으로만 정렬한다. */
    private fun findInMemberIdOrder(
        cohortId: Long,
        target: Condition,
        offset: Long,
        limit: Int,
    ): List<CoffeeChatDeeper> {
        val teamNumber = currentCohortTeamNumberField(cohortId)
        return dsl.select(deeperFields(teamNumber))
            .from(MEMBERS)
            .join(BUSINESS_CARDS).on(BUSINESS_CARDS.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
            .where(target)
            .orderBy(MEMBERS.MEMBER_ID)
            .limit(limit)
            .offset(offset)
            .fetch { it.toDeeper(teamNumber) }
    }

    /**
     * 목록에 노출할 회원 조건. 전체 수와 페이지가 같은 조건을 쓴다.
     * - 커피챗 열림은 설정 저장소(CoffeeChatSettingRepository.findOpenMemberIds)와 같은 기준이다: 그 기수의 설정 행이 열려 있음.
     * - 명함 등록과 공개는 명함 상세 조회가 요구하는 조건이다. 빠지면 목록에 뜬 회원의 상세가 BUSINESS_CARD-404-01 이 된다.
     * - QA(@dpm.test) 제외는 자격이 아니라 사람이 보는 목록의 표시용 필터다. 상세 조회와 신청 가능 여부 판정에는 걸지 않는다.
     */
    private fun openDeeperCondition(
        cohortId: Long,
        viewerId: Long,
        part: MemberPart?,
    ): Condition {
        val condition =
            currentCohortActiveMemberCondition(cohortId)
                .and(MEMBERS.MEMBER_ID.ne(viewerId))
                .and(
                    exists(
                        selectOne().from(COFFEE_CHAT_SETTINGS)
                            .where(COFFEE_CHAT_SETTINGS.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
                            .and(COFFEE_CHAT_SETTINGS.COHORT_ID.eq(cohortId))
                            .and(COFFEE_CHAT_SETTINGS.IS_OPEN.eq(true)),
                    ),
                )
                .and(
                    exists(
                        selectOne().from(BUSINESS_CARDS)
                            .where(BUSINESS_CARDS.MEMBER_ID.eq(MEMBERS.MEMBER_ID))
                            .and(BUSINESS_CARDS.IS_PUBLIC.eq(true)),
                    ),
                )
                .and(notTestAccountEmail())
        return if (part == null) condition else condition.and(exactPart().eq(inline(part.name)))
    }

    /**
     * 파트를 번갈아 노출하는 순서 번호(1부터). 순서는 [CoffeeChatDeeperPartRotation.ORDER] 를 따른다.
     * 파트가 없거나 다섯 이름과 정확히 같지 않은 값이면 마지막 번호(파트 수 + 1)를 준다. 이 번호의 회원은 미배정으로 보고
     * 순환에 넣지 않으며 다섯 파트의 순환이 끝난 뒤에 붙인다. 미배정 회원을 목록에서 빼지 않기 위한 기술적 기본값으로,
     * 기획에서 정한 위치가 아니다(사용자 결정 항목).
     */
    private fun partRotationOrder(): Field<Int> {
        val parts = CoffeeChatDeeperPartRotation.ORDER
        val first = DSL.case_(exactPart()).`when`(inline(parts.first().name), inline(1))
        return parts.drop(1)
            .foldIndexed(first) { index, step, part -> step.`when`(inline(part.name), inline(index + 2)) }
            .otherwise(inline(parts.size + 1))
    }

    /**
     * 파트 값을 바이트 그대로 비교하기 위한 식. 컬럼의 정렬 규칙(collation)이 대소문자를 구분하지 않으면 `design` 도 DESIGN 과 같다고
     * 판정하는데, 응답은 [MemberPart.valueOf] 로 정확히 같은 이름만 파트로 읽는다(디퍼 프로필 카드·명함과 같다).
     * 필터·순환 묶음과 응답의 part 가 서로 다른 기준이 되지 않도록 SQL 쪽을 정확 일치로 맞춘다.
     */
    private fun exactPart(): Field<String> = DSL.field("cast({0} as binary)", String::class.java, MEMBERS.PART)

    private fun deeperFields(teamNumber: Field<Int?>): List<Field<*>> =
        listOf(
            MEMBERS.MEMBER_ID,
            MEMBERS.NAME,
            MEMBERS.PART,
            teamNumber,
            BUSINESS_CARDS.AFFILIATION_TYPE,
            BUSINESS_CARDS.AFFILIATION_NAME,
        )

    private fun Record.toDeeper(teamNumber: Field<Int?>): CoffeeChatDeeper =
        CoffeeChatDeeper(
            memberId = requireNotNull(this[MEMBERS.MEMBER_ID]),
            name = requireNotNull(this[MEMBERS.NAME]),
            part = this[MEMBERS.PART]?.let { runCatching { MemberPart.valueOf(it) }.getOrNull() },
            teamNumber = this[teamNumber],
            affiliationType =
                this[BUSINESS_CARDS.AFFILIATION_TYPE]
                    ?.let { runCatching { BusinessCardAffiliationType.valueOf(it) }.getOrNull() },
            affiliationName = this[BUSINESS_CARDS.AFFILIATION_NAME],
        )
}
