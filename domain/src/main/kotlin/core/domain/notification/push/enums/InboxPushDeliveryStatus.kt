package core.domain.notification.push.enums

/**
 * 알림 한 건의 OS 푸시 발송 작업 상태. 기기별 결과는 [InboxPushDeviceStatus] 로 따로 남긴다.
 */
enum class InboxPushDeliveryStatus {
    /** 발송 대기. 다음 시도 시각이 지나면 처리한다. 예약 발송과 재시도 대기도 이 상태다. */
    PENDING,

    /** 실행자 하나가 선점해 처리 중. 선점 만료 시각이 지나면 다른 실행자가 이어받는다. */
    PROCESSING,

    /** 전송 단계가 끝났다. 기기마다 접수됐는지 실패했는지는 기기별 행을 본다. */
    COMPLETED,

    /** 유효 시간이 지나 더 보내지 않고 끝냈다. 그 전에 접수된 기기가 있을 수 있다. */
    EXPIRED,

    /** 발송 직전 재검사에서 원본이 더는 이 알림을 보낼 상태가 아니어서 끝냈다. */
    CANCELLED,
}
