package core.application.support

import core.application.coffeeChat.home.application.service.CoffeeChatHomeQueryService
import core.application.coffeeChat.home.application.service.CoffeeChatHomeSnapshotReader
import core.application.coffeeChat.request.application.service.CoffeeChatMyRequestQueryService
import core.domain.coffeeChat.banner.port.inbound.CoffeeChatBannerQueryUseCase
import core.domain.coffeeChat.banner.port.inbound.model.VisibleCoffeeChatBanner
import core.domain.coffeeChat.banner.vo.CoffeeChatBannerId
import core.domain.coffeeChat.request.aggregate.CoffeeChatProposalRound
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.vo.MemberId
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 홈 요약을 Fake 포트 위에 조립한다. 홈 조회 서비스와 스냅샷 조회는 실제 구현이다.
 * 신청·회원·커피챗 설정·알림함은 [CoffeeChatRequestTestFixture] 의 Fake 를 그대로 쓰므로, 신청 생성·수락·거절·철회 서비스로
 * 만든 상태와 열어두기 설정을 같은 데이터에서 홈으로 읽을 수 있다. 내 커피챗 목록 서비스([lists])도 같은 데이터를 본다.
 * 배너는 고르는 규칙을 배너 테스트가 따로 검증하므로 여기서는 받은 인자를 남기고 정해 둔 목록을 돌려준다.
 * 실제 SQL 의 조건·스냅샷·조회 수는 MySQL 통합 테스트(CoffeeChatHomeMySqlIntegrationTest)에서 검증한다.
 *
 * @param clock 홈 조회 서비스가 읽는 시계. 주지 않으면 신청 Fixture 의 [MutableClock] 이다
 */
class CoffeeChatHomeTestFixture(
    clock: Clock? = null,
) {
    val requests = CoffeeChatRequestTestFixture()
    val mutableClock: MutableClock = requests.clock

    /** (회원 ID, 기수) → 팀 번호. 넣지 않은 회원은 그 기수에 배정된 팀이 없다. */
    val teamNumbers = mutableMapOf<Pair<Long, CohortId>, Int>()
    val myRequests =
        FakeCoffeeChatMyRequestPersistencePort(requests.requests, requests.members) { memberId, cohortId ->
            teamNumbers[memberId.value to cohortId]
        }
    val banners = FakeCoffeeChatBannerQuery()
    val lists =
        CoffeeChatMyRequestQueryService(
            coffeeChatMyRequestPersistencePort = myRequests,
            coffeeChatRequestPersistencePort = requests.requests,
            coffeeChatRequestActionResolver = requests.requestActionResolver,
            clock = mutableClock,
        )
    private val reader =
        CoffeeChatHomeSnapshotReader(
            coffeeChatMyRequestPersistencePort = myRequests,
            coffeeChatRequestPersistencePort = requests.requests,
            coffeeChatSettingQueryUseCase = requests.deepers.settingQueryService,
            inboxNotificationPersistencePort = requests.inbox,
            cohortQueryUseCase = FakeActiveCohortQueryUseCase(CoffeeChatRequestTestFixture.COHORT.value),
        )
    val service = CoffeeChatHomeQueryService(reader, banners, clock ?: mutableClock)

    /** 현재 기수 활동 회원. [teamNumber] 를 주면 현재 기수의 그 팀에 속한다. */
    fun deeper(
        memberId: Long,
        open: Boolean? = true,
        teamNumber: Int? = null,
        part: MemberPart? = MemberPart.SERVER,
    ): MemberId {
        if (teamNumber != null) teamNumbers[memberId to CoffeeChatRequestTestFixture.COHORT] = teamNumber
        return requests.deeper(memberId, open = open, part = part)
    }

    /** [startAt] 에 만나기로 확정된 약속. */
    fun confirmed(
        requesterId: Long,
        receiverId: Long,
        startAt: Instant,
    ): Long =
        requests
            .existingRequest(
                requesterId = requesterId,
                receiverId = receiverId,
                status = CoffeeChatRequestStatus.CONFIRMED,
                requestedAt = startAt.minus(Duration.ofDays(5)),
                statusChangedAt = startAt.minus(Duration.ofDays(4)),
                confirmedStartAt = startAt,
            ).requireId()
            .value

    /** 응답을 기다리는 신청. 응답자는 받은 회원이다. */
    fun pending(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant = CoffeeChatRequestTestFixture.NOW.minusSeconds(60),
        responseDueAt: Instant = requestedAt.plus(CoffeeChatRequest.RESPONSE_PERIOD),
    ): Long =
        requests
            .existingRequest(requesterId, receiverId, requestedAt = requestedAt, responseDueAt = responseDueAt)
            .requireId()
            .value

    /**
     * 받은 회원이 다른 일정을 되제안해 2회차가 된 대기 신청. 지금 응답자는 처음 신청한 회원([requesterId])이다.
     * 되제안 기능은 아직 없어 서비스로는 만들 수 없으므로 저장소에 직접 넣는다.
     */
    fun counterProposed(
        requesterId: Long,
        receiverId: Long,
        requestedAt: Instant = CoffeeChatRequestTestFixture.NOW.minusSeconds(60),
    ): Long {
        val responseDueAt = requestedAt.plus(CoffeeChatRequest.RESPONSE_PERIOD)
        val firstRound =
            CoffeeChatProposalRound(
                roundNo = CoffeeChatProposalRound.FIRST_ROUND_NO,
                proposerId = MemberId(requesterId),
                responderId = MemberId(receiverId),
                firstProposedAt = CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT,
                secondProposedAt = CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT,
                responseDueAt = responseDueAt,
            )
        val secondRound =
            firstRound.copy(
                roundNo = CoffeeChatProposalRound.FIRST_ROUND_NO + 1,
                proposerId = MemberId(receiverId),
                responderId = MemberId(requesterId),
            )
        return requests.requests
            .save(
                CoffeeChatRequest.restore(
                    // 저장하면서 새 ID 가 매겨진다.
                    id = CoffeeChatRequestId(Long.MAX_VALUE),
                    cohortId = CoffeeChatRequestTestFixture.COHORT,
                    requesterId = MemberId(requesterId),
                    requesterIsTestAccount = false,
                    receiverId = MemberId(receiverId),
                    status = CoffeeChatRequestStatus.PENDING,
                    statusChangedAt = requestedAt,
                    story = CoffeeChatRequestTestFixture.STORY,
                    place =
                        CoffeeChatPlace.restore(
                            name = CoffeeChatRequestTestFixture.PLACE_NAME,
                            address = CoffeeChatRequestTestFixture.PLACE_ADDRESS,
                            mapUrl = CoffeeChatRequestTestFixture.PLACE_MAP_URL,
                        ),
                    openChatUrl = CoffeeChatOpenChatUrl.restore(CoffeeChatRequestTestFixture.OPEN_CHAT_URL),
                    requestKey = null,
                    requestedAt = requestedAt,
                    currentRoundNo = secondRound.roundNo,
                    responseDueAt = responseDueAt,
                    firstRound = firstRound,
                    currentRound = secondRound,
                ),
            ).requireId()
            .value
    }

    /** [recipientId] 의 알림함에 읽지 않은 알림 한 건을 넣는다. */
    fun unreadNotification(
        recipientId: Long,
        occurredAt: Instant,
        dedupKey: String = "home-test:$recipientId:${occurredAt.toEpochMilli()}",
        type: TestInboxNotificationType = TestInboxNotificationType.COFFEE_CHAT_REQUEST_RECEIVED,
    ) {
        requests.inbox.insertIfAbsent(
            recipientIds = listOf(MemberId(recipientId)),
            draft = InboxNotificationFixtures.draft(type = type, occurredAt = occurredAt, dedupKey = dedupKey),
            createdAt = occurredAt,
        )
    }

    companion object {
        fun banner(id: Long): VisibleCoffeeChatBanner =
            VisibleCoffeeChatBanner(
                id = CoffeeChatBannerId(id),
                imageUrl = "https://storage.example.com/read/banner-$id?signature=secret",
                imageUrlExpiresAt = Instant.parse("2026-12-29T03:01:00Z"),
                text = "배너 $id",
                linkUrl = "https://example.com/events/$id",
            )
    }
}

/** 노출 배너 조회를 흉내 낸다. 불린 인자를 [calls] 에 남기고 [result] 를 돌려준다. */
class FakeCoffeeChatBannerQuery : CoffeeChatBannerQueryUseCase {
    /** (회원, 판정 시각). 판정 시각 없이 불리면 null 이다. */
    val calls = mutableListOf<Pair<MemberId, Instant?>>()
    var result: List<VisibleCoffeeChatBanner> = emptyList()

    @Synchronized
    override fun getVisibleBanners(memberId: MemberId): List<VisibleCoffeeChatBanner> {
        calls += memberId to null
        return result
    }

    @Synchronized
    override fun getVisibleBanners(
        memberId: MemberId,
        now: Instant,
    ): List<VisibleCoffeeChatBanner> {
        calls += memberId to now
        return result
    }
}
