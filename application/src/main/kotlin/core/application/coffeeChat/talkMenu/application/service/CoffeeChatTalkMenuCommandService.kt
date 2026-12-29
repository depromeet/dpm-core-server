package core.application.coffeeChat.talkMenu.application.service

import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuException
import core.application.coffeeChat.talkMenu.application.exception.CoffeeChatTalkMenuExceptionCode
import core.application.coffeeChat.talkMenu.presentation.response.CoffeeChatTalkMenuSetResponse
import core.application.member.application.service.MemberActivityService
import core.domain.coffeeChat.talkMenu.exception.InvalidCoffeeChatTalkMenuException
import core.domain.coffeeChat.talkMenu.port.outbound.CoffeeChatTalkMenuPersistencePort
import core.domain.coffeeChat.talkMenu.service.CoffeeChatTalkMenuReplacement
import core.domain.coffeeChat.talkMenu.vo.CoffeeChatTalkMenuSet
import core.domain.cohort.vo.CohortId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * 운영진의 토크 메뉴 세트 등록·교체. 세트의 기수는 요청으로 받지 않고 항상 현재 활성 기수로 정한다.
 * 운영진 권한은 현재 활성 기수 역할에만 유효하기 때문이다.
 *
 * 교체는 메뉴와 선택 기록을 지우지 않는다([CoffeeChatTalkMenuReplacement]).
 * - 새 세트의 문구와 같은 메뉴가 그 기수에 이미 있으면 그 메뉴를 다시 쓴다. 순서만 바꾸면 참여자의 선택이 그대로 따라간다.
 * - 문구를 고치거나 뺀 메뉴는 세트에서 내려가고, 행과 그 메뉴를 고른 기록은 남는다. 내려간 메뉴는 화면과 완료 수에서 빠진다.
 *   같은 문구를 다시 넣으면 그 메뉴가 예전 선택 기록과 함께 다시 올라온다.
 * 지금 세트와 문구·순서가 모두 같은 요청은 아무 행도 바꾸지 않는다.
 *
 * 기수 삭제·전환과 같은 기수 잠금을 먼저 잡고 저장이 끝날 때까지 유지한다. 잠그지 않으면 기수를 삭제하는 쪽의
 * 참조 검사와 등록이 엇갈려 삭제된 기수의 메뉴가 남거나, 활성 기수를 읽은 뒤 전환이 끼어들 수 있다.
 * 같은 기수의 세트를 동시에 바꾸는 두 요청도 이 잠금에서 한 줄이 된다.
 * 요청 권한은 잠금 전에 계산된 것이므로, 잠근 뒤 읽은 활성 기수로 관리 권한을 다시 확인한다.
 * 잠금을 기다리는 동안 커밋된 삭제·전환·교체를 그 뒤의 조회가 봐야 하므로 READ_COMMITTED 로 연다.
 *
 * 참여자의 선택·해제와는 잠금을 나누지 않는다. 교체와 같은 순간에 내려가는 메뉴를 고른 기록은 남지만
 * 내려간 메뉴라 세지 않을 뿐이고, 어긋나는 값은 생기지 않는다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatTalkMenuCommandService(
    private val coffeeChatTalkMenuPersistencePort: CoffeeChatTalkMenuPersistencePort,
    private val memberActivityService: MemberActivityService,
    private val managerVerifier: CoffeeChatTalkMenuManagerVerifier,
    private val clock: Clock,
) {
    /**
     * 현재 기수의 세트를 [contents] 로 바꾸고 바뀐 뒤의 세트를 돌려준다. [contents] 의 순서가 화면의 자리 순서다.
     */
    fun replaceMenus(
        memberId: MemberId,
        contents: List<String>,
    ): CoffeeChatTalkMenuSetResponse {
        val cohortId = lockManageableCohortId(memberId)
        val next =
            try {
                CoffeeChatTalkMenuSet.of(contents)
            } catch (e: InvalidCoffeeChatTalkMenuException) {
                throw CoffeeChatTalkMenuException(CoffeeChatTalkMenuExceptionCode.of(e.violation))
            }

        val existing = coffeeChatTalkMenuPersistencePort.findAllByCohortId(cohortId)
        if (!CoffeeChatTalkMenuReplacement.isUnchanged(existing, next)) {
            val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
            // 한 기수의 같은 자리에는 메뉴가 하나만 올라갈 수 있다. 먼저 모두 내린 뒤 새 자리에 올린다.
            coffeeChatTalkMenuPersistencePort.retireAll(cohortId, now)
            CoffeeChatTalkMenuReplacement.plan(existing, next).forEach { slot ->
                val reuse = slot.reuse
                if (reuse != null) {
                    coffeeChatTalkMenuPersistencePort.place(reuse, slot.displayOrder, now)
                } else {
                    coffeeChatTalkMenuPersistencePort.add(cohortId, slot.content, slot.displayOrder, now)
                }
            }
        }
        return CoffeeChatTalkMenuSetResponse.of(
            cohortId = cohortId,
            activeMenus = coffeeChatTalkMenuPersistencePort.findActiveByCohortId(cohortId),
        )
    }

    /**
     * 기수를 잠그고 현재 활성 기수를 읽은 뒤, 요청자가 그 기수에서 토크 메뉴를 관리할 수 있는지 확인한다.
     * 트랜잭션의 첫 조회가 되도록 다른 조회보다 먼저 호출한다. 활성 기수가 없으면 찾을 수 없음으로 응답한다.
     */
    private fun lockManageableCohortId(memberId: MemberId): CohortId {
        val cohortId = memberActivityService.lockCurrentCohort()
        managerVerifier.requireManager(memberId, cohortId)
        return cohortId
    }
}
