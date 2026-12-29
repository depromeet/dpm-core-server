package core.application.coffeeChat.request.presentation.response

import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestAction
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.member.vo.MemberId
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/**
 * 수락·거절·철회·콕 찌르기 뒤의 신청 상태. 화면을 바로 갱신하는 데 필요한 값만 담는다.
 * 이야기·장소·오픈채팅 링크는 상세 조회로 다시 읽는다. 거절 사유는 어디에도 담지 않는다.
 */
@Schema(description = "수락·거절·철회·콕 찌르기 결과. 이야기·장소·오픈채팅 링크는 상세 조회로 다시 읽는다")
data class CoffeeChatRequestStateResponse(
    @field:Schema(description = "신청 ID", example = "31")
    val requestId: Long,
    @field:Schema(description = "처리 뒤의 신청 상태")
    val status: CoffeeChatRequestStatus,
    @field:Schema(description = "지금 상태가 된 시각(UTC, ISO-8601)")
    val statusChangedAt: Instant,
    @field:Schema(description = "확정된 약속의 시작 시각(UTC, ISO-8601). 확정된 신청이 아니면 null", nullable = true)
    val confirmedStartAt: Instant?,
    @field:Schema(description = "요청한 회원이 지금 할 수 있는 행동. 처리된 신청에서는 빈 리스트다. 콕 찌른 뒤에는 NUDGE 가 빠진다")
    val availableActions: List<CoffeeChatRequestAction>,
) {
    companion object {
        fun of(
            request: CoffeeChatRequest,
            viewerId: MemberId,
            now: Instant,
        ): CoffeeChatRequestStateResponse =
            CoffeeChatRequestStateResponse(
                requestId = request.requireId().value,
                status = request.statusAt(now),
                statusChangedAt = request.statusChangedAt,
                confirmedStartAt = request.confirmedStartAt,
                availableActions = request.availableActionsFor(viewerId, now),
            )
    }
}
