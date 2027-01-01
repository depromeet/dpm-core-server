package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.ORGANIZER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.PREVIOUS_COHORT
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.RECEIVER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.REQUESTER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.STRANGER
import core.application.common.exception.BusinessException
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuQueryServiceTest {
    private val fixture = CoffeeChatTalkMenuTestFixture()
    private val service = fixture.queryService
    private val requester = MemberId(REQUESTER)
    private val receiver = MemberId(RECEIVER)
    private val menus = fixture.seedMenus()

    @Test
    fun `확정된 약속의 두 당사자는 그 기수의 메뉴 9개를 자리 순서대로 본다`() {
        val requestId = fixture.appointment()

        listOf(requester, receiver).forEach { viewer ->
            val board = service.getBoard(viewer, requestId)

            assertThat(board.requestId).isEqualTo(requestId.value)
            assertThat(board.menus.map { it.menuId }).containsExactlyElementsOf(menus.map { it.id.value })
            assertThat(board.menus.map { it.displayOrder }).containsExactlyElementsOf(1..9)
            assertThat(board.menus.map { it.content }).containsExactlyElementsOf((1..9).map { "메뉴$it" })
            assertThat(board.menus).noneMatch { it.selected }
            assertThat(board.selectedCount).isZero()
            assertThat(board.totalCount).isEqualTo(9)
            assertThat(board.completed).isFalse()
        }
    }

    @Test
    fun `내가 고른 메뉴만 선택으로 내려가고 상대가 고른 메뉴는 보이지 않는다`() {
        val requestId = fixture.appointment()
        select(requestId, requester, 0, 3)
        select(requestId, receiver, 3, 4, 5)

        val mine = service.getBoard(requester, requestId)
        val theirs = service.getBoard(receiver, requestId)

        assertThat(mine.menus.filter { it.selected }.map { it.displayOrder }).containsExactly(1, 4)
        assertThat(mine.selectedCount).isEqualTo(2)
        assertThat(theirs.menus.filter { it.selected }.map { it.displayOrder }).containsExactly(4, 5, 6)
        assertThat(theirs.selectedCount).isEqualTo(3)
    }

    @Test
    fun `다시 들어와도 고른 상태가 그대로이고 9개를 모두 고르면 완료다`() {
        val requestId = fixture.appointment()
        select(requestId, requester, 0, 1, 2, 3, 4, 5, 6, 7)

        assertThat(service.getBoard(requester, requestId).completed).isFalse()
        assertThat(service.getBoard(requester, requestId).selectedCount).isEqualTo(8)

        select(requestId, requester, 8)

        repeat(2) {
            val board = service.getBoard(requester, requestId)
            assertThat(board.selectedCount).isEqualTo(9)
            assertThat(board.completed).isTrue()
        }
        // 한 사람이 다 골라도 상대의 완료 여부는 바뀌지 않는다.
        assertThat(service.getBoard(receiver, requestId).completed).isFalse()
    }

    @Test
    fun `같은 두 사람의 다른 약속에서 고른 메뉴는 섞이지 않는다`() {
        val first = fixture.appointment()
        val second = fixture.appointment(requesterId = RECEIVER, receiverId = REQUESTER)
        select(first, requester, 0, 1)

        assertThat(service.getBoard(requester, second).selectedCount).isZero()
        assertThat(service.getBoard(requester, first).selectedCount).isEqualTo(2)
    }

    // ---------- 기수 ----------

    @Test
    fun `메뉴는 조회 시점의 활성 기수가 아니라 약속이 만들어진 기수의 세트다`() {
        val previousMenus = fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴")
        val requestId = fixture.appointment(cohortId = PREVIOUS_COHORT)
        fixture.cohorts.active = CohortId(20)

        val board = service.getBoard(requester, requestId)

        assertThat(board.menus.map { it.menuId }).containsExactlyElementsOf(previousMenus.map { it.id.value })
        assertThat(board.menus.map { it.content }).allMatch { it.startsWith("지난 메뉴") }
    }

    @Test
    fun `세트를 등록하지 않은 기수의 약속은 빈 메뉴판이고 완료가 아니다`() {
        val requestId = fixture.appointment(cohortId = CohortId(17))

        val board = service.getBoard(requester, requestId)

        assertThat(board.menus).isEmpty()
        assertThat(board.totalCount).isZero()
        assertThat(board.selectedCount).isZero()
        assertThat(board.completed).isFalse()
    }

    // ---------- 세트 교체 뒤 ----------

    @Test
    fun `세트의 순서를 바꿔도 고른 메뉴가 그대로 따라간다`() {
        val organizer = fixture.organizer(ORGANIZER)
        val requestId = fixture.appointment()
        select(requestId, requester, 0, 1)

        fixture.commandService.replaceMenus(organizer, (9 downTo 1).map { "메뉴$it" })

        val board = service.getBoard(requester, requestId)
        assertThat(board.menus.filter { it.selected }.map { it.content }).containsExactly("메뉴2", "메뉴1")
        assertThat(board.menus.filter { it.selected }.map { it.displayOrder }).containsExactly(8, 9)
        assertThat(board.selectedCount).isEqualTo(2)
    }

    @Test
    fun `고른 메뉴의 문구가 바뀌면 그 자리는 고르지 않은 새 메뉴가 되고 기록은 남는다`() {
        val organizer = fixture.organizer(ORGANIZER)
        val requestId = fixture.appointment()
        select(requestId, requester, 0, 1, 2, 3, 4, 5, 6, 7, 8)
        assertThat(service.getBoard(requester, requestId).completed).isTrue()

        fixture.commandService.replaceMenus(organizer, (1..9).map { if (it == 1) "새 메뉴" else "메뉴$it" })

        val changed = service.getBoard(requester, requestId)
        assertThat(changed.menus.first().content).isEqualTo("새 메뉴")
        assertThat(changed.menus.first().selected).isFalse()
        assertThat(changed.selectedCount).isEqualTo(8)
        assertThat(changed.totalCount).isEqualTo(9)
        assertThat(changed.completed).isFalse()
        assertThat(fixture.selections.all()).hasSize(9)

        // 문구를 되돌리면 예전 메뉴와 그 선택 기록이 다시 올라온다.
        fixture.commandService.replaceMenus(organizer, (1..9).map { "메뉴$it" })

        val restored = service.getBoard(requester, requestId)
        assertThat(restored.menus.map { it.menuId }).containsExactlyElementsOf(menus.map { it.id.value })
        assertThat(restored.selectedCount).isEqualTo(9)
        assertThat(restored.completed).isTrue()
    }

    // ---------- 당사자·상태 ----------

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 같은 404 다`() {
        val requestId = fixture.appointment()
        fixture.requests.deeper(STRANGER)
        select(requestId, requester, 0)

        assertThat(codeOf { service.getBoard(MemberId(STRANGER), requestId) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(codeOf { service.getBoard(requester, CoffeeChatRequestId(999)) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    @Test
    fun `운영진도 당사자가 아니면 남의 메뉴판을 볼 수 없다`() {
        val organizer = fixture.organizer(ORGANIZER)
        val requestId = fixture.appointment()

        assertThat(codeOf { service.getBoard(organizer, requestId) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    @Test
    fun `확정되지 않은 신청은 당사자에게 409 다`() {
        CoffeeChatRequestStatus.entries.filter { it != CoffeeChatRequestStatus.CONFIRMED }.forEach { status ->
            val requestId = fixture.appointment(status = status)

            assertThat(codeOf { service.getBoard(requester, requestId) })
                .describedAs(status.name)
                .isEqualTo("COFFEE_CHAT_TALK_MENU-409-01")
            assertThat(codeOf { service.getBoard(receiver, requestId) })
                .describedAs(status.name)
                .isEqualTo("COFFEE_CHAT_TALK_MENU-409-01")
        }
    }

    @Test
    fun `확정되지 않은 신청도 당사자가 아니면 상태를 알려 주지 않는다`() {
        val requestId = fixture.appointment(status = CoffeeChatRequestStatus.PENDING)
        fixture.requests.deeper(STRANGER)

        assertThat(codeOf { service.getBoard(MemberId(STRANGER), requestId) }).isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    @Test
    fun `약속 시각이 지난 뒤에도 확정된 약속이면 볼 수 있다`() {
        val requestId = fixture.appointment()
        select(requestId, requester, 0)
        fixture.clock.now = fixture.clock.now.plusSeconds(60L * 60 * 24 * 60)

        assertThat(service.getBoard(requester, requestId).selectedCount).isEqualTo(1)
    }

    @Test
    fun `상대가 탈퇴해도 남은 참여자는 자기 메뉴판을 본다`() {
        val requestId = fixture.appointment()
        select(requestId, requester, 0)
        fixture.requests.memberRow(RECEIVER, status = MemberStatus.WITHDRAWN)

        assertThat(service.getBoard(requester, requestId).selectedCount).isEqualTo(1)
    }

    @Test
    fun `조회는 회원 행을 잠그지 않고 아무것도 쓰지 않는다`() {
        val requestId = fixture.appointment()
        val before = fixture.events.size

        service.getBoard(requester, requestId)

        assertThat(fixture.events.drop(before)).containsExactly("findById:$requestId")
    }

    /** 서비스를 거치지 않고 [memberId] 가 세트의 [indexes] 번째(0 부터) 메뉴를 고른 기록을 넣는다. */
    private fun select(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        vararg indexes: Int,
    ) {
        indexes.forEach { fixture.selections.select(requestId, memberId, menus[it].id, fixture.clock.instant()) }
    }

    private fun codeOf(action: () -> Unit): String? {
        val thrown = catchThrowable { action() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
