package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestStateResponse
import core.application.common.exception.BusinessException
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestReminderPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatReminderPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * 직접 콕 찌르기. 신청한 회원이 응답 없는 신청의 응답자에게 응답을 한 번 재촉한다.
 *
 * 조건: 처음 신청한 회원일 것, 응답을 기다리는 신청이고 응답 기한 안일 것, 신청 후 48시간이 지났을 것,
 * 지금 회차에서 아직 찌르지 않았을 것. 응답할 회원의 알림함에 알림이 한 건 생기고 OS 푸시는 보내지 않는다.
 *
 * 처리 순서와 잠금은 수락·거절·철회([CoffeeChatRequestResponseService])와 같다: 잠금 없는 사전 조회로 당사자 확인 →
 * 두 회원 행을 ID 오름차순으로 잠금 → 요청한 회원이 아직 회원인지 확인 → 신청을 다시 읽어 판정 → 처리 기록과 알림을
 * 같은 트랜잭션에 남긴다. 그래서 같은 신청의 응답·철회·만료 전환·자동 리마인드와 한 줄로 실행된다.
 * - 동시에 두 번 찔러도 뒤 요청은 앞 요청의 기록을 보고 409-14 로 끝난다.
 * - 자동 응답 리마인드가 같은 순간에 실행돼도 순서가 정해진다. 찌르기가 먼저면 자동 리마인드는 찌른 기록을 보고 24시간 뒤로
 *   미뤄지고, 자동 리마인드가 먼저면 찌르기는 그대로 처리된다(자동 리마인드 뒤 찌르기까지의 간격 제한은 정해지지 않았다).
 * - READ_COMMITTED 로 실행한다. 사전 조회의 스냅샷에 묶이지 않고 잠금 뒤에 커밋된 값을 읽기 위해서다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatRequestNudgeService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatRequestReminderPersistencePort: CoffeeChatRequestReminderPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val coffeeChatRequestReminderNotifier: CoffeeChatRequestReminderNotifier,
    private val clock: Clock,
) {
    fun nudge(
        requesterId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequestStateResponse {
        val seen =
            coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(requesterId) }
                ?: throw notFound()
        val request = lockPartiesAndReload(seen, requesterId)
        if (requesterId != request.requesterId) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.NUDGE_NOT_REQUESTER)
        }
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        when (request.statusAt(now)) {
            CoffeeChatRequestStatus.PENDING -> Unit
            CoffeeChatRequestStatus.EXPIRED ->
                throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_EXPIRED)
            else -> throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.ALREADY_PROCESSED)
        }
        if (now.isBefore(CoffeeChatReminderPolicy.nudgeAvailableAt(request))) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.NUDGE_TOO_EARLY)
        }
        val recorded =
            coffeeChatRequestReminderPersistencePort.recordIfAbsent(
                id = request.requireId(),
                roundNo = request.currentRoundNo,
                kind = CoffeeChatReminderKind.NUDGE,
                now = now,
            )
        if (!recorded) throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.ALREADY_NUDGED)
        coffeeChatRequestReminderNotifier.notify(
            request = request,
            recipientIds = listOf(request.currentRound.responderId),
            message = CoffeeChatReminderMessage.NUDGED,
            occurredAt = now,
        )
        // 방금 찔렀으므로 신청 객체만으로 정한 행동(찌르기 없음)이 곧 지금 할 수 있는 행동이다.
        return CoffeeChatRequestStateResponse.of(request, requesterId, now)
    }

    /** [CoffeeChatRequestResponseService] 의 같은 이름 함수와 같은 절차다. 판정은 반드시 이 반환값으로 한다. */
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
