package core.domain.coffeeChat.request.port.outbound

import core.domain.coffeeChat.request.enums.CoffeeChatReminderKind
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatMeetingReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderCandidate
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatReminderRecord
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import java.time.Instant

/**
 * 만료 전환과 안내·리마인드의 대상 조회, 처리 기록.
 *
 * 대상은 신청 행의 값(상태, 신청 시각, 응답 기한, 확정 일시)에서 그때그때 계산하고, 이미 처리한 것만 처리 기록
 * (신청, 회차, 종류)으로 남겨 뺀다. 미리 예약해 둔 행이 없으므로 서버가 멈췄다 켜져도 조건에 맞는 신청이 다시 대상으로 잡힌다.
 *
 * 후보 조회는 신청 ID 오름차순으로 [afterId] 다음부터 [limit] 건을 돌려준다. 한 번의 실행 안에서 처리에 실패한 신청을
 * 다시 읽지 않고 다음 신청으로 넘어가기 위해서다. 후보 조회는 잠그지 않으며 트랜잭션 밖에서 불러도 된다.
 * 쓰기는 두 당사자의 회원 행을 잠근 트랜잭션 안에서만 부른다.
 */
interface CoffeeChatRequestReminderPersistencePort {
    /** 저장된 상태가 대기이고 응답 기한이 [now] 이전인(같은 시각 포함) 신청. */
    fun findExpiryCandidates(
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate>

    /**
     * 기한이 남은 대기 신청 가운데 신청 시각이 [requestedUntil] 이전이고(같은 시각 포함) 지금 회차에 [kind] 기록이 없는 신청.
     * [nudgedAfter] 를 주면 지금 회차에 그 시각보다 뒤에 찌른 기록이 있는 신청은 뺀다.
     */
    fun findPendingCandidates(
        kind: CoffeeChatReminderKind,
        requestedUntil: Instant,
        nudgedAfter: Instant?,
        now: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatReminderCandidate>

    /** 확정된 신청 가운데 약속 시작 시각이 [startAfter] 보다 뒤이고 [startUntil] 이전인(같은 시각 포함) 신청. */
    fun findMeetingCandidates(
        startAfter: Instant,
        startUntil: Instant,
        afterId: CoffeeChatRequestId?,
        limit: Int,
    ): List<CoffeeChatMeetingReminderCandidate>

    /**
     * 응답 기한이 지난 대기 신청을 만료로 바꾼다. 상태 변경 시각은 응답 기한으로 남긴다.
     * 만료된 시점은 작업이 실행된 시각이 아니라 기한이기 때문이다. 재신청 제한도 응답 기한부터 센다.
     *
     * @return 실제로 바꿨으면 true. 이미 끝났거나 아직 기한 전이면 false
     */
    fun expire(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean

    /**
     * (신청, 회차, 종류) 처리 기록을 남긴다. 호출자가 두 회원 행을 잠근 상태여야 한다.
     *
     * @return 새로 남겼으면 true. 이미 있으면 아무것도 바꾸지 않고 false
     */
    fun recordIfAbsent(
        id: CoffeeChatRequestId,
        roundNo: Int,
        kind: CoffeeChatReminderKind,
        now: Instant,
    ): Boolean

    /** [requestIds] 의 처리 기록 전부(모든 회차, 모든 종류). */
    fun findRecords(requestIds: Collection<CoffeeChatRequestId>): List<CoffeeChatReminderRecord>
}
