package core.domain.coffeeChat.stats.port.outbound.query

import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import java.time.Duration

/**
 * 한 회원이 받은 신청을 저장된 상태와 응답 기한 경과 여부로 묶어 센 한 줄.
 *
 * 저장소는 묶어서 세기만 한다. 어느 묶음을 응답으로 보고 어느 묶음을 분모에서 뺄지는
 * [core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule] 이 정한다.
 *
 * @property status 저장된 상태. 응답 기한이 지난 대기 신청도 만료 전환이 돌기 전에는 PENDING 으로 들어온다
 * @property responseDuePassed 판정 시각에 응답 기한이 지났는지. 기한이 판정 시각과 같으면 지난 것이다
 *   ([core.domain.coffeeChat.request.aggregate.CoffeeChatRequest.statusAt] 과 같은 경계)
 * @property count 이 묶음의 신청 수
 * @property timeToStatusChange 이 묶음의 신청마다 신청 시각부터 지금 상태가 된 시각까지 걸린 시간을 더한 값.
 *   수락·거절된 신청에서는 응답에 걸린 시간의 합이다
 */
data class CoffeeChatReceivedRequestTally(
    val status: CoffeeChatRequestStatus,
    val responseDuePassed: Boolean,
    val count: Long,
    val timeToStatusChange: Duration,
)
