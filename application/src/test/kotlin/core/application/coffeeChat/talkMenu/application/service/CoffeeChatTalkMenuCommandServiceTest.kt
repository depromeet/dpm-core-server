package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.COHORT
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.DESIGN_CONTENTS
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.ORGANIZER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.PREVIOUS_COHORT
import core.application.common.exception.BusinessException
import core.domain.authorization.vo.RoleType
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberActivityStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuCommandServiceTest {
    private val fixture = CoffeeChatTalkMenuTestFixture()
    private val service = fixture.commandService
    private val organizer = fixture.organizer(ORGANIZER)

    // ---------- 등록 ----------

    @Test
    fun `처음 등록하면 현재 기수에 보낸 순서대로 9개가 올라간다`() {
        val response = service.replaceMenus(organizer, DESIGN_CONTENTS)

        assertThat(response.cohortId).isEqualTo(COHORT.value)
        assertThat(response.requiredCount).isEqualTo(9)
        assertThat(response.menus.map { it.content }).containsExactlyElementsOf(DESIGN_CONTENTS)
        assertThat(response.menus.map { it.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(response.menus.map { it.menuId }).doesNotHaveDuplicates()
        assertThat(fixture.menus.all()).allSatisfy { assertThat(it.cohortId).isEqualTo(COHORT) }
        assertThat(fixture.menus.row(CoffeeChatTalkMenuId(response.menus.first().menuId)).createdAt)
            .isEqualTo(fixture.clock.instant())
    }

    @Test
    fun `문구의 앞뒤 공백은 떼고 저장한다`() {
        val response = service.replaceMenus(organizer, DESIGN_CONTENTS.map { "  $it " })

        assertThat(response.menus.map { it.content }).containsExactlyElementsOf(DESIGN_CONTENTS)
    }

    @Test
    fun `세트의 기수는 요청한 시점의 활성 기수다`() {
        val next = CohortId(20)
        fixture.cohorts.active = next
        val nextOrganizer = fixture.organizer(91, next)

        val response = service.replaceMenus(nextOrganizer, DESIGN_CONTENTS)

        assertThat(response.cohortId).isEqualTo(20L)
        assertThat(fixture.menus.findActiveByCohortId(next)).hasSize(9)
        assertThat(fixture.menus.findActiveByCohortId(COHORT)).isEmpty()
    }

    // ---------- 교체 ----------

    @Test
    fun `지금 세트와 같은 요청은 아무것도 쓰지 않는다`() {
        val first = service.replaceMenus(organizer, DESIGN_CONTENTS)
        val writesAfterFirst = fixture.events.size
        fixture.clock.now = fixture.clock.now.plusSeconds(60)

        val second = service.replaceMenus(organizer, DESIGN_CONTENTS.map { " $it" })

        assertThat(second).isEqualTo(first)
        assertThat(fixture.events.drop(writesAfterFirst)).isEmpty()
        assertThat(fixture.menus.all()).hasSize(9)
    }

    @Test
    fun `순서만 바꾸면 메뉴 ID 가 그대로이고 새 행이 생기지 않는다`() {
        val first = service.replaceMenus(organizer, DESIGN_CONTENTS)
        val idByContent = first.menus.associate { it.content to it.menuId }

        val second = service.replaceMenus(organizer, DESIGN_CONTENTS.reversed())

        assertThat(second.menus.map { it.content }).containsExactlyElementsOf(DESIGN_CONTENTS.reversed())
        assertThat(second.menus.map { it.displayOrder }).containsExactlyElementsOf(1..9)
        assertThat(second.menus).allSatisfy { assertThat(it.menuId).isEqualTo(idByContent.getValue(it.content)) }
        assertThat(fixture.menus.all()).hasSize(9)
    }

    @Test
    fun `자리가 겹치지 않도록 모두 내린 뒤에 올린다`() {
        service.replaceMenus(organizer, DESIGN_CONTENTS)
        val before = fixture.events.size

        service.replaceMenus(organizer, DESIGN_CONTENTS.reversed())

        val writes = fixture.events.drop(before)
        assertThat(writes.first()).isEqualTo("retireAll:$COHORT")
        assertThat(writes.drop(1)).hasSize(9).allSatisfy { assertThat(it).startsWith("place:") }
    }

    @Test
    fun `문구를 고친 자리에는 새 메뉴가 생기고 이전 메뉴는 지워지지 않고 세트에서 내려간다`() {
        val first = service.replaceMenus(organizer, DESIGN_CONTENTS)
        val replaced = first.menus[4]
        fixture.clock.now = fixture.clock.now.plusSeconds(60)

        val second = service.replaceMenus(organizer, DESIGN_CONTENTS.map { if (it == "커피 FREE") "커피 FREE!" else it })

        assertThat(second.menus[4].content).isEqualTo("커피 FREE!")
        assertThat(second.menus[4].menuId).isNotIn(first.menus.map { it.menuId })
        assertThat(second.menus.filterIndexed { index, _ -> index != 4 })
            .containsExactlyElementsOf(first.menus.filterIndexed { index, _ -> index != 4 })
        val retired = fixture.menus.findById(CoffeeChatTalkMenuId(replaced.menuId))
        assertThat(retired?.content).isEqualTo(replaced.content)
        assertThat(retired?.displayOrder).isNull()
        assertThat(fixture.menus.all()).hasSize(10)
        assertThat(fixture.menus.row(CoffeeChatTalkMenuId(replaced.menuId)).updatedAt)
            .isEqualTo(fixture.clock.instant())
    }

    @Test
    fun `내려간 메뉴의 문구를 다시 넣으면 같은 메뉴가 다시 올라온다`() {
        val first = service.replaceMenus(organizer, DESIGN_CONTENTS)
        service.replaceMenus(organizer, DESIGN_CONTENTS.map { if (it == "커피 FREE") "커피 FREE!" else it })

        val restored = service.replaceMenus(organizer, DESIGN_CONTENTS)

        assertThat(restored).isEqualTo(first)
        assertThat(fixture.menus.all()).hasSize(10)
        assertThat(fixture.menus.all().single { it.content == "커피 FREE!" }.displayOrder).isNull()
    }

    @Test
    fun `다른 기수의 메뉴는 건드리지 않는다`() {
        val previous = fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴")

        service.replaceMenus(organizer, DESIGN_CONTENTS)
        service.replaceMenus(organizer, DESIGN_CONTENTS.reversed())

        assertThat(fixture.menus.findActiveByCohortId(PREVIOUS_COHORT).map { it.id to it.displayOrder })
            .containsExactlyElementsOf(previous.map { it.id to it.displayOrder })
    }

    @Test
    fun `같은 문구가 다른 기수에 있어도 그 기수의 메뉴를 가져다 쓰지 않는다`() {
        val previous =
            DESIGN_CONTENTS.mapIndexed { index, content ->
                fixture.menus.add(PREVIOUS_COHORT, content, index + 1, fixture.clock.instant())
            }

        val response = service.replaceMenus(organizer, DESIGN_CONTENTS)

        assertThat(response.menus.map { it.menuId }).doesNotContainAnyElementsOf(previous.map { it.id.value })
        assertThat(fixture.menus.all()).hasSize(18)
    }

    // ---------- 입력 오류 ----------

    @Test
    fun `개수가 9개가 아니면 거절하고 기존 세트를 그대로 둔다`() {
        val first = service.replaceMenus(organizer, DESIGN_CONTENTS)
        val before = fixture.events.size

        assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS.take(8)) })
            .isEqualTo("COFFEE_CHAT_TALK_MENU-400-01")
        assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS + "열 번째") })
            .isEqualTo("COFFEE_CHAT_TALK_MENU-400-01")
        assertThat(codeOf { service.replaceMenus(organizer, emptyList()) }).isEqualTo("COFFEE_CHAT_TALK_MENU-400-01")

        assertThat(fixture.events.drop(before)).isEmpty()
        assertThat(fixture.queryService.getManagementMenus(organizer)).isEqualTo(first)
    }

    @Test
    fun `비었거나 너무 길거나 줄바꿈이 든 문구는 거절한다`() {
        listOf(" ", "가".repeat(101), "두\n줄", "두\u2028줄", "두\u2029문단").forEach { bad ->
            assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS.dropLast(1) + bad) })
                .isEqualTo("COFFEE_CHAT_TALK_MENU-400-02")
        }
        assertThat(fixture.menus.all()).isEmpty()
    }

    @Test
    fun `같은 문구가 둘이면 거절한다`() {
        assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS.dropLast(1) + " 온 이유 ") })
            .isEqualTo("COFFEE_CHAT_TALK_MENU-400-03")
        assertThat(fixture.menus.all()).isEmpty()
    }

    // ---------- 권한 ----------

    @Test
    fun `현재 기수 운영 권한이 없는 회원은 등록할 수 없다`() {
        fixture.stubRole(11, COHORT, RoleType.Deeper)
        fixture.stubRole(12, PREVIOUS_COHORT, RoleType.Organizer)
        fixture.stubRole(13, COHORT, RoleType.Organizer, MemberActivityStatus.SUSPENDED)

        listOf(11L, 12L, 13L, 14L).forEach { memberId ->
            assertThat(codeOf { service.replaceMenus(MemberId(memberId), DESIGN_CONTENTS) })
                .describedAs("회원 %d", memberId)
                .isEqualTo("GLOBAL-403-01")
        }
        assertThat(fixture.menus.all()).isEmpty()
    }

    @Test
    fun `권한 확인이 입력 검증보다 먼저다`() {
        fixture.stubRole(11, COHORT, RoleType.Deeper)

        assertThat(codeOf { service.replaceMenus(MemberId(11), emptyList()) }).isEqualTo("GLOBAL-403-01")
    }

    @Test
    fun `요청 권한을 계산한 뒤 활성 기수가 바뀌었으면 새 기수 기준으로 거절한다`() {
        // 컨트롤러의 권한 검사는 19기 운영진으로 통과했지만, 서비스가 기수를 잠그고 읽었을 때는 20기가 활성이다.
        fixture.cohorts.active = CohortId(20)

        assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS) }).isEqualTo("GLOBAL-403-01")
        assertThat(fixture.menus.all()).isEmpty()
    }

    @Test
    fun `활성 기수가 없으면 찾을 수 없음으로 응답한다`() {
        fixture.cohorts.active = null

        assertThat(codeOf { service.replaceMenus(organizer, DESIGN_CONTENTS) }).isEqualTo("COHORT-404-1")
        assertThat(codeOf { fixture.queryService.getManagementMenus(organizer) }).isEqualTo("COHORT-404-1")
    }

    // ---------- 관리 조회 ----------

    @Test
    fun `관리 조회는 현재 기수의 지금 세트만 준다`() {
        assertThat(fixture.queryService.getManagementMenus(organizer).menus).isEmpty()
        fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴")
        service.replaceMenus(organizer, DESIGN_CONTENTS)
        service.replaceMenus(organizer, DESIGN_CONTENTS.map { if (it == "커피 FREE") "커피 FREE!" else it })

        val response = fixture.queryService.getManagementMenus(organizer)

        assertThat(response.cohortId).isEqualTo(COHORT.value)
        assertThat(response.requiredCount).isEqualTo(9)
        assertThat(response.menus.map { it.content })
            .containsExactlyElementsOf(DESIGN_CONTENTS.map { if (it == "커피 FREE") "커피 FREE!" else it })
    }

    @Test
    fun `관리 조회도 현재 기수 운영 권한이 없으면 거절한다`() {
        fixture.stubRole(11, COHORT, RoleType.Deeper)
        fixture.stubRole(12, PREVIOUS_COHORT, RoleType.Organizer)

        assertThat(codeOf { fixture.queryService.getManagementMenus(MemberId(11)) }).isEqualTo("GLOBAL-403-01")
        assertThat(codeOf { fixture.queryService.getManagementMenus(MemberId(12)) }).isEqualTo("GLOBAL-403-01")
    }

    private fun codeOf(action: () -> Unit): String? {
        val thrown = catchThrowable { action() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
