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
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.vo.MemberId
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * 배너 조회. 읽기 URL 발급은 저장소를 호출할 수 있어 DB 트랜잭션으로 묶지 않는다(조회는 어댑터의 읽기 트랜잭션).
 */
@Service
class CoffeeChatBannerQueryService(
    private val coffeeChatBannerPersistencePort: CoffeeChatBannerPersistencePort,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val imageQueryService: ImageQueryService,
    private val managerVerifier: CoffeeChatBannerManagerVerifier,
    private val clock: Clock,
) : CoffeeChatBannerQueryUseCase {
    private val logger = KotlinLogging.logger { }

    /**
     * 홈 노출 배너. 회원이 현재 활성 기수의 활동 회원일 때만 그 기수의 배너를 준다.
     * 자격은 디퍼 프로필 카드와 같은 기준이다. 소속 행이 남아 있어도 활동이 정지·종료됐거나 역할이 없으면 빈 목록이고,
     * 이미지 읽기 URL 도 만들지 않는다.
     * 다른 기수 소속이 더 있어도(기수 생성 순서와 활성화 순서가 달라도) 활성 기수의 활동 회원이면 받는다.
     *
     * 노출 기간 안의 배너를 표시 순서가 작은 것부터, 같으면 먼저 등록한(ID 가 작은) 것부터
     * 최대 [CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS] 개 고른다.
     *
     * 내려줄 수 없는 배너는 건너뛰고 같은 순서의 다음 배너로 채운다.
     * - 이동 링크는 저장할 때 https 만 받는다. API 를 거치지 않고 들어간 행까지 막도록 내려주기 전에 한 번 더 확인한다.
     * - 배너 이미지는 회원이 직접 읽을 권한이 없는 운영진 소유 이미지라 여기서 읽기 URL 을 만들어 함께 준다.
     *   읽기 URL 을 만들지 못한 배너는 홈 전체가 실패하지 않도록 뺀다.
     *
     * 후보는 같은 조회 시각으로 한 번에 [MAX_VISIBLE_BANNER_CANDIDATES] 개까지만 읽고, 내려줄 배너가 다 모이면 멈춘다.
     * 그 안에서 채우지 못하면 모인 만큼만 준다.
     */
    override fun getVisibleBanners(memberId: MemberId): List<VisibleCoffeeChatBanner> =
        visibleBanners(memberId) { clock.instant() }

    override fun getVisibleBanners(
        memberId: MemberId,
        now: Instant,
    ): List<VisibleCoffeeChatBanner> = visibleBanners(memberId) { now }

    /** [now] 는 활성 기수와 활동 자격을 확인한 뒤에 읽는다. 판정 시각을 받지 않는 조회의 시각 읽는 시점을 그대로 둔다. */
    private fun visibleBanners(
        memberId: MemberId,
        now: () -> Instant,
    ): List<VisibleCoffeeChatBanner> {
        val activeCohortId = cohortQueryUseCase.findActiveCohortId() ?: return emptyList()
        memberProfileCardPersistencePort.findCurrentCohortProfile(memberId, activeCohortId) ?: return emptyList()

        return coffeeChatBannerPersistencePort
            .findVisible(activeCohortId, CoffeeChatBanner.toStoredPrecision(now()), MAX_VISIBLE_BANNER_CANDIDATES)
            .asSequence()
            .mapNotNull { banner -> toVisibleBanner(memberId, banner) }
            .take(CoffeeChatBannerQueryUseCase.MAX_VISIBLE_BANNERS)
            .toList()
    }

    fun getHomeBanners(memberId: MemberId): CoffeeChatBannersResponse =
        CoffeeChatBannersResponse.from(getVisibleBanners(memberId))

    /**
     * 운영진 관리 목록. 현재 활성 기수의 배너를 노출 전·종료된 것까지 모두 준다.
     * 요청 권한을 계산한 뒤 활성 기수가 바뀌었을 수 있어, 여기서 읽은 활성 기수로 관리 권한을 다시 확인한다.
     */
    fun getManagementBanners(memberId: MemberId): CoffeeChatBannerManagementListResponse {
        val activeCohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        managerVerifier.requireManager(memberId, activeCohortId)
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

    companion object {
        /**
         * 홈 배너 한 번 조회에서 읽는 후보 수의 상한. 내려줄 수 없는 배너를 건너뛰며 채우되,
         * 이미지 읽기 URL 발급(저장소 호출)이 끝없이 늘지 않게 막는다. 기획에서 정한 값이 아니라 기술적 한도다.
         */
        const val MAX_VISIBLE_BANNER_CANDIDATES = 12
    }
}
