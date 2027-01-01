package core.application.coffeeChat.deeper.presentation.response

import core.domain.coffeeChat.deeper.port.outbound.query.CoffeeChatDeeperPage
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "커피챗을 열어둔 디퍼 목록의 한 페이지")
data class CoffeeChatDeeperListResponse(
    @field:Schema(description = "조건(전체 또는 고른 파트)에 맞는 전체 인원 수. 페이지와 무관하다. 본인은 세지 않는다")
    val totalElements: Long,
    @field:Schema(description = "요청한 페이지 번호(1부터)")
    val page: Int,
    @field:Schema(description = "요청한 페이지 크기")
    val size: Int,
    @field:Schema(description = "다음 페이지가 있으면 true")
    val hasNext: Boolean,
    @field:Schema(description = "이 페이지의 디퍼. 대상이 없거나 범위를 벗어난 페이지면 빈 리스트")
    val deepers: List<CoffeeChatDeeperResponse>,
) {
    companion object {
        fun of(
            result: CoffeeChatDeeperPage,
            page: Int,
            size: Int,
        ): CoffeeChatDeeperListResponse =
            CoffeeChatDeeperListResponse(
                totalElements = result.totalCount,
                page = page,
                size = size,
                hasNext = page.toLong() * size < result.totalCount,
                deepers = result.deepers.map(CoffeeChatDeeperResponse::from),
            )
    }
}
