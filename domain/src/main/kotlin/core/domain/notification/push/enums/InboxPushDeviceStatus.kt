package core.domain.notification.push.enums

/**
 * 발송 작업 하나가 기기(푸시 토큰) 하나에 보낸 결과.
 *
 * 공급자 접수([TICKETED])와 그 뒤의 영수증 결과([PROVIDER_ACCEPTED], [PROVIDER_REJECTED])를 구분한다.
 * 영수증이 정상이어도 FCM/APNs 가 받았다는 뜻일 뿐, 단말이 알림을 받았다는 보장은 아니다.
 * 다시 보내는 상태는 [RETRY_WAITING] 하나뿐이다. 그 밖의 상태에 들어간 기기에는 같은 작업으로 다시 보내지 않는다.
 */
enum class InboxPushDeviceStatus {
    /** 요청 직전에 남긴다. 응답을 기록하지 못하고 끝나면 이 상태로 남고, 다음 선점 때 [UNCERTAIN] 으로 바꾼다. */
    SENDING,

    /** 공급자가 받지 않았다(연결 실패, 429, 5xx, 속도 제한 티켓). 다음 시도에서 다시 보낸다. */
    RETRY_WAITING,

    /**
     * 요청은 나갔을 수 있는데 응답을 받지 못했거나, 받은 티켓을 쓸 수 없어(티켓 ID 가 없거나 한 응답에서 겹치거나
     * 저장 한도를 넘음, 알 수 없는 상태 값) 접수 여부를 확인하지 못한다. 자동으로 다시 보내지 않는다.
     */
    UNCERTAIN,

    /** 공급자가 접수했다(티켓 ok). 영수증 확인을 기다린다. */
    TICKETED,

    /** 영수증 ok. 공급자가 FCM/APNs 에 넘기는 데 성공했다. */
    PROVIDER_ACCEPTED,

    /** 영수증 error. 접수는 됐지만 FCM/APNs 전달에 실패했다. */
    PROVIDER_REJECTED,

    /** 영수증을 공급자의 보관 기간 안에 확인하지 못했다. */
    RECEIPT_MISSING,

    /** 등록되지 않은 기기. 그 회원의 해당 토큰만 지운다. */
    TOKEN_INVALID,

    /** 공급자가 요청이나 메시지를 거부했다. 다시 보내도 결과가 같다. */
    REJECTED,

    /** 작업의 시도 횟수나 이 기기의 요청 횟수를 다 썼다. */
    GAVE_UP,

    /** 유효 시간이 지나 보내지 않았다. */
    EXPIRED,

    /** 발송 전에 토큰이 지워졌거나 원본이 더는 유효하지 않았다. */
    CANCELLED,
}
