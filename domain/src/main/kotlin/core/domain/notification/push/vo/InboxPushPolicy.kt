package core.domain.notification.push.vo

import java.time.Duration

/**
 * 푸시 발송의 기술적 기본값. 제품 정책(어떤 알림을 보낼지, 야간 이연 등)은 여기에 두지 않는다.
 *
 * Expo 수치는 공식 문서(https://docs.expo.dev/push-notifications/sending-notifications/, 2026-12-29 확인)를 따른다.
 */
object InboxPushPolicy {
    /**
     * 한 작업을 최대 몇 번 시도하는지. 첫 시도를 포함한다. 한 기기에 요청하는 횟수의 상한으로도 쓴다.
     * 연결 실패·429·5xx 는 문서가 지수 백오프 재시도를 권한다. 횟수는 문서에 없어 장애가 길어져도
     * 같은 알림을 계속 보내지 않도록 임의로 5회로 둔다.
     */
    const val MAX_ATTEMPTS = 5

    /** 첫 재시도 간격. 시도할 때마다 두 배로 늘린다(1분, 2분, 4분, 8분). 복구 주기(기본 1분)보다 짧게 두지 않는다. */
    val RETRY_BASE_DELAY: Duration = Duration.ofMinutes(1)

    /** 재시도 간격의 상한. */
    val RETRY_MAX_DELAY: Duration = Duration.ofMinutes(15)

    /**
     * 선점 유지 시간. 이 시간이 지나도록 끝나지 않은 작업은 다른 실행자가 이어받는다.
     * 외부 호출 한 번의 제한 시간(10초)을 충분히 넘기도록 잡았다. 요청 묶음이 여러 개면 묶음을 준비할 때마다
     * 그 시점부터 이 시간만큼 다시 잡는다. 그래서 묶음 하나를 보내고 기록하는 데 이 시간이 넘게 걸릴 때만 넘어간다.
     * 다른 실행자가 이미 이어받았으면 남은 묶음은 보내지 않는다.
     * 이어받을 때 응답을 기록하지 못한 묶음의 기기는 접수 불명으로 바꾸고 다시 보내지 않는다.
     */
    val CLAIM_LEASE: Duration = Duration.ofMinutes(2)

    /**
     * 한 요청에 담는 메시지 수. 문서의 요청당 한도가 100건이다.
     * 기기가 이보다 많으면 묶음마다 발송 조건을 다시 확인하고 그 묶음만 요청 중으로 남긴 뒤 보낸다.
     */
    const val SEND_BATCH_SIZE = 100

    /** 복구 주기 한 번에 처리하는 작업 수. 남은 작업은 다음 주기가 이어서 처리한다. */
    const val RECOVERY_BATCH_SIZE = 100

    /** 복구 주기 한 번이 쓰는 시간 상한. 스케줄러 스레드를 다른 예약 작업과 나눠 쓰므로 오래 붙잡지 않는다. */
    val RECOVERY_TIME_BUDGET: Duration = Duration.ofSeconds(30)

    /** 접수 후 첫 영수증 확인까지의 대기 시간. 문서가 발송 15분 뒤 확인을 권한다. */
    val RECEIPT_FIRST_CHECK_DELAY: Duration = Duration.ofMinutes(15)

    /** 영수증이 아직 없거나 조회에 실패했을 때 다시 확인하기까지의 간격. 문서에 없는 임의 값이다. */
    val RECEIPT_RETRY_INTERVAL: Duration = Duration.ofHours(1)

    /** 접수 후 이 시간이 지나도록 영수증이 없으면 확인을 그만둔다. 문서상 영수증은 24시간 뒤 지워진다. */
    val RECEIPT_RETENTION: Duration = Duration.ofHours(24)

    /**
     * 영수증 조회 한 번에 담는 티켓 수. 문서의 요청당 한도가 1000건이다.
     * 응답은 영수증마다 수십~수백 바이트라 1000건이면 수백 KB 가 될 수 있어, Expo 호출 쪽에서 응답 버퍼 한도를 이에 맞춰 둔다.
     */
    const val RECEIPT_BATCH_SIZE = 1000

    /**
     * 저장할 수 있는 티켓 ID 의 최대 길이. 기기별 행의 ticket_id 컬럼(VARCHAR(100)) 길이와 같다.
     * 컬럼 길이는 문자 수라서 UTF-16 단위가 아니라 코드 포인트로 센다.
     */
    const val MAX_TICKET_ID_LENGTH = 100

    /** 티켓 ID 를 기기별 행에 그대로 저장할 수 있는지. 넘치는 ID 는 잘라 쓰지 않고 접수 불명으로 남긴다. */
    fun isStorableTicketId(ticketId: String): Boolean =
        ticketId.codePointCount(0, ticketId.length) <= MAX_TICKET_ID_LENGTH

    /** [attemptCount] 번째 시도가 실패한 뒤 다음 시도까지 기다릴 시간. */
    fun retryDelayAfter(attemptCount: Int): Duration {
        require(attemptCount >= 1) { "attemptCount must be at least 1" }
        val multiplier = 1L shl (attemptCount - 1).coerceAtMost(MAX_BACKOFF_SHIFT)
        val delay = RETRY_BASE_DELAY.multipliedBy(multiplier)
        return if (delay > RETRY_MAX_DELAY) RETRY_MAX_DELAY else delay
    }

    private const val MAX_BACKOFF_SHIFT = 10
}
