package core.domain.coffeeChat.banner.port.inbound

import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import core.domain.member.vo.MemberId
import java.time.Instant

interface CoffeeChatBannerQueryUseCase {
    /**
     * 회원의 현재 기수에서 지금 노출 중인 배너를 표시 순서대로 최대 [MAX_VISIBLE_BANNERS] 개 반환한다.
     * 회원이 현재 활성 기수의 활동 회원이 아니거나 노출 중인 배너가 없으면 빈 목록이다.
     */
    fun getVisibleBanners(memberId: MemberId): List<VisibleCoffeeChatBanner>

    /**
     * [getVisibleBanners] 와 같은 규칙으로 고르되 노출 기간을 [now] 로 판정한다.
     * 커피챗 홈처럼 한 응답의 다른 값과 같은 판정 시각을 써야 하는 호출자가 쓴다.
     */
    fun getVisibleBanners(
        memberId: MemberId,
        now: Instant,
    ): List<VisibleCoffeeChatBanner>

    companion object {
        const val MAX_VISIBLE_BANNERS = 3
    }
}
