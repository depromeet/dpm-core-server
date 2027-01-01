package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.ORGANIZER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.PREVIOUS_COHORT
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.RECEIVER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.REQUESTER
import core.application.coffeeChat.talkMenu.CoffeeChatTalkMenuTestFixture.Companion.STRANGER
import core.application.coffeeChat.talkMenu.FakeCoffeeChatTalkMenuSelectionPersistencePort
import core.application.common.exception.BusinessException
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.enums.MemberStatus
import core.domain.member.vo.MemberId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test

class CoffeeChatTalkMenuSelectionServiceTest {
    private val fixture = CoffeeChatTalkMenuTestFixture()
    private val service = fixture.selectionService
    private val requester = MemberId(REQUESTER)
    private val receiver = MemberId(RECEIVER)
    private val menus = fixture.seedMenus()
    private val requestId = fixture.appointment()

    // ---------- 고르기·풀기 ----------

    @Test
    fun `메뉴를 고르면 기록이 한 건 생기고 바뀐 내 메뉴판을 돌려준다`() {
        val board = service.changeSelection(requester, requestId, menus[2].id, selected = true)

        assertThat(board.requestId).isEqualTo(requestId.value)
        assertThat(board.menus.map { it.menuId }).containsExactlyElementsOf(menus.map { it.id.value })
        assertThat(board.menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[2].id.value)
        assertThat(board.selectedCount).isEqualTo(1)
        assertThat(board.totalCount).isEqualTo(9)
        assertThat(board.completed).isFalse()
        assertThat(fixture.selections.all().keys.single())
            .isEqualTo(key(requestId, requester, menus[2].id))
        assertThat(fixture.selections.all().values.single()).isEqualTo(fixture.clock.instant())
    }

    @Test
    fun `같은 메뉴를 여러 번 골라도 기록은 한 건이고 처음 고른 시각이 남는다`() {
        val firstSelectedAt = fixture.clock.instant()
        val first = service.changeSelection(requester, requestId, menus[0].id, selected = true)
        fixture.clock.now = firstSelectedAt.plusSeconds(600)

        val again = (1..3).map { service.changeSelection(requester, requestId, menus[0].id, selected = true) }

        assertThat(again).allSatisfy { assertThat(it).isEqualTo(first) }
        assertThat(fixture.selections.all()).hasSize(1)
        assertThat(fixture.selections.all().values.single()).isEqualTo(firstSelectedAt)
    }

    @Test
    fun `고른 메뉴를 풀면 기록이 지워진다`() {
        service.changeSelection(requester, requestId, menus[0].id, selected = true)
        service.changeSelection(requester, requestId, menus[1].id, selected = true)

        val board = service.changeSelection(requester, requestId, menus[0].id, selected = false)

        assertThat(board.menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[1].id.value)
        assertThat(board.selectedCount).isEqualTo(1)
        assertThat(fixture.selections.all().keys).containsExactly(key(requestId, requester, menus[1].id))
    }

    @Test
    fun `고르지 않은 메뉴를 풀어도 성공하고 아무것도 바뀌지 않는다`() {
        service.changeSelection(requester, requestId, menus[1].id, selected = true)

        val boards = (1..2).map { service.changeSelection(requester, requestId, menus[0].id, selected = false) }

        assertThat(boards).allSatisfy { assertThat(it.selectedCount).isEqualTo(1) }
        assertThat(fixture.selections.all().keys).containsExactly(key(requestId, requester, menus[1].id))
    }

    @Test
    fun `풀었다가 다시 고를 수 있다`() {
        service.changeSelection(requester, requestId, menus[0].id, selected = true)
        service.changeSelection(requester, requestId, menus[0].id, selected = false)

        val board = service.changeSelection(requester, requestId, menus[0].id, selected = true)

        assertThat(board.selectedCount).isEqualTo(1)
        assertThat(fixture.selections.all()).hasSize(1)
    }

    @Test
    fun `9개를 모두 고르면 완료이고 하나를 풀면 완료가 아니다`() {
        val boards = menus.map { service.changeSelection(requester, requestId, it.id, selected = true) }

        assertThat(boards.map { it.selectedCount }).containsExactlyElementsOf(1..9)
        assertThat(boards.map { it.completed }).containsExactlyElementsOf(List(8) { false } + true)
        assertThat(service.changeSelection(requester, requestId, menus[4].id, selected = false).completed).isFalse()
    }

    // ---------- 참여자별 ----------

    @Test
    fun `선택은 참여자마다 따로이고 응답에 상대의 선택이 섞이지 않는다`() {
        service.changeSelection(requester, requestId, menus[0].id, selected = true)
        service.changeSelection(requester, requestId, menus[1].id, selected = true)

        val receiverBoard = service.changeSelection(receiver, requestId, menus[1].id, selected = true)

        assertThat(receiverBoard.menus.filter { it.selected }.map { it.menuId }).containsExactly(menus[1].id.value)
        assertThat(receiverBoard.selectedCount).isEqualTo(1)
        assertThat(fixture.selections.all().keys)
            .containsExactlyInAnyOrder(
                key(requestId, requester, menus[0].id),
                key(requestId, requester, menus[1].id),
                key(requestId, receiver, menus[1].id),
            )
    }

    @Test
    fun `내가 풀어도 상대가 고른 같은 메뉴는 남는다`() {
        service.changeSelection(requester, requestId, menus[0].id, selected = true)
        service.changeSelection(receiver, requestId, menus[0].id, selected = true)

        service.changeSelection(requester, requestId, menus[0].id, selected = false)

        assertThat(fixture.selections.all().keys).containsExactly(key(requestId, receiver, menus[0].id))
        assertThat(fixture.queryService.getBoard(receiver, requestId).selectedCount).isEqualTo(1)
    }

    @Test
    fun `같은 두 사람의 다른 약속에는 기록되지 않는다`() {
        val other = fixture.appointment(requesterId = RECEIVER, receiverId = REQUESTER)

        service.changeSelection(requester, requestId, menus[0].id, selected = true)

        assertThat(fixture.queryService.getBoard(requester, other).selectedCount).isZero()
        // 다른 약속에서 풀어도 이 약속의 기록은 남는다.
        service.changeSelection(requester, other, menus[0].id, selected = false)
        assertThat(fixture.queryService.getBoard(requester, requestId).selectedCount).isEqualTo(1)
    }

    // ---------- 당사자 ----------

    @Test
    fun `당사자가 아닌 회원과 없는 신청은 같은 404 이고 회원 행을 잠그지 않는다`() {
        fixture.requests.deeper(STRANGER)
        val before = fixture.events.size

        assertThat(codeOf { service.changeSelection(MemberId(STRANGER), requestId, menus[0].id, true) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(codeOf { service.changeSelection(MemberId(STRANGER), requestId, menus[0].id, false) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(codeOf { service.changeSelection(requester, CoffeeChatRequestId(999), menus[0].id, true) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")

        assertThat(fixture.events.drop(before)).allSatisfy { assertThat(it).startsWith("findById:") }
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `당사자가 아닌 회원은 남이 고른 기록을 풀 수 없다`() {
        fixture.requests.deeper(STRANGER)
        service.changeSelection(requester, requestId, menus[0].id, selected = true)

        codeOf { service.changeSelection(MemberId(STRANGER), requestId, menus[0].id, false) }

        assertThat(fixture.selections.all()).hasSize(1)
    }

    @Test
    fun `운영진도 당사자가 아니면 고를 수 없다`() {
        val organizer = fixture.organizer(ORGANIZER)

        assertThat(codeOf { service.changeSelection(organizer, requestId, menus[0].id, true) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    @Test
    fun `당사자 확인이 상태와 메뉴 확인보다 먼저다`() {
        fixture.requests.deeper(STRANGER)
        val pending = fixture.appointment(status = CoffeeChatRequestStatus.PENDING)

        assertThat(codeOf { service.changeSelection(MemberId(STRANGER), pending, CoffeeChatTalkMenuId(999), true) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
    }

    // ---------- 확정 상태 ----------

    @Test
    fun `확정되지 않은 신청에서는 고르거나 풀 수 없다`() {
        CoffeeChatRequestStatus.entries.filter { it != CoffeeChatRequestStatus.CONFIRMED }.forEach { status ->
            val notConfirmed = fixture.appointment(status = status)

            listOf(true, false).forEach { selected ->
                assertThat(codeOf { service.changeSelection(requester, notConfirmed, menus[0].id, selected) })
                    .describedAs("%s selected=%s", status, selected)
                    .isEqualTo("COFFEE_CHAT_TALK_MENU-409-01")
            }
        }
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `상태 확인이 메뉴 확인보다 먼저다`() {
        val pending = fixture.appointment(status = CoffeeChatRequestStatus.PENDING)

        assertThat(codeOf { service.changeSelection(requester, pending, CoffeeChatTalkMenuId(999), true) })
            .isEqualTo("COFFEE_CHAT_TALK_MENU-409-01")
    }

    @Test
    fun `약속 시각이 지난 뒤에도 확정된 약속이면 고르고 풀 수 있다`() {
        fixture.clock.now = fixture.clock.now.plusSeconds(60L * 60 * 24 * 60)

        assertThat(service.changeSelection(requester, requestId, menus[0].id, true).selectedCount).isEqualTo(1)
        assertThat(service.changeSelection(requester, requestId, menus[0].id, false).selectedCount).isZero()
    }

    // ---------- 메뉴 ----------

    @Test
    fun `없는 메뉴, 다른 기수의 메뉴, 세트에서 내려간 메뉴는 고를 수 없다`() {
        val otherCohortMenu = fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴").first()
        val organizer = fixture.organizer(ORGANIZER)
        fixture.commandService.replaceMenus(organizer, (1..9).map { if (it == 9) "새 메뉴" else "메뉴$it" })
        val retired = menus[8]

        listOf(CoffeeChatTalkMenuId(9_999), otherCohortMenu.id, retired.id).forEach { menuId ->
            listOf(true, false).forEach { selected ->
                assertThat(codeOf { service.changeSelection(requester, requestId, menuId, selected) })
                    .describedAs("메뉴 %s selected=%s", menuId, selected)
                    .isEqualTo("COFFEE_CHAT_TALK_MENU-404-01")
            }
        }
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `이전 기수에 만들어진 약속은 그 기수의 메뉴만 고를 수 있다`() {
        val previousMenus = fixture.seedMenus(PREVIOUS_COHORT, prefix = "지난 메뉴")
        val previous = fixture.appointment(cohortId = PREVIOUS_COHORT)

        assertThat(codeOf { service.changeSelection(requester, previous, menus[0].id, true) })
            .isEqualTo("COFFEE_CHAT_TALK_MENU-404-01")
        val board = service.changeSelection(requester, previous, previousMenus[0].id, true)

        assertThat(board.menus.map { it.menuId }).containsExactlyElementsOf(previousMenus.map { it.id.value })
        assertThat(board.selectedCount).isEqualTo(1)
    }

    // ---------- 잠금과 재확인 ----------

    @Test
    fun `두 당사자의 회원 행을 ID 오름차순으로 잠근 뒤 신청을 다시 읽고 메뉴 행을 잠그고 나서 기록을 바꾼다`() {
        val before = fixture.events.size

        service.changeSelection(receiver, requestId, menus[0].id, selected = true)

        assertThat(fixture.events.drop(before))
            .containsExactly(
                "findById:$requestId",
                "lock:$REQUESTER",
                "lock:$RECEIVER",
                "findById:$requestId",
                "lockMenu:${menus[0].id}",
                "select:$requestId:$receiver:${menus[0].id}",
            )
    }

    @Test
    fun `신청한 회원 ID 가 더 커도 작은 ID 부터 잠근다`() {
        val reversed = fixture.appointment(requesterId = 8, receiverId = 5)
        val before = fixture.events.size

        service.changeSelection(MemberId(8), reversed, menus[0].id, selected = false)

        assertThat(fixture.events.drop(before).filter { it.startsWith("lock:") }).containsExactly("lock:5", "lock:8")
        assertThat(fixture.events.takeLast(2))
            .containsExactly("lockMenu:${menus[0].id}", "deselect:$reversed:${MemberId(8)}:${menus[0].id}")
    }

    @Test
    fun `잠금을 기다리는 동안 지워진 신청에는 기록을 남기지 않는다`() {
        // 처음 읽을 때는 있던 신청이, 회원 행 잠금을 기다리는 동안 상대의 영구 삭제로 함께 지워진 경우다.
        // 잠근 뒤 다시 읽은 값으로 판정해야 지워진 신청에 기록을 남기지 않는다.
        fixture.requests.members.onLock = { memberId ->
            if (memberId == RECEIVER) fixture.requests.requests.delete(requestId)
        }

        assertThat(codeOf { service.changeSelection(requester, requestId, menus[0].id, true) })
            .isEqualTo("COFFEE_CHAT_REQUEST-404-02")
        assertThat(fixture.selections.all()).isEmpty()
    }

    @Test
    fun `요청한 회원이 탈퇴했거나 지워졌으면 아무것도 바꾸지 않는다`() {
        service.changeSelection(requester, requestId, menus[0].id, selected = true)

        val gone = "MEMBER-404-04"
        fixture.requests.memberRow(REQUESTER, status = MemberStatus.WITHDRAWN)
        assertThat(codeOf { service.changeSelection(requester, requestId, menus[1].id, true) }).isEqualTo(gone)
        assertThat(codeOf { service.changeSelection(requester, requestId, menus[0].id, false) }).isEqualTo(gone)

        fixture.requests.memberRow(REQUESTER, deletedAt = fixture.clock.instant())
        assertThat(codeOf { service.changeSelection(requester, requestId, menus[1].id, true) }).isEqualTo(gone)

        fixture.requests.members.profiles.remove(REQUESTER)
        assertThat(codeOf { service.changeSelection(requester, requestId, menus[1].id, true) }).isEqualTo(gone)

        assertThat(fixture.selections.all().keys).containsExactly(key(requestId, requester, menus[0].id))
    }

    @Test
    fun `상대가 탈퇴해도 남은 참여자는 고르고 풀 수 있다`() {
        fixture.requests.memberRow(RECEIVER, status = MemberStatus.WITHDRAWN)

        assertThat(service.changeSelection(requester, requestId, menus[0].id, true).selectedCount).isEqualTo(1)
        assertThat(service.changeSelection(requester, requestId, menus[0].id, false).selectedCount).isZero()
    }

    private fun key(
        requestId: CoffeeChatRequestId,
        memberId: MemberId,
        menuId: CoffeeChatTalkMenuId,
    ): FakeCoffeeChatTalkMenuSelectionPersistencePort.Key =
        FakeCoffeeChatTalkMenuSelectionPersistencePort.Key(
            requestId = requestId.value,
            memberId = memberId.value,
            menuId = menuId.value,
        )

    private fun codeOf(action: () -> Unit): String? {
        val thrown = catchThrowable { action() }
        assertThat(thrown).isInstanceOf(BusinessException::class.java)
        return (thrown as BusinessException).getCode().getCode()
    }
}
