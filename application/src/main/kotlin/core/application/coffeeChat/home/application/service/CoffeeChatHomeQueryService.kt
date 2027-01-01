package core.application.coffeeChat.home.application.service

import core.application.coffeeChat.home.presentation.response.CoffeeChatHomeResponse
import core.domain.coffeeChat.banner.port.inbound.CoffeeChatBannerQueryUseCase
import core.domain.coffeeChat.home.service.CoffeeChatHomeCardRule
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 커피챗 홈 요약: 상단 카드 유형, 다가오는 확정 약속, 응답할 받은 신청, 열어두기, 미읽음 알림, 노출 중인 이벤트 배너.
 *
 * - 판정 시각은 요청마다 한 번만 읽어 모든 값에 쓴다(약속의 예정·지남, 응답 기한, D-day, 알림 보관 기간, 배너 노출 기간).
 * - 카드 유형은 도메인 규칙([CoffeeChatHomeCardRule])이 정한다. 여기서는 건수와 열어두기 값을 넘기기만 한다.
 * - 카드 판정에 쓰는 값은 [CoffeeChatHomeSnapshotReader] 가 REPEATABLE READ 읽기 전용 트랜잭션 하나에서 읽는다.
 * - 배너는 기존 배너 조회([CoffeeChatBannerQueryUseCase])의 규칙 그대로다(현재 기수 활동 회원, 노출 기간, 표시 순서, 최대 3개).
 *   배너의 이미지 읽기 URL 발급은 이미지 저장소를 호출할 수 있어, 배너 조회가 정한 대로 DB 트랜잭션 밖에서 한다.
 *   그래서 이 서비스에는 트랜잭션을 걸지 않는다. 배너는 판정 시각은 같지만 위 스냅샷과는 다른 조회에서 읽는다.
 *   카드 유형과 건수는 배너와 무관하므로 그 사이에 배너가 바뀌어도 카드 값끼리는 어긋나지 않는다.
 * - 조회하는 회원이 현재 기수 활동 회원인지는 따로 확인하지 않는다(내 커피챗 목록과 같다). 권한은 컨트롤러가 본다.
 */
@Service
class CoffeeChatHomeQueryService(
    private val coffeeChatHomeSnapshotReader: CoffeeChatHomeSnapshotReader,
    private val coffeeChatBannerQueryUseCase: CoffeeChatBannerQueryUseCase,
    private val clock: Clock,
) {
    fun getHome(memberId: MemberId): CoffeeChatHomeResponse {
        val now = clock.instant()
        val snapshot = coffeeChatHomeSnapshotReader.read(memberId, now)
        val banners = coffeeChatBannerQueryUseCase.getVisibleBanners(memberId, now)
        return CoffeeChatHomeResponse.of(
            cardType =
                CoffeeChatHomeCardRule.cardType(
                    upcomingAppointmentCount = snapshot.upcomingAppointmentCount,
                    respondableRequestCount = snapshot.respondableRequests.count,
                    isOpen = snapshot.isOpen,
                ),
            snapshot = snapshot,
            banners = banners,
            viewerId = memberId,
            now = now,
        )
    }
}
