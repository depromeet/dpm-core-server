package core.application.coffeeChat.deeper.application.service

import core.application.cohort.application.exception.CohortExceptionCode
import core.application.common.exception.BusinessException
import core.application.common.exception.ExceptionCode
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.application.memberProfile.application.exception.BusinessCardExceptionCode
import core.application.support.CoffeeChatDeeperTestFixture
import core.application.support.CoffeeChatDeeperTestFixture.Companion.MONDAY_EVENING
import core.application.support.CoffeeChatDeeperTestFixture.Companion.SUNDAY_LAST_SLOT
import core.application.support.FakeCoffeeChatDeeperPersistencePort
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeper
import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.enums.BusinessCardAffiliationType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek

class CoffeeChatDeeperQueryServiceTest {
    private val fixture = CoffeeChatDeeperTestFixture()
    private val service = fixture.queryService

    @Test
    fun `목록은 현재 기수와 호출자 파트 필터 페이지 위치를 저장소에 넘기고 결과를 그대로 담는다`() {
        val viewer = fixture.deeper(1)
        fixture.deepers.result =
            CoffeeChatDeeperPage(
                totalCount = 47,
                deepers =
                    listOf(
                        CoffeeChatDeeper(8, "가람", MemberPart.DESIGN, 3, BusinessCardAffiliationType.EMPLOYED, "디프만"),
                        CoffeeChatDeeper(5, "나래", null, null, null, null),
                    ),
            )

        val response = service.getOpenDeepers(viewer, MemberPart.DESIGN, page = 3, size = 20)

        assertThat(fixture.deepers.calls)
            .containsExactly(FakeCoffeeChatDeeperPersistencePort.Call(fixture.cohortId, viewer, MemberPart.DESIGN, offset = 40, limit = 20))
        assertThat(response.totalElements).isEqualTo(47)
        assertThat(response.page).isEqualTo(3)
        assertThat(response.size).isEqualTo(20)
        assertThat(response.hasNext).isFalse()
        assertThat(response.deepers.map { it.memberId }).containsExactly(8L, 5L)
        with(response.deepers[0]) {
            assertThat(name).isEqualTo("가람")
            assertThat(part).isEqualTo(MemberPart.DESIGN)
            assertThat(teamNumber).isEqualTo(3)
            assertThat(affiliationType).isEqualTo(BusinessCardAffiliationType.EMPLOYED)
            assertThat(affiliationName).isEqualTo("디프만")
        }
        with(response.deepers[1]) {
            assertThat(part).isNull()
            assertThat(teamNumber).isNull()
            assertThat(affiliationType).isNull()
            assertThat(affiliationName).isNull()
        }
    }

    @Test
    fun `파트를 고르지 않으면 전체 조회로 넘기고 대상이 없으면 0 과 빈 목록이다`() {
        val viewer = fixture.deeper(1)

        val response = service.getOpenDeepers(viewer, part = null, page = 1, size = 20)

        assertThat(fixture.deepers.calls.single().part).isNull()
        assertThat(fixture.deepers.calls.single().offset).isZero()
        assertThat(response.totalElements).isZero()
        assertThat(response.deepers).isEmpty()
        assertThat(response.hasNext).isFalse()
    }

    @Test
    fun `다음 페이지 여부는 전체 수와 지금까지 넘긴 수로 정한다`() {
        val viewer = fixture.deeper(1)

        fun hasNext(
            total: Long,
            page: Int,
            size: Int,
        ): Boolean {
            fixture.deepers.result = CoffeeChatDeeperPage(total, emptyList())
            return service.getOpenDeepers(viewer, null, page, size).hasNext
        }

        assertThat(hasNext(total = 41, page = 2, size = 20)).isTrue()
        assertThat(hasNext(total = 40, page = 2, size = 20)).isFalse()
        assertThat(hasNext(total = 40, page = 1, size = 20)).isTrue()
        assertThat(hasNext(total = 5, page = 9, size = 20)).isFalse()
    }

    @Test
    fun `아주 큰 페이지 번호도 시작 위치가 넘치지 않는다`() {
        val viewer = fixture.deeper(1)

        val response = service.getOpenDeepers(viewer, null, page = Int.MAX_VALUE, size = 100)

        assertThat(fixture.deepers.calls.single().offset).isEqualTo((Int.MAX_VALUE - 1).toLong() * 100)
        assertThat(response.hasNext).isFalse()
    }

    @Test
    fun `페이지 번호나 크기가 범위를 벗어나면 조회하지 않고 GLOBAL-400-01 이다`() {
        val viewer = fixture.deeper(1)

        listOf(0 to 20, -1 to 20, 1 to 0, 1 to -5, 1 to 101).forEach { (page, size) ->
            assertCode(GlobalExceptionCode.INVALID_INPUT) { service.getOpenDeepers(viewer, null, page, size) }
        }
        assertThat(fixture.deepers.calls).isEmpty()

        service.getOpenDeepers(viewer, null, page = 1, size = 1)
        service.getOpenDeepers(viewer, null, page = 1, size = 100)
        assertThat(fixture.deepers.calls).hasSize(2)
    }

    @Test
    fun `호출자가 현재 기수 활동 회원이 아니면 목록을 조회하지 않고 MEMBER-404-04 다`() {
        val viewer = fixture.deeper(1)
        fixture.loseEligibility(viewer)

        assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { service.getOpenDeepers(viewer, null, 1, 20) }
        assertThat(fixture.deepers.calls).isEmpty()
    }

    @Test
    fun `열어 둔 디퍼의 명함과 가능한 시간과 신청 가능 여부를 한 번에 준다`() {
        val viewer = fixture.deeper(1)
        val target =
            fixture.deeper(
                2,
                name = "나래",
                teamNumber = 5,
                part = MemberPart.DESIGN,
                availableTimes = listOf(MONDAY_EVENING, SUNDAY_LAST_SLOT),
            )

        val response = service.getDeeperCard(viewer, target)

        with(response.businessCard) {
            assertThat(memberId).isEqualTo(2L)
            assertThat(name).isEqualTo("나래")
            assertThat(cohort).isEqualTo("19")
            assertThat(teamNumber).isEqualTo(5)
            assertThat(part).isEqualTo(MemberPart.DESIGN)
            assertThat(affiliationName).isEqualTo("디프만")
            assertThat(interests).containsExactly("커피")
        }
        assertThat(response.businessCard).isEqualTo(fixture.businessCardQueryService.getBusinessCard(viewer, target))
        assertThat(response.availableTimes.map { Triple(it.daysOfWeek, it.startTime, it.endTime) })
            .containsExactly(
                Triple(listOf(DayOfWeek.MONDAY), "19:00", "21:00"),
                Triple(listOf(DayOfWeek.SUNDAY), "23:30", "24:00"),
            )
        assertThat(response.availableTimes.map { it.memo }).containsExactly("강남역 근처면 좋아요", null)
        assertThat(response.requestEligibility.requestable).isTrue()
        assertThat(response.requestEligibility.blockReason).isNull()
        assertThat(response.requestEligibility.reapplyAvailableAt).isNull()
    }

    @Test
    fun `닫아 둔 디퍼의 명함은 보이지만 가능한 시간은 비고 수신 닫힘으로 판정한다`() {
        val viewer = fixture.deeper(1)
        val closed = fixture.deeper(2, open = false)
        val neverSaved = fixture.deeper(3, open = null)

        listOf(closed, neverSaved).forEach { target ->
            val response = service.getDeeperCard(viewer, target)

            assertThat(response.businessCard.memberId).isEqualTo(target.value)
            assertThat(response.availableTimes).isEmpty()
            assertThat(response.requestEligibility.requestable).isFalse()
            assertThat(response.requestEligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
        }
    }

    @Test
    fun `본인 ID 로 조회하면 내 명함과 가능한 시간이 보이고 본인 사유로 신청할 수 없다`() {
        val me = fixture.deeper(1)

        val response = service.getDeeperCard(me, me)

        assertThat(response.businessCard.memberId).isEqualTo(1L)
        assertThat(response.availableTimes).hasSize(1)
        assertThat(response.requestEligibility.requestable).isFalse()
        assertThat(response.requestEligibility.blockReason).isEqualTo(CoffeeChatRequestBlockReason.SELF)
    }

    @Test
    fun `내 명함이 비공개여도 내 명함 미리보기는 보이고 다른 디퍼의 상세도 볼 수 있다`() {
        val me = fixture.deeper(1)
        val target = fixture.deeper(2)
        fixture.hideCard(me)

        assertThat(service.getDeeperCard(me, me).businessCard.memberId).isEqualTo(1L)
        assertThat(service.getDeeperCard(me, target).businessCard.memberId).isEqualTo(2L)
    }

    @Test
    fun `내가 커피챗을 닫아 두었어도 열어 둔 디퍼에게는 신청할 수 있다`() {
        val viewer = fixture.deeper(1, open = false)
        val target = fixture.deeper(2)

        assertThat(service.getDeeperCard(viewer, target).requestEligibility.requestable).isTrue()
    }

    @Test
    fun `조회할 수 없는 디퍼와 명함 미등록·비공개 디퍼는 명함 조회와 같은 404 다`() {
        val viewer = fixture.deeper(1)
        val withoutCard = fixture.deeper(2, card = false)
        val suspended = fixture.deeper(3)
        fixture.loseEligibility(suspended)
        val hidden = fixture.deeper(4)
        fixture.hideCard(hidden)

        mapOf(
            withoutCard to BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND,
            hidden to BusinessCardExceptionCode.BUSINESS_CARD_NOT_FOUND,
            suspended to MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND,
            MemberId(999) to MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND,
        ).forEach { (target, code) ->
            assertCode(code) { service.getDeeperCard(viewer, target) }
            // 명함 조회(#854)가 내는 코드와 같아야 한다.
            assertCode(code) { fixture.businessCardQueryService.getBusinessCard(viewer, target) }
        }
    }

    @Test
    fun `호출자가 현재 기수 활동 회원이 아니면 대상의 명함 등록 여부와 무관하게 MEMBER-404-04 다`() {
        val viewer = fixture.deeper(1)
        val withCard = fixture.deeper(2)
        val withoutCard = fixture.deeper(3, card = false)
        fixture.loseEligibility(viewer)

        listOf(withCard, withoutCard, viewer, MemberId(999)).forEach { target ->
            assertCode(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND) { service.getDeeperCard(viewer, target) }
        }
    }

    @Test
    fun `명함을 등록하지 않은 호출자도 목록과 다른 디퍼의 명함과 가능한 시간을 볼 수 있고 신청만 막힌다`() {
        val viewer = fixture.deeper(1, card = false, open = null)
        val target = fixture.deeper(2, availableTimes = listOf(MONDAY_EVENING, SUNDAY_LAST_SLOT))
        val closed = fixture.deeper(3, open = false)
        fixture.deepers.result = CoffeeChatDeeperPage(totalCount = 0, deepers = emptyList())

        assertThat(service.getOpenDeepers(viewer, null, 1, 20).totalElements).isZero()
        assertThat(fixture.deepers.calls).hasSize(1)

        val card = service.getDeeperCard(viewer, target)
        assertThat(card.businessCard.memberId).isEqualTo(2L)
        assertThat(card.availableTimes).hasSize(2)
        assertThat(card.requestEligibility.requestable).isFalse()
        assertThat(card.requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)

        // 닫아 둔 상대의 화면에서도 같은 사유다. 상대의 가능한 시간은 닫혀 있으니 비어 있다.
        val closedCard = service.getDeeperCard(viewer, closed)
        assertThat(closedCard.availableTimes).isEmpty()
        assertThat(closedCard.requestEligibility.blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)

        // 상세의 판정은 신청 생성이 쓰는 판정과 같다.
        assertThat(card.requestEligibility.blockReason).isEqualTo(fixture.eligibilityChecker.check(viewer, target).blockReason)

        // 명함을 등록하면 바로 신청할 수 있다.
        fixture.registerCard(viewer)
        assertThat(service.getDeeperCard(viewer, target).requestEligibility.requestable).isTrue()
    }

    @Test
    fun `활성 기수가 없으면 이전 기수에 자격과 열린 설정이 남아 있어도 목록과 상세 모두 COHORT-404-1 이다`() {
        val viewer = fixture.deeper(1)
        val target = fixture.deeper(2)
        fixture.deactivateAllCohorts()
        fixture.cohortQueries.clear()
        fixture.eligibilityChecks.clear()

        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) { service.getOpenDeepers(viewer, null, 1, 20) }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) { service.getOpenDeepers(viewer, MemberPart.SERVER, 1, 20) }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) { service.getDeeperCard(viewer, target) }
        assertCode(CohortExceptionCode.COHORT_NOT_FOUND) { service.getDeeperCard(viewer, viewer) }

        // 대체 없는 활성 기수 조회에서 끝난다. 이전 기수로 목록을 읽거나 자격을 묻지 않는다.
        assertThat(fixture.cohortQueries).containsExactly("cohort", "cohort", "cohort", "cohort")
        assertThat(fixture.deepers.calls).isEmpty()
        assertThat(fixture.eligibilityChecks).isEmpty()
    }

    @Test
    fun `목록과 상세의 커피챗 조회는 한 요청에서 활성 기수를 대체 없이 읽어 그 값을 쓴다`() {
        val viewer = fixture.deeper(1)
        val target = fixture.deeper(2)
        fixture.cohortQueries.clear()

        service.getOpenDeepers(viewer, null, 1, 20)
        assertThat(fixture.cohortQueries).containsExactly("cohort")
        assertThat(fixture.deepers.calls.single().cohortId).isEqualTo(fixture.cohortId)

        fixture.cohortQueries.clear()
        service.getDeeperCard(viewer, target)
        // 커피챗의 판정·설정 조회가 한 번, 타인 명함의 조회 자격 확인이 한 번이다. 둘 다 이전 기수로 넘어가지 않는 조회다.
        // 판정과 설정 조회가 각자 다시 읽으면 두 번보다 많아진다.
        assertThat(fixture.cohortQueries.filter { it == "cohort" }).hasSize(2)
    }

    private fun assertCode(
        code: ExceptionCode,
        block: () -> Unit,
    ) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.getCode()).isEqualTo(code) }
    }
}
