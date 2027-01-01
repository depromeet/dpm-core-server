package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuException
import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuExceptionCode
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuBoardResponse
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.talkMenu.aggregate.CoffeeChatTalkMenuBoard
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuSelectionPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 토크 메뉴 조회. 읽기 전용 트랜잭션 하나에서 실행해 메뉴와 선택 기록을 같은 시점의 값으로 읽는다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatTalkMenuQueryService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatTalkMenuPersistencePort: CoffeeChatTalkMenuPersistencePort,
    private val coffeeChatTalkMenuSelectionPersistencePort: CoffeeChatTalkMenuSelectionPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val managerVerifier: CoffeeChatTalkMenuManagerVerifier,
) {
    /**
     * 약속 한 건의 토크 메뉴판을 조회한 회원 기준으로 돌려준다.
     *
     * - 신청한 회원과 받은 회원만 볼 수 있다. 그 밖의 회원에게는 없는 신청과 같은 COFFEE_CHAT_REQUEST-404-02 로 답해
     *   신청이 있는지조차 드러내지 않는다. 이 판정이 신청의 상태를 보는 것보다 먼저다.
     * - 일정이 확정된(CONFIRMED) 신청만 된다. 그 밖의 상태는 COFFEE_CHAT_TALK_MENU-409-01 이다.
     *   약속 시각이 지났는지, 오늘이 약속 날인지는 보지 않는다.
     * - 메뉴는 조회 시점의 활성 기수가 아니라 그 신청이 만들어진 기수의 세트다.
     * - 선택 상태·선택 수·완료 여부는 조회한 회원 본인의 것만 담는다. 상대가 고른 메뉴는 읽지도 않는다.
     * - 조회하는 회원이 지금 현재 기수 활동 회원인지는 따로 보지 않는다(요청 권한이 이미 걸러 준다).
     */
    fun getBoard(
        viewerId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatTalkMenuBoardResponse {
        val request =
            coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(viewerId) }
                ?: throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)
        if (request.status != CoffeeChatRequestStatus.CONFIRMED) {
            throw CoffeeChatTalkMenuException(CoffeeChatTalkMenuExceptionCode.REQUEST_NOT_CONFIRMED)
        }
        val board =
            CoffeeChatTalkMenuBoard(
                menus = coffeeChatTalkMenuPersistencePort.findActiveByCohortId(request.cohortId),
                selectedMenuIds = coffeeChatTalkMenuSelectionPersistencePort.findSelectedMenuIds(requestId, viewerId),
            )
        return CoffeeChatTalkMenuBoardResponse.of(requestId, board)
    }

    /**
     * 운영진 관리 화면용. 현재 활성 기수의 지금 세트를 준다. 세트에서 내려간 메뉴는 주지 않는다.
     * 요청 권한을 계산한 뒤 활성 기수가 바뀌었을 수 있어, 여기서 읽은 활성 기수로 관리 권한을 다시 확인한다.
     */
    fun getManagementMenus(memberId: MemberId): CoffeeChatTalkMenuSetResponse {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        managerVerifier.requireManager(memberId, cohortId)
        return CoffeeChatTalkMenuSetResponse.of(
            cohortId = cohortId,
            activeMenus = coffeeChatTalkMenuPersistencePort.findActiveByCohortId(cohortId),
        )
    }
}
