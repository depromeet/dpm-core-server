package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuException
import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuExceptionCode
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenuBoard
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuId
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * 약속의 참여자가 토크 메뉴 하나를 고르거나 고른 것을 푼다. 요청이 최종 상태(고름·풂)를 말하므로 같은 요청을
 * 여러 번 보내도 결과가 같다.
 *
 * 처리 순서(신청 응답 [core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService] 와 같다)
 * 1. 신청을 잠금 없이 한 번 읽어 요청한 회원이 당사자인지 본다. 없는 신청과 당사자가 아닌 회원은 같은 404 로 끝낸다.
 * 2. 두 당사자의 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE). 신청 생성·응답과 같은 순서다.
 *    잠근 행으로 요청한 회원이 아직 회원인지 본다. 탈퇴했거나 지워졌으면 MEMBER-404-04 로 끝낸다.
 * 3. 잠근 뒤에 신청을 다시 읽어 일정이 확정된 신청인지 본다. 확정이 아니면 COFFEE_CHAT_TALK_MENU-409-01 이다.
 * 4. 메뉴가 그 신청이 만들어진 기수의 지금 세트에 있는지 본다. 없는 메뉴, 다른 기수의 메뉴, 세트에서 내려간 메뉴는
 *    모두 COFFEE_CHAT_TALK_MENU-404-01 이다.
 * 5. 고르면 선택 기록을 남기고(이미 있으면 그대로), 풀면 지운다(없으면 그대로). 바뀐 뒤의 메뉴판을 돌려준다.
 *
 * 약속 시각이 지났는지, 오늘이 약속 날인지는 보지 않는다. 확정된 신청이면 언제든 고르고 풀 수 있다.
 *
 * 동시성
 * - READ_COMMITTED 로 실행한다. 기본 격리 수준에서는 첫 조회(1번)에 스냅샷이 고정돼, 잠금을 기다리는 동안 커밋된
 *   변경을 3번에서 보지 못한다.
 * - 같은 약속의 선택·해제는 두 회원 행 잠금으로 한 줄이 된다. 같은 메뉴를 동시에 고르고 풀어도 요청이 들어온 순서대로
 *   하나씩 적용되고, (약속, 참여자, 메뉴)의 기록은 유니크 키로 한 건을 넘지 않는다. 두 참여자의 기록은 서로 다른 행이다.
 * - 회원 영구 삭제는 회원 행을 먼저 잠그고 그 회원의 신청과 거기에 딸린 선택 기록을 지운다. 선택이 먼저면 삭제가
 *   기다렸다가 그 기록까지 지우고, 삭제가 먼저면 요청한 회원이 지워진 경우 2번에서 MEMBER-404-04, 상대가 지워진 경우
 *   3번에서 신청이 보이지 않아 404 다. 그래서 지워진 신청을 가리키는 선택 기록이 남지 않는다.
 * - 운영진의 세트 교체와는 잠금을 나누지 않는다. 4번을 지난 직후 그 메뉴가 세트에서 내려가면 기록은 남고 세지 않는다.
 * - 교착이나 잠금 대기 시간 초과가 나면 다시 시도하지 않고 그대로 실패한다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatTalkMenuSelectionService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatTalkMenuPersistencePort: CoffeeChatTalkMenuPersistencePort,
    private val coffeeChatTalkMenuSelectionPersistencePort: CoffeeChatTalkMenuSelectionPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val clock: Clock,
) {
    fun changeSelection(
        memberId: MemberId,
        requestId: CoffeeChatRequestId,
        menuId: CoffeeChatTalkMenuId,
        selected: Boolean,
    ): CoffeeChatTalkMenuBoardResponse {
        val request = lockPartiesAndReload(findAsParty(memberId, requestId), memberId)
        if (request.status != CoffeeChatRequestStatus.CONFIRMED) {
            throw CoffeeChatTalkMenuException(CoffeeChatTalkMenuExceptionCode.REQUEST_NOT_CONFIRMED)
        }
        coffeeChatTalkMenuPersistencePort.findById(menuId)?.takeIf { it.isSelectableIn(request.cohortId) }
            ?: throw CoffeeChatTalkMenuException(CoffeeChatTalkMenuExceptionCode.MENU_NOT_FOUND)

        if (selected) {
            coffeeChatTalkMenuSelectionPersistencePort.select(
                requestId = requestId,
                memberId = memberId,
                menuId = menuId,
                now = clock.instant().truncatedTo(ChronoUnit.MICROS),
            )
        } else {
            coffeeChatTalkMenuSelectionPersistencePort.deselect(requestId, memberId, menuId)
        }
        val board =
            CoffeeChatTalkMenuBoard(
                menus = coffeeChatTalkMenuPersistencePort.findActiveByCohortId(request.cohortId),
                selectedMenuIds = coffeeChatTalkMenuSelectionPersistencePort.findSelectedMenuIds(requestId, memberId),
            )
        return CoffeeChatTalkMenuBoardResponse.of(requestId, board)
    }

    /** 잠금 없이 읽는다. 없는 신청과 당사자가 아닌 회원은 구별하지 않는다. */
    private fun findAsParty(
        memberId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequest =
        coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(memberId) } ?: throw notFound()

    /**
     * 두 당사자의 회원 행을 ID 오름차순으로 잠근 뒤 신청을 다시 읽는다. 판정은 반드시 이 반환값으로 한다.
     * 요청한 회원([callerId])의 행이 없거나 삭제 시각이 있거나 탈퇴 상태이면 MEMBER-404-04 로 끝내고 아무것도 바꾸지 않는다.
     * 상대의 상태는 보지 않는다. 상대가 탈퇴해도 남은 참여자의 선택은 받는다.
     * 잠금을 기다리는 동안 상대가 영구 삭제됐으면 신청도 함께 지워져 보이지 않는다. 이때는 없는 신청으로 답한다.
     */
    private fun lockPartiesAndReload(
        seen: CoffeeChatRequest,
        callerId: MemberId,
    ): CoffeeChatRequest {
        val profiles =
            listOf(seen.requesterId.value, seen.receiverId.value)
                .sorted()
                .associateWith { memberProfilePersistencePort.lockProfile(it) }
        val caller = profiles[callerId.value]
        if (caller == null || caller.deletedAt != null || caller.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
        return coffeeChatRequestPersistencePort.findById(seen.requireId()) ?: throw notFound()
    }

    private fun notFound(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)
}
