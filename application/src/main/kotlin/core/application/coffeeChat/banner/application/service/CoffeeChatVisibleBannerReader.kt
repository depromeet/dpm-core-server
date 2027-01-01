package core.application.coffeeChat.banner.application.service

import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 회원에게 노출할 배너 후보를 읽는다.
 *
 * 활성 기수, 회원의 활동 자격, 배너 후보를 REPEATABLE READ 읽기 전용 트랜잭션 하나에서 읽어 모두 같은 시점의 값이 되게 한다.
 * 따로 읽으면 자격을 확인한 뒤 회원의 활동이 정지되고 새 배너가 등록됐을 때, 이미 자격을 잃은 회원에게 그 배너가 나간다.
 *
 * 이미지 읽기 URL 발급은 저장소를 호출할 수 있어 이 트랜잭션에 넣지 않는다. 호출자가 후보를 받은 뒤 트랜잭션 밖에서 만든다.
 */
@Component
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class CoffeeChatVisibleBannerReader(
    private val coffeeChatBannerPersistencePort: CoffeeChatBannerPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
) {
    /**
     * [memberId] 가 현재 활성 기수의 활동 회원이면 그 기수의 노출 중인 배너를 표시 순서대로 최대 [limit] 개 읽는다.
     * 활성 기수가 없거나 활동 회원이 아니면 빈 목록이다.
     * 노출 기간을 판정할 시각 [now] 는 자격을 확인한 뒤에 읽는다.
     */
    fun readCandidates(
        memberId: MemberId,
        limit: Int,
        now: () -> Instant,
    ): List<CoffeeChatBanner> {
        val activeCohortId = cohortQueryUseCase.findActiveCohortId() ?: return emptyList()
        memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, activeCohortId) ?: return emptyList()
        return coffeeChatBannerPersistencePort.findVisible(
            cohortId = activeCohortId,
            now = CoffeeChatBanner.toStoredPrecision(now()),
            limit = limit,
        )
    }
}
