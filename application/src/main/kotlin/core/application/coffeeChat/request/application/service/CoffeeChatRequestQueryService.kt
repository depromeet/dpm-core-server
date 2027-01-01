package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestDetailResponse
import core.application.memberProfile.application.service.BusinessCardQueryService
import core.application.memberProfile.presentation.response.BusinessCardResponse
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestDirection
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.service.CoffeeChatRequestHistoryPolicy
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.port.outbound.MemberProfileCardPersistencePort
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import core.domain.memberProfile.businessCard.port.outbound.BusinessCardPersistencePort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 커피챗 신청 상세 조회.
 *
 * - 신청한 회원과 받은 회원만 볼 수 있다. 그 밖의 회원에게는 없는 신청과 같은 COFFEE_CHAT_REQUEST-404-02 로 답해
 *   신청이 있는지조차 드러내지 않는다.
 * - 읽기만 한다. 받은 회원이 처음 열어 봤다는 기록은 [CoffeeChatRequestResponseService.recordFirstView] 가 따로 남긴다.
 *   목록에서 미리 불러오거나 화면을 다시 그릴 때의 조회가 상대에게 "열람" 알림을 만들지 않게 하기 위해서다.
 * - 상태·오픈채팅 링크 노출은 도메인([CoffeeChatRequest])의 판정을 그대로 쓴다. 가능한 행동은 알림함과 같은
 *   [CoffeeChatRequestActionResolver] 로 정한다(상태로 정해지는 행동에 콕 찌르기를 더한 목록).
 *   응답 기한이 지난 대기 신청은 만료로 보이고, 링크는 확정된 상태에서만 나간다. 거절 사유는 읽지도 않는다.
 * - 상대의 이름·파트는 회원 행의 지금 값이다. 명함은 디퍼 명함 조회([BusinessCardQueryService.getBusinessCard])를
 *   그대로 쓰되, 그 조회가 거절하는 경우(활성 기수가 없음, 조회하는 회원이나 상대가 지금은 현재 기수 활동 회원이 아님,
 *   상대가 명함을 등록하지 않았거나 비공개로 둠)에는 명함 없이 내려준다.
 *   신청을 주고받은 뒤에 상대의 활동 상태가 바뀌어도 내 신청 내역은 볼 수 있어야 하기 때문이다.
 * - 신청 자체는 조회하는 회원이 현재 기수 활동 회원이 아니어도 당사자이면 볼 수 있다. 그때 상대의 명함은 빠진다.
 *
 * 읽기 전용 트랜잭션 하나에서 실행한다. 기본 격리 수준(REPEATABLE READ)에서는 첫 조회의 스냅샷을 계속 쓰므로
 * 명함이 있는지 본 결과와 그 뒤의 명함 조회가 같은 시점의 값이다.
 */
@Service
@Transactional(readOnly = true)
class CoffeeChatRequestQueryService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val memberProfileCardPersistencePort: MemberProfileCardPersistencePort,
    private val businessCardPersistencePort: BusinessCardPersistencePort,
    private val businessCardQueryService: BusinessCardQueryService,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val coffeeChatRequestActionResolver: CoffeeChatRequestActionResolver,
    private val clock: Clock,
) {
    fun getDetail(
        viewerId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequestDetailResponse {
        val request =
            coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(viewerId) }
                ?: throw notFound()
        val now = clock.instant()
        val counterpartId = request.counterpartOf(viewerId)
        // 신청이 남아 있는 동안에는 상대 회원 행이 지워질 수 없다(외래키). 그래도 없으면 없는 신청으로 답한다.
        val counterpart = memberProfilePersistencePort.findProfile(counterpartId.value) ?: throw notFound()
        return CoffeeChatRequestDetailResponse.of(
            request = request,
            viewerId = viewerId,
            counterpart = counterpart,
            counterpartBusinessCard = findBusinessCard(viewerId, counterpartId),
            reapplyAvailableAt = reapplyAvailableAt(request, viewerId, now),
            availableActions = coffeeChatRequestActionResolver.resolve(request, viewerId, now),
            now = now,
        )
    }

    /**
     * 디퍼 명함 조회와 같은 내용의 명함. 그 조회가 404 로 거절할 조건이면 부르지 않고 null 을 돌려준다.
     * 예외를 받아 넘기지 않는 것은, 같은 트랜잭션에 참여한 조회가 예외를 던지면 트랜잭션이 롤백 전용으로 표시되기 때문이다.
     */
    private fun findBusinessCard(
        viewerId: MemberId,
        counterpartId: MemberId,
    ): BusinessCardResponse? {
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: return null
        memberProfileCardPersistencePort.findCurrentCohortProfile(viewerId, cohortId) ?: return null
        memberProfileCardPersistencePort.findCurrentCohortProfile(counterpartId, cohortId) ?: return null
        businessCardPersistencePort.findByMemberId(counterpartId)?.takeIf { it.isVisibleTo(viewerId) } ?: return null
        return businessCardQueryService.getBusinessCard(viewerId, counterpartId)
    }

    /**
     * 신청한 회원에게 알려 줄 재신청 가능 시각. 신청 이력 판정과 같은 정책([CoffeeChatRequestHistoryPolicy])으로 계산한다.
     * 거절·만료된 신청에서만 값이 있고, 받은 회원에게는 주지 않는다(재신청 제한은 보낸 방향에만 걸린다).
     */
    private fun reapplyAvailableAt(
        request: CoffeeChatRequest,
        viewerId: MemberId,
        now: Instant,
    ): Instant? {
        if (request.directionFor(viewerId) != CoffeeChatRequestDirection.SENT) return null
        return CoffeeChatRequestHistoryPolicy.reapplyAvailableAt(
            CoffeeChatSentRequest(
                receiverId = request.receiverId,
                status = request.status,
                statusChangedAt = request.statusChangedAt,
                responseDueAt = request.responseDueAt,
            ),
            now,
        )
    }

    private fun notFound(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)
}
