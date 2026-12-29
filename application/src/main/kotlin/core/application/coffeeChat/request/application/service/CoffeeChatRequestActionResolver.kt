package core.application.coffeeChat.request.application.service

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 당사자가 지금 할 수 있는 행동 목록. 신청의 상태로 정해지는 행동(수락·거절·철회)에 콕 찌르기를 더한다.
 *
 * 콕 찌르기는 지금 회차에서 이미 찔렀는지를 처리 기록에서 읽어야 정해진다. 여러 신청을 한 번의 조회로 읽는다.
 * 상세 응답과 알림함이 모두 이 목록을 쓴다. 신청 목록처럼 행동을 함께 내려주는 응답이 더 생기면 여기로 모은다.
 * 화면 표시용이며 실제 요청에서는 각 서비스가 다시 판정한다.
 */
@Component
class CoffeeChatRequestActionResolver(
    private val coffeeChatRequestReminderPersistencePort: CoffeeChatRequestReminderPersistencePort,
) {
    fun resolve(
        request: CoffeeChatRequest,
        memberId: MemberId,
        now: Instant,
    ): List<CoffeeChatRequestAction> = resolveAll(listOf(request), memberId, now).getValue(request.requireId())

    fun resolveAll(
        requests: Collection<CoffeeChatRequest>,
        memberId: MemberId,
        now: Instant,
    ): Map<CoffeeChatRequestId, List<CoffeeChatRequestAction>> {
        // 찌를 수 있는 조건(신청한 회원, 대기 중, 48시간 경과)을 채운 신청만 기록을 읽는다.
        val nudgeable =
            requests.filter { CoffeeChatReminderPolicy.canNudge(it, memberId, now, alreadyNudged = false) }
        val nudged =
            coffeeChatRequestReminderPersistencePort
                .findRecords(nudgeable.map { it.requireId() })
                .filter { it.kind == CoffeeChatReminderKind.NUDGE }
                .map { it.requestId to it.roundNo }
                .toSet()
        return requests.associate { request ->
            val id = request.requireId()
            id to
                CoffeeChatReminderPolicy.availableActions(
                    request = request,
                    memberId = memberId,
                    now = now,
                    alreadyNudged = (id to request.currentRoundNo) in nudged,
                )
        }
    }
}
