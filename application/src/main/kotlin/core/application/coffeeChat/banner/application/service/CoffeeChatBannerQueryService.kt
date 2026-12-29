package core.application.coffeeChat.banner.application.service

import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannerManagementListResponse
import core.application.coffeeChat.banner.presentation.response.CoffeeChatBannersResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.image.application.service.ImageQueryService
import core.domain.coffeeChat.banner.aggregate.CoffeeChatBanner
import core.domain.coffeeChat.banner.port.inbound.CoffeeChatBannerQueryUseCase
import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import core.domain.coffeeChat.banner.port.outbound.CoffeeChatBannerPersistencePort
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.inbound.MemberQueryUseCase
import core.domain.member.vo.MemberId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 배너 조회. 읽기 URL 발급은 저장소를 호출할 수 있어 DB 트랜잭션으로 묶지 않는다(조회는 어댑터의 읽기 트랜잭션).
 */
@Service
class CoffeeChatBannerQueryService(
    private val coffeeChatBannerPersistencePort: CoffeeChatBannerPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val memberQueryUseCase: MemberQueryUseCase,
    private val imageQueryService: ImageQueryService,
    private val clock: Clock,
) : CoffeeChatBannerQueryUseCase {
    private val logger = KotlinLogging.logger { }

    /**
     * 홈 노출 배너. 회원의 최신 소속 기수가 현재 활성 기수일 때만 그 기수의 배너를 준다(홈 다음 세션 조회와 같은 기준).
     *
     * 노출 기간 안의 배너를 표시 순서가 작은 것부터, 같으면 먼저 등록한(ID 가 작은) 것부터
     * 최대 [CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS] 개 고른다.
     *
     * 이동 링크는 저장할 때 https 만 받는다. API 를 거치지 않고 들어간 행까지 막도록 내려주기 전에 한 번 더 확인하고,
     * https 가 아닌 링크의 배너는 목록에서 뺀다.
     *
     * 배너 이미지는 회원이 직접 읽을 권한이 없는 운영진 소유 이미지라 여기서 읽기 URL 을 만들어 함께 준다.
     * 읽기 URL 을 만들지 못한 배너는 홈 전체가 실패하지 않도록 목록에서 뺀다.
     * 고른 뒤에 빼므로 그만큼 적게 내려갈 수 있다.
     */
    override fun getVisibleBanners(memberId: MemberId): List<VisibleCoffeeChatBanner> {
        val activeCohortId = cohortQueryUseCase.findActiveCohortId() ?: return emptyList()
        if (memberQueryUseCase.getMemberById(memberId).latestCohortId() != activeCohortId) return emptyList()

        return coffeeChatBannerPersistencePort
            .findVisible(activeCohortId, clock.instant(), CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS)
            .mapNotNull { banner -> toVisibleBanner(memberId, banner) }
    }

    fun getHomeBanners(memberId: MemberId): CoffeeChatBannersResponse =
        CoffeeChatBannersResponse.from(getVisibleBanners(memberId))

    /** 운영진 관리 목록. 현재 활성 기수의 배너를 노출 전·종료된 것까지 모두 준다. */
    fun getManagementBanners(): CoffeeChatBannerManagementListResponse {
        val activeCohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        return CoffeeChatBannerManagementListResponse.from(
            coffeeChatBannerPersistencePort.findAllByCohortId(activeCohortId),
        )
    }

    private fun toVisibleBanner(
        memberId: MemberId,
        banner: CoffeeChatBanner,
    ): VisibleCoffeeChatBanner? {
        val bannerId = requireNotNull(banner.id)
        if (!CoffeeChatBanner.isValidLinkUrl(banner.linkUrl)) {
            logger.warn { "배너 이동 링크가 https 주소가 아니어서 노출에서 제외합니다: bannerId=$bannerId" }
            return null
        }
        val image =
            try {
                imageQueryService.getImage(memberId, banner.imageId, canReadOthers = true)
            } catch (e: BusinessException) {
                logger.warn {
                    "배너 이미지 읽기 URL 을 만들지 못해 노출에서 제외합니다: bannerId=$bannerId code=${e.getCode().getCode()}"
                }
                return null
            }
        return VisibleCoffeeChatBanner(
            id = bannerId,
            imageUrl = image.url,
            imageUrlExpiresAt = image.expiresAt,
            text = banner.text,
            linkUrl = banner.linkUrl,
        )
    }
}
