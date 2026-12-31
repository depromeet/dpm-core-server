package core.application.coffeeChat.stats.application.service

import core.application.coffeeChat.stats.presentation.response.CoffeeChatStatsResponse
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.domain.coffeeChat.stats.port.outbound.CoffeeChatStatsPersistencePort
import core.domain.coffeeChat.stats.service.CoffeeChatResponseStatsRule
import core.domain.coffeeChat.stats.service.CoffeeChatReviewAggregationRule
import core.domain.coffeeChat.stats.vo.CoffeeChatReviewKeywordCount
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 명함에 붙이는 커피챗 지표 조회: 받은 신청의 응답 통계와 받은 후기의 키워드 집계.
 *
 * - 볼 수 있는 대상은 디퍼 명함 조회와 같다([BusinessCardQueryService.requireVisibleBusinessCard]).
 *   조회하는 회원이나 대상이 현재 기수 활동 회원이 아니면 MEMBER-404-04, 활성 기수가 없으면 COHORT-404-1,
 *   대상이 명함을 등록하지 않았거나 비공개로 두었으면 BUSINESS_CARD-404-01 이다.
 *   명함이 보이지 않는 회원의 지표는 이 조회로도 보이지 않는다. 본인 지표도 본인 ID 로 같은 조회를 쓰고 비공개여도 보인다.
 * - 값은 조회할 때마다 DB 에서 센다. 저장해 둔 카운터가 없다.
 * - 무엇을 세는지는 도메인 규칙이 정한다([CoffeeChatResponseStatsRule], [CoffeeChatReviewAggregationRule]).
 * - 응답에는 집계 값만 있다. 개별 후기·한 줄 후기 본문·작성자·개별 약속·노쇼 건수는 담지 않는다.
 * - 받은 후기의 집계는 서로 다른 작성자가 충분할 때만 공개한다([CoffeeChatReviewAggregationRule.isDisclosed]).
 *   모자라면 몇 명이 썼는지와 무관하게 같은 응답이고, 키워드는 읽지도 않는다.
 * - 한 줄 요약은 아직 만들지 않는다. 항상 null 이다.
 *
 * 한 요청은 접근 확인 → 받은 신청 집계 → 받은 후기 집계 → 키워드 집계를 차례로 읽는다. 이 조회들이 같은 스냅샷을 보도록
 * 읽기 전용 트랜잭션의 격리 수준을 REPEATABLE READ 로 명시한다. 그래야 후기 수와 키워드 건수가 서로 어긋나지 않는다.
 * 판정 시각도 요청마다 한 번만 읽어 모든 집계에 같은 값을 넘긴다. SQL 수는 공개 여부로만 달라지고 신청·후기의 양과 무관하다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class CoffeeChatStatsQueryService(
    private val businessCardQueryService: BusinessCardQueryService,
    private val coffeeChatStatsPersistencePort: CoffeeChatStatsPersistencePort,
    private val clock: Clock,
) {
    /** [viewerId] 가 보는 [memberId] 의 지표. */
    fun getStats(
        viewerId: MemberId,
        memberId: MemberId,
    ): CoffeeChatStatsResponse {
        businessCardQueryService.requireVisibleBusinessCard(viewerId, memberId)
        val now = clock.instant()
        val responseStats =
            CoffeeChatResponseStatsRule.summarize(
                coffeeChatStatsPersistencePort.tallyReceivedRequests(memberId, now),
            )
        val criteria = CoffeeChatReviewAggregationRule.criteriaAt(now)
        val reviews = coffeeChatStatsPersistencePort.tallyReceivedReviews(memberId, criteria)
        if (!CoffeeChatReviewAggregationRule.isDisclosed(reviews)) {
            return CoffeeChatStatsResponse.withoutReviews(responseStats)
        }
        val keywords =
            CoffeeChatReviewKeywordCount.listOf(
                reviewCount = reviews.reviewCount,
                counts = coffeeChatStatsPersistencePort.countReceivedReviewKeywords(memberId, criteria),
            )
        return CoffeeChatStatsResponse.of(responseStats, reviews, keywords)
    }
}
