package core.application.coffeeChat.request.application.service

import core.application.cohort.application.exception.CohortExceptionCode
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.application.support.CoffeeChatDeeperTestFixture
import core.application.support.FakeCoffeeChatRequestHistoryQuery
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.vo.CoffeeChatRequestEligibility
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class CoffeeChatRequestEligibilityCheckerTest {
    private val fixture = CoffeeChatDeeperTestFixture()
    private val checker = fixture.eligibilityChecker

    @Test
    fun `커피챗을 열어 둔 현재 기수 활동 회원에게는 신청할 수 있다`() {
        val requester = fixture.deeper(1)
        val target = fixture.deeper(2)

        val result = checker.check(requester, target)

        assertThat(result.isRequestable).isTrue()
        assertThat(result.blockReason).isNull()
        assertThat(result.reapplyAvailableAt).isNull()
        assertThat(result).isEqualTo(CoffeeChatRequestEligibility.requestable())
    }

    @Test
    fun `본인에게는 신청할 수 없다`() {
        val me = fixture.deeper(1)

        val result = checker.check(me, me)

        assertThat(result.isRequestable).isFalse()
        assertThat(result.blockReason).isEqualTo(CoffeeChatRequestBlockReason.SELF)
        assertThat(result.reapplyAvailableAt).isNull()
    }

    @Test
    fun `상대가 현재 기수 활동 회원이 아니면 열어 둔 설정이 남아 있어도 자격 미충족이다`() {
        val requester = fixture.deeper(1)
        val suspended = fixture.deeper(2)
        fixture.loseEligibility(suspended)

        assertThat(checker.check(requester, suspended).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        // 없는 회원도 같은 사유다. 존재 여부를 따로 드러내지 않는다.
        assertThat(checker.check(requester, MemberId(999)).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
    }

    @Test
    fun `상대가 닫아 두었거나 설정을 저장한 적이 없으면 수신 닫힘이다`() {
        val requester = fixture.deeper(1)
        val closed = fixture.deeper(2, open = false)
        val neverSaved = fixture.deeper(3, open = null)

        assertThat(checker.check(requester, closed).blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
        assertThat(checker.check(requester, neverSaved).blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
    }

    @Test
    fun `상대가 이전 기수에서만 열어 두었으면 이번 기수에서는 수신 닫힘이다`() {
        val requester = fixture.deeper(1)
        val target = fixture.deeper(2, open = null)
        fixture.setting(target, CohortId(18L), open = true)

        assertThat(checker.check(requester, target).blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
    }

    @Test
    fun `신청자가 자기 커피챗을 닫아 두었거나 설정이 없어도 신청할 수 있다`() {
        val closedRequester = fixture.deeper(1, open = false)
        val requesterWithoutSetting = fixture.deeper(3, open = null)
        val target = fixture.deeper(2)

        assertThat(checker.check(closedRequester, target).isRequestable).isTrue()
        assertThat(checker.check(requesterWithoutSetting, target).isRequestable).isTrue()
    }

    @Test
    fun `신청자가 현재 기수 활동 회원이 아니면 판정하지 않고 MEMBER-404-04 다`() {
        val requester = fixture.deeper(1)
        val target = fixture.deeper(2)
        fixture.loseEligibility(requester)

        listOf(target, requester, MemberId(999)).forEach { targetId ->
            assertThatThrownBy { checker.check(requester, targetId) }
                .isInstanceOfSatisfying(BusinessException::class.java) {
                    assertThat(it.getCode()).isEqualTo(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
                }
        }
    }

    @Test
    fun `신청자 자격 본인 여부 상대 자격 상대 수신 순서로 판정한다`() {
        val requester = fixture.deeper(1)
        val closedTarget = fixture.deeper(2, open = false)
        fixture.loseEligibility(closedTarget)

        // 자격도 없고 닫혀 있기도 한 상대는 앞 단계인 자격 미충족으로 판정한다.
        assertThat(checker.check(requester, closedTarget).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        assertThat(fixture.eligibilityChecks).containsExactly(1L, 2L)

        // 본인이면 상대 자격은 다시 확인하지 않는다.
        fixture.eligibilityChecks.clear()
        checker.check(requester, requester)
        assertThat(fixture.eligibilityChecks).containsExactly(1L)
    }

    @Test
    fun `신청 이력 판정 구현이 있으면 앞 단계를 모두 통과한 신청에만 묻고 그 결과를 그대로 돌려준다`() {
        // 이력 사유 값은 신청 생성(#858)에서 추가되므로 여기서는 결과가 그대로 전달되는지만 본다.
        val reapplyAvailableAt = Instant.parse("2027-01-05T03:00:00Z")
        val history =
            FakeCoffeeChatRequestHistoryQuery(
                CoffeeChatRequestEligibility.blocked(CoffeeChatRequestBlockReason.TARGET_CLOSED, reapplyAvailableAt),
            )
        val withHistory = CoffeeChatDeeperTestFixture(requestHistory = history)
        val requester = withHistory.deeper(1)
        val open = withHistory.deeper(2)
        val closed = withHistory.deeper(3, open = false)
        val ineligible = withHistory.deeper(4)
        withHistory.loseEligibility(ineligible)

        listOf(requester, closed, ineligible).forEach { withHistory.eligibilityChecker.check(requester, it) }
        assertThat(history.calls).isEmpty()

        val blocked = withHistory.eligibilityChecker.check(requester, open)
        assertThat(history.calls).containsExactly(requester to open)
        assertThat(blocked.isRequestable).isFalse()
        assertThat(blocked.reapplyAvailableAt).isEqualTo(reapplyAvailableAt)

        history.result = CoffeeChatRequestEligibility.requestable()
        assertThat(withHistory.eligibilityChecker.check(requester, open).isRequestable).isTrue()
    }

    @Test
    fun `신청자가 명함을 등록하지 않았으면 상대가 어떤 상태든 신청자 명함 미등록 사유다`() {
        val requester = fixture.deeper(1, card = false)
        val open = fixture.deeper(2)
        val closed = fixture.deeper(3, open = false)
        val withoutCard = fixture.deeper(4, card = false)
        val suspended = fixture.deeper(5)
        fixture.loseEligibility(suspended)

        listOf(open, closed, withoutCard, suspended, MemberId(999)).forEach { target ->
            val result = checker.check(requester, target)
            assertThat(result.isRequestable).isFalse()
            assertThat(result.blockReason)
                .describedAs("target=${target.value}")
                .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)
            assertThat(result.reapplyAvailableAt).isNull()
        }
        // 신청자 쪽에서 끝나므로 상대의 자격은 묻지 않는다.
        assertThat(fixture.eligibilityChecks.distinct()).containsExactly(1L)
        // 본인은 명함이 없어도 본인 사유가 먼저다.
        assertThat(checker.check(requester, requester).blockReason).isEqualTo(CoffeeChatRequestBlockReason.SELF)
    }

    @Test
    fun `신청자가 자기 커피챗을 열어 두었어도 명함이 없으면 신청할 수 없고 명함을 등록하면 바로 풀린다`() {
        // 명함 없이 열 수 없게 되기 전에 만들어진 열린 설정 행이 남은 회원.
        val requester = fixture.deeper(1, card = false, open = true)
        val target = fixture.deeper(2)

        assertThat(checker.check(requester, target).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED)

        fixture.registerCard(requester)

        assertThat(checker.check(requester, target).isRequestable).isTrue()
    }

    @Test
    fun `상대가 명함을 등록하지 않았으면 열어 둔 설정이 남아 있어도 자격 미충족이다`() {
        val requester = fixture.deeper(1)
        val openWithoutCard = fixture.deeper(2, card = false, open = true)
        val closedWithoutCard = fixture.deeper(3, card = false, open = false)

        listOf(openWithoutCard, closedWithoutCard).forEach { target ->
            assertThat(checker.check(requester, target).blockReason)
                .describedAs("target=${target.value}")
                .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        }

        // 상대가 명함을 등록하면 그 다음 단계(수신 열림)로 넘어간다.
        fixture.registerCard(openWithoutCard)
        fixture.registerCard(closedWithoutCard)
        assertThat(checker.check(requester, openWithoutCard).isRequestable).isTrue()
        assertThat(checker.check(requester, closedWithoutCard).blockReason).isEqualTo(CoffeeChatRequestBlockReason.TARGET_CLOSED)
    }

    @Test
    fun `상대가 명함을 비공개로 두었으면 열어 둔 설정이 남아 있어도 자격 미충족이고 이력 판정까지 가지 않는다`() {
        val history = FakeCoffeeChatRequestHistoryQuery()
        val withHistory = CoffeeChatDeeperTestFixture(requestHistory = history)
        val requester = withHistory.deeper(1)
        val target = withHistory.deeper(2)
        withHistory.hideCard(target)

        assertThat(withHistory.eligibilityChecker.check(requester, target).blockReason)
            .isEqualTo(CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE)
        assertThat(history.calls).isEmpty()

        // 다시 공개하면 그 다음 단계로 넘어간다.
        withHistory.cards.changeVisibility(target, isPublic = true)
        assertThat(withHistory.eligibilityChecker.check(requester, target).isRequestable).isTrue()
    }

    @Test
    fun `명함 없는 신청자와 명함 없는 상대는 이력 판정까지 가지 않는다`() {
        val history = FakeCoffeeChatRequestHistoryQuery()
        val withHistory = CoffeeChatDeeperTestFixture(requestHistory = history)
        val requester = withHistory.deeper(1)
        val requesterWithoutCard = withHistory.deeper(2, card = false)
        val target = withHistory.deeper(3)
        val targetWithoutCard = withHistory.deeper(4, card = false)

        withHistory.eligibilityChecker.check(requesterWithoutCard, target)
        withHistory.eligibilityChecker.check(requester, targetWithoutCard)

        assertThat(history.calls).isEmpty()
    }

    @Test
    fun `활성 기수가 없으면 이전 기수에 자격과 열린 설정이 남아 있어도 판정하지 않고 COHORT-404-1 이다`() {
        val requester = fixture.deeper(1)
        val target = fixture.deeper(2)
        assertThat(checker.check(requester, target).isRequestable).isTrue()
        fixture.deactivateAllCohorts()
        fixture.cohortQueries.clear()
        fixture.eligibilityChecks.clear()

        listOf(target, requester, MemberId(999)).forEach { targetId ->
            assertThatThrownBy { checker.check(requester, targetId) }
                .isInstanceOfSatisfying(BusinessException::class.java) {
                    assertThat(it.getCode()).isEqualTo(CohortExceptionCode.COHORT_NOT_FOUND)
                }
        }
        // 대체가 있는 활성 기수 조회는 쓰지 않았고, 회원 자격도 묻지 않았다.
        assertThat(fixture.cohortQueries).containsExactly("cohort", "cohort", "cohort")
        assertThat(fixture.eligibilityChecks).isEmpty()
    }

    @Test
    fun `기수를 받는 판정은 활성 기수를 읽지 않고 넘겨받은 기수로 자격과 수신 열림을 본다`() {
        val requester = fixture.deeper(1)
        val target = fixture.deeper(2)
        fixture.cohortQueries.clear()

        assertThat(checker.check(requester, target, fixture.cohortId).isRequestable).isTrue()
        assertThat(fixture.cohortQueries).isEmpty()

        // 활성 기수가 사라진 뒤에도 호출자가 이미 구해 둔 기수로는 같은 판정이 나온다(한 요청 안에서 기수를 다시 읽지 않는다).
        fixture.deactivateAllCohorts()
        assertThat(checker.check(requester, target, fixture.cohortId).isRequestable).isTrue()
        assertThat(checker.check(requester, requester, fixture.cohortId).blockReason).isEqualTo(CoffeeChatRequestBlockReason.SELF)
        assertThat(fixture.cohortQueries).isEmpty()
    }
}
