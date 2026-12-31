package core.application.support

import core.application.coffeeChat.request.application.service.CoffeeChatRequestActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestCommandService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestHistoryQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestInboxActionResolver
import core.application.coffeeChat.request.application.service.CoffeeChatRequestNudgeService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestPushSendGuard
import core.application.coffeeChat.request.application.service.CoffeeChatRequestQueryService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestReminderNotifier
import core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleProcessor
import core.application.coffeeChat.request.application.service.CoffeeChatRequestScheduleService
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestCreateRequest
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestPlaceRequest
import core.application.notification.inbox.application.service.InboxNotificationCommandService
import core.domain.coffeeChat.request.aggregate.CoffeeChatProposalRound
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.port.outbound.query.CoffeeChatSentRequest
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRejection
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.coffeeChat.setting.vo.CoffeeChatAvailableTime
import core.domain.cohort.vo.CohortId
import core.domain.member.enums.MemberPart
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import java.time.Duration
import java.time.Instant

/**
 * 커피챗 신청 생성과 응답(상세 조회, 열람 기록, 수락·거절·철회, 알림함 행동 조회), 콕 찌르기와 주기 작업
 * (만료 전환, 무응답 안내, 리마인드), 푸시 발송 직전 재검사를 Fake 포트 위에 조립한다.
 * 신청 서비스·이력 판정·신청 가능 여부 판정·알림 기록은 실제 구현이다.
 * 명함 화면(디퍼 명함 상세)도 같은 이력 판정을 쓰도록 [deepers] 에 함께 연결해, 신청 뒤 화면의 신청 가능 여부가
 * 어떻게 바뀌는지 볼 수 있다.
 *
 * 기준 시각 [NOW] 는 2026-12-29(화) 12:00 KST 다. 기본 가능한 시간은 월요일 19:00 ~ 21:00 이므로
 * 다음 월요일(2027-01-04)의 19:00, 20:00 을 기본 후보 일시로 쓴다.
 * 실제 행 잠금·트랜잭션·유니크 제약·외래키는 MySQL 통합 테스트에서 검증한다.
 */
class CoffeeChatRequestTestFixture {
    val clock = MutableClock(NOW)

    /** 회원 행 잠금과 신청 저장소 호출을 순서대로 남긴다. */
    val events = mutableListOf<String>()
    val members = FakeMemberProfileLockPort(events)
    val requests = FakeCoffeeChatRequestPersistencePort(events)
    val inbox = FakeInboxNotificationPersistencePort()

    /** 알림 기록 호출을 그대로 남긴다. 알림함의 중복 무시에 기대지 않고 "한 번만 불렀는지"를 볼 때 쓴다. */
    val notificationCalls = mutableListOf<Pair<MemberId, InboxNotificationDraft>>()
    private val notifications =
        RecordingInboxNotificationCommandUseCase(InboxNotificationCommandService(inbox, clock), notificationCalls)

    /** OS 푸시와 함께 기록한 호출. 알림 자체는 [notificationCalls] 에도 남는다. */
    val pushCalls = mutableListOf<RecordedPush>()
    private val pushNotifications = RecordingInboxNotificationPushCommandUseCase(notifications, pushCalls)
    val reminders = FakeCoffeeChatRequestReminderPersistencePort(requests, events)
    private val reminderNotifier = CoffeeChatRequestReminderNotifier(notifications, pushNotifications)
    val requestActionResolver = CoffeeChatRequestActionResolver(reminders)

    /** 응답·철회 서비스가 쓰는 활성 기수 대역. 신청 생성·상세 조회와 자격 판정은 [CoffeeChatDeeperTestFixture.cohorts] 를 쓴다. */
    private val cohorts = FakeActiveCohortQueryUseCase(COHORT.value)
    val historyService = CoffeeChatRequestHistoryQueryService(requests, clock)
    val deepers = CoffeeChatDeeperTestFixture(activeCohort = COHORT.value, requestHistory = historyService)
    val commandService =
        CoffeeChatRequestCommandService(
            coffeeChatRequestPersistencePort = requests,
            memberProfilePersistencePort = members,
            coffeeChatRequestEligibilityChecker = deepers.eligibilityChecker,
            coffeeChatSettingQueryUseCase = deepers.settingQueryService,
            // 신청 생성과 자격 판정·설정 조회가 같은 활성 기수 대역을 본다([CoffeeChatDeeperTestFixture.cohortQueries] 에 조회가 남는다).
            cohortQueryUseCase = deepers.cohorts,
            inboxNotificationCommandUseCase = notifications,
            inboxNotificationPushCommandUseCase = pushNotifications,
            clock = clock,
        )
    val responseService =
        CoffeeChatRequestResponseService(
            coffeeChatRequestPersistencePort = requests,
            memberProfilePersistencePort = members,
            memberProfileCardPersistencePort = deepers.profiles,
            cohortQueryUseCase = cohorts,
            inboxNotificationCommandUseCase = notifications,
            inboxNotificationPushCommandUseCase = pushNotifications,
            clock = clock,
        )
    val queryService =
        CoffeeChatRequestQueryService(
            coffeeChatRequestPersistencePort = requests,
            memberProfilePersistencePort = members,
            memberProfileCardPersistencePort = deepers.profiles,
            businessCardPersistencePort = deepers.cards,
            businessCardQueryService = deepers.businessCardQueryService,
            // 명함 조회와 같은 활성 기수 대역을 본다. 다르면 명함을 볼 수 있는지의 판정이 서로 어긋난다.
            cohortQueryUseCase = deepers.cohorts,
            coffeeChatRequestActionResolver = requestActionResolver,
            clock = clock,
        )
    val actionResolver = CoffeeChatRequestInboxActionResolver(requests, requestActionResolver, clock)
    val nudgeService =
        CoffeeChatRequestNudgeService(
            coffeeChatRequestPersistencePort = requests,
            coffeeChatRequestReminderPersistencePort = reminders,
            memberProfilePersistencePort = members,
            coffeeChatRequestReminderNotifier = reminderNotifier,
            clock = clock,
        )
    val scheduleProcessor =
        CoffeeChatRequestScheduleProcessor(
            coffeeChatRequestPersistencePort = requests,
            coffeeChatRequestReminderPersistencePort = reminders,
            memberProfilePersistencePort = members,
            coffeeChatRequestReminderNotifier = reminderNotifier,
            clock = clock,
        )
    val scheduleService = CoffeeChatRequestScheduleService(reminders, scheduleProcessor, clock)
    val pushSendGuard = CoffeeChatRequestPushSendGuard(requests, clock)

    /**
     * 현재 기수 활동 회원을 만든다. 기본은 명함을 등록하고 커피챗을 열어 둔 상태(월요일 19:00 ~ 21:00)다.
     * [open] 이 null 이면 이번 기수에 설정을 저장한 적이 없다.
     */
    fun deeper(
        memberId: Long,
        open: Boolean? = true,
        availableTimes: List<CoffeeChatAvailableTime> = listOf(CoffeeChatDeeperTestFixture.MONDAY_EVENING),
        part: MemberPart? = MemberPart.SERVER,
        card: Boolean = true,
    ): MemberId {
        memberRow(memberId, part = part)
        return deepers.deeper(memberId, part = part, open = open, availableTimes = availableTimes, card = card)
    }

    /** 회원 행만 만든다. 현재 기수 활동 자격은 주지 않는다. */
    fun memberRow(
        memberId: Long,
        status: MemberStatus = MemberStatus.ACTIVE,
        deletedAt: Instant? = null,
        part: MemberPart? = MemberPart.SERVER,
        testAccount: Boolean = false,
    ): MemberId {
        members.profiles[memberId] =
            MemberProfile(
                memberId = memberId,
                name = "디퍼$memberId",
                part = part,
                status = status,
                deletedAt = deletedAt,
                completedAt = Instant.parse("2026-01-01T00:00:00Z"),
                isTestAccount = testAccount,
            )
        return MemberId(memberId)
    }

    /**
     * 서비스를 거치지 않고 이미 있는 신청을 넣는다. 만료처럼 만드는 API 가 없는 상태나 과거 시각의 이력을 만들 때 쓴다.
     * 후보 일시의 기본값은 다음 월요일 19:00, 20:00 KST 다. 확정 상태로 넣으면 첫 후보가 확정 일시가 된다.
     */
    fun existingRequest(
        requesterId: Long,
        receiverId: Long,
        status: CoffeeChatRequestStatus = CoffeeChatRequestStatus.PENDING,
        requestedAt: Instant = NOW.minusSeconds(60),
        statusChangedAt: Instant = requestedAt,
        responseDueAt: Instant = requestedAt.plus(CoffeeChatRequest.RESPONSE_PERIOD),
        cohortId: CohortId = COHORT,
        requestKey: String? = null,
        firstProposedAt: Instant = FIRST_PROPOSED_AT,
        secondProposedAt: Instant = SECOND_PROPOSED_AT,
        firstViewedAt: Instant? = null,
        confirmedStartAt: Instant? = firstProposedAt.takeIf { status == CoffeeChatRequestStatus.CONFIRMED },
    ): CoffeeChatRequest =
        requests.put(
            cohortId = cohortId,
            requesterId = MemberId(requesterId),
            receiverId = MemberId(receiverId),
            status = status,
            requestedAt = requestedAt,
            statusChangedAt = statusChangedAt,
            responseDueAt = responseDueAt,
            requestKey = requestKey,
            firstProposedAt = firstProposedAt,
            secondProposedAt = secondProposedAt,
            firstViewedAt = firstViewedAt,
            confirmedStartAt = confirmedStartAt,
        )

    companion object {
        val COHORT = CohortId(19L)
        val PREVIOUS_COHORT = CohortId(18L)

        /** 2026-12-29(화) 12:00 KST */
        val NOW: Instant = Instant.parse("2026-12-29T03:00:00Z")
        const val MONDAY_19 = "2027-01-04T19:00:00+09:00"
        const val MONDAY_20 = "2027-01-04T20:00:00+09:00"

        /** [MONDAY_19], [MONDAY_20] 과 같은 순간. */
        val FIRST_PROPOSED_AT: Instant = Instant.parse("2027-01-04T10:00:00Z")
        val SECOND_PROPOSED_AT: Instant = Instant.parse("2027-01-04T11:00:00Z")
        const val STORY = "서버 개발 커리어에 대해 이야기 나누고 싶어요."
        const val OPEN_CHAT_URL = "https://open.kakao.com/o/sAbCdEfg"
        const val PLACE_NAME = "커피빈 강남역점"
        const val PLACE_ADDRESS = "서울 강남구 강남대로 396"
        const val PLACE_MAP_URL = "https://map.naver.com/p/search/%EC%BB%A4%ED%94%BC%EB%B9%88"
        const val REQUEST_KEY = "3f2a7c1e-9b4d-4e8a-a1c2-5d6e7f8091ab"

        fun body(
            receiverMemberId: Long? = 2L,
            story: String? = STORY,
            firstProposedAt: String? = MONDAY_19,
            secondProposedAt: String? = MONDAY_20,
            placeName: String? = PLACE_NAME,
            placeAddress: String? = PLACE_ADDRESS,
            placeMapUrl: String? = PLACE_MAP_URL,
            openChatUrl: String? = OPEN_CHAT_URL,
            requestKey: String? = null,
        ): CoffeeChatRequestCreateRequest =
            CoffeeChatRequestCreateRequest(
                receiverMemberId = receiverMemberId,
                story = story,
                firstProposedAt = firstProposedAt,
                secondProposedAt = secondProposedAt,
                place =
                    CoffeeChatRequestPlaceRequest(
                        name = placeName,
                        address = placeAddress,
                        naverMapUrl = placeMapUrl,
                    ),
                openChatUrl = openChatUrl,
                requestKey = requestKey,
            )
    }
}

/** 알림 기록 호출을 [calls] 에 남기고 실제 기록 서비스로 넘긴다. */
class RecordingInboxNotificationCommandUseCase(
    private val delegate: InboxNotificationCommandUseCase,
    private val calls: MutableList<Pair<MemberId, InboxNotificationDraft>>,
) : InboxNotificationCommandUseCase {
    @Synchronized
    override fun record(
        recipientId: MemberId,
        notification: InboxNotificationDraft,
    ) {
        calls += recipientId to notification
        delegate.record(recipientId, notification)
    }

    @Synchronized
    override fun recordAll(
        recipientIds: Collection<MemberId>,
        notification: InboxNotificationDraft,
    ) {
        recipientIds.forEach { calls += it to notification }
        delegate.recordAll(recipientIds, notification)
    }
}

/**
 * 인메모리 커피챗 신청 저장소. 이력 조회의 대상 조건(보낸 신청, 기수 무관, 기한이 남은 대기 전부 + 그 상대의
 * 최근 거절·만료)과 상태 변경의 조건부 갱신(대기 중·기한 안·회차 일치)을 운영 쿼리와 같은 규칙으로 흉내 낸다.
 * [events] 에 호출을 남겨 회원 행 잠금보다 먼저 판정용 조회를 하지 않는지, [historyQueries] 에 이력 조회 인자와 결과를 남겨
 * 판정 시각이 하나인지 확인할 수 있게 한다. 거절 사유는 [rejections] 에만 남고 신청 객체로는 읽히지 않는다.
 */
class FakeCoffeeChatRequestPersistencePort(
    private val events: MutableList<String> = mutableListOf(),
) : CoffeeChatRequestPersistencePort {
    data class HistoryQuery(
        val now: Instant,
        val reapplyWait: Duration,
        val result: List<CoffeeChatSentRequest>,
    )

    data class ConflictQuery(
        val memberIds: Set<MemberId>,
        val from: Instant,
        val to: Instant,
    )

    val historyQueries = mutableListOf<HistoryQuery>()
    val conflictQueries = mutableListOf<ConflictQuery>()

    /** 여러 신청을 한꺼번에 읽은 호출의 ID 목록. 알림함 행동 조회가 한 번만 읽는지 볼 때 쓴다. */
    val bulkQueries = mutableListOf<List<Long>>()

    /** 저장된 거절 사유(신청 ID 기준). */
    val rejections = linkedMapOf<Long, CoffeeChatRejection>()

    /** true 로 두면 상태 변경이 조건에 맞아도 실패한 것처럼 답한다(잠금 밖의 변경이 먼저 끼어든 상황). */
    var rejectUpdates = false

    private var sequence = 0L
    private val rows = linkedMapOf<Long, CoffeeChatRequest>()

    @Synchronized
    override fun save(request: CoffeeChatRequest): CoffeeChatRequest {
        events += "save:${request.requesterId}->${request.receiverId}"
        val key = request.requestKey
        check(key == null || rows.values.none { it.requesterId == request.requesterId && it.requestKey == key }) {
            "같은 신청자의 같은 요청 키가 이미 있다(유니크 제약 위반)"
        }
        val saved = request.withId(CoffeeChatRequestId(++sequence))
        rows[sequence] = saved
        return saved
    }

    @Synchronized
    override fun findById(id: CoffeeChatRequestId): CoffeeChatRequest? {
        events += "findById:$id"
        return rows[id.value]
    }

    @Synchronized
    override fun findAllByIds(ids: Collection<CoffeeChatRequestId>): List<CoffeeChatRequest> {
        bulkQueries += ids.map { it.value }
        return ids.mapNotNull { rows[it.value] }.distinct()
    }

    @Synchronized
    override fun findConfirmedStartAts(
        memberIds: Collection<MemberId>,
        from: Instant,
        to: Instant,
    ): List<Instant> {
        events += "conflicts:${memberIds.map { it.value }.sorted().joinToString(",")}"
        conflictQueries += ConflictQuery(memberIds.toSet(), from, to)
        return rows.values
            .filter { it.status == CoffeeChatRequestStatus.CONFIRMED }
            .filter { it.requesterId in memberIds || it.receiverId in memberIds }
            .mapNotNull { it.confirmedStartAt }
            .filter { !it.isBefore(from) && !it.isAfter(to) }
    }

    @Synchronized
    override fun confirm(
        id: CoffeeChatRequestId,
        roundNo: Int,
        confirmedStartAt: Instant,
        now: Instant,
    ): Boolean {
        events += "confirm:$id"
        val current = pendingAt(id, now)?.takeIf { it.currentRoundNo == roundNo } ?: return false
        rows[id.value] =
            current.restored(
                status = CoffeeChatRequestStatus.CONFIRMED,
                statusChangedAt = now,
                confirmedStartAt = confirmedStartAt,
            )
        return true
    }

    @Synchronized
    override fun reject(
        id: CoffeeChatRequestId,
        roundNo: Int,
        rejection: CoffeeChatRejection,
        now: Instant,
    ): Boolean {
        events += "reject:$id"
        val current = pendingAt(id, now)?.takeIf { it.currentRoundNo == roundNo } ?: return false
        rows[id.value] = current.restored(status = CoffeeChatRequestStatus.REJECTED, statusChangedAt = now)
        rejections[id.value] = rejection
        return true
    }

    @Synchronized
    override fun withdraw(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean {
        events += "withdraw:$id"
        val current = pendingAt(id, now) ?: return false
        rows[id.value] = current.restored(status = CoffeeChatRequestStatus.WITHDRAWN, statusChangedAt = now)
        return true
    }

    @Synchronized
    override fun markFirstViewed(
        id: CoffeeChatRequestId,
        now: Instant,
    ): Boolean {
        events += "view:$id"
        val current = pendingAt(id, now)?.takeIf { it.firstViewedAt == null } ?: return false
        rows[id.value] = current.restored(firstViewedAt = now)
        return true
    }

    @Synchronized
    override fun findByRequesterIdAndRequestKey(
        requesterId: MemberId,
        requestKey: CoffeeChatRequestKey,
    ): CoffeeChatRequest? {
        events += "findByKey:$requesterId"
        return rows.values.firstOrNull { it.requesterId == requesterId && it.requestKey == requestKey }
    }

    @Synchronized
    override fun findSentHistory(
        requesterId: MemberId,
        targetId: MemberId,
        now: Instant,
        reapplyWait: Duration,
    ): List<CoffeeChatSentRequest> {
        events += "history:$requesterId->$targetId"
        val closedAfter = now.minus(reapplyWait)
        val result =
            rows.values
                .filter { it.requesterId == requesterId }
                .filter {
                    val pending = it.status == CoffeeChatRequestStatus.PENDING
                    val closedAt =
                        when (it.status) {
                            CoffeeChatRequestStatus.REJECTED -> it.statusChangedAt
                            CoffeeChatRequestStatus.PENDING, CoffeeChatRequestStatus.EXPIRED -> it.responseDueAt
                            CoffeeChatRequestStatus.CONFIRMED, CoffeeChatRequestStatus.WITHDRAWN -> null
                        }
                    (pending && it.responseDueAt.isAfter(now)) ||
                        (it.receiverId == targetId && closedAt != null && closedAt.isAfter(closedAfter))
                }
                .map {
                    CoffeeChatSentRequest(
                        receiverId = it.receiverId,
                        status = it.status,
                        statusChangedAt = it.statusChangedAt,
                        responseDueAt = it.responseDueAt,
                    )
                }
        historyQueries += HistoryQuery(now, reapplyWait, result)
        return result
    }

    @Synchronized
    fun all(): List<CoffeeChatRequest> = rows.values.toList()

    @Synchronized
    fun get(id: CoffeeChatRequestId): CoffeeChatRequest = requireNotNull(rows[id.value])

    /** 회원 영구 삭제로 신청이 지워진 상황을 만든다. */
    @Synchronized
    fun delete(id: CoffeeChatRequestId) {
        rows.remove(id.value)
    }

    @Synchronized
    fun put(
        cohortId: CohortId,
        requesterId: MemberId,
        receiverId: MemberId,
        status: CoffeeChatRequestStatus,
        requestedAt: Instant,
        statusChangedAt: Instant,
        responseDueAt: Instant,
        requestKey: String?,
        firstProposedAt: Instant = CoffeeChatRequestTestFixture.FIRST_PROPOSED_AT,
        secondProposedAt: Instant = CoffeeChatRequestTestFixture.SECOND_PROPOSED_AT,
        firstViewedAt: Instant? = null,
        confirmedStartAt: Instant? = null,
    ): CoffeeChatRequest {
        val id = ++sequence
        val round =
            CoffeeChatProposalRound(
                roundNo = CoffeeChatProposalRound.FIRST_ROUND_NO,
                proposerId = requesterId,
                responderId = receiverId,
                firstProposedAt = firstProposedAt,
                secondProposedAt = secondProposedAt,
                responseDueAt = responseDueAt,
            )
        val request =
            CoffeeChatRequest.restore(
                id = CoffeeChatRequestId(id),
                cohortId = cohortId,
                requesterId = requesterId,
                requesterIsTestAccount = false,
                receiverId = receiverId,
                status = status,
                statusChangedAt = statusChangedAt,
                story = CoffeeChatRequestTestFixture.STORY,
                place =
                    CoffeeChatPlace.restore(
                        name = CoffeeChatRequestTestFixture.PLACE_NAME,
                        address = CoffeeChatRequestTestFixture.PLACE_ADDRESS,
                        mapUrl = CoffeeChatRequestTestFixture.PLACE_MAP_URL,
                    ),
                openChatUrl = CoffeeChatOpenChatUrl.restore(CoffeeChatRequestTestFixture.OPEN_CHAT_URL),
                requestKey = requestKey?.let(CoffeeChatRequestKey::of),
                requestedAt = requestedAt,
                currentRoundNo = round.roundNo,
                responseDueAt = responseDueAt,
                firstRound = round,
                currentRound = round,
                firstViewedAt = firstViewedAt,
                confirmedStartAt = confirmedStartAt,
            )
        rows[id] = request
        return request
    }

    /**
     * 저장된 신청의 상태를 조건 없이 바꾼다. 만료 배치처럼 서비스로는 만들 수 없는 변경을 흉내 낼 때 쓴다.
     * 확정으로 바꾸면 첫 후보가 확정 일시가 된다(확정된 신청에는 확정 일시가 있어야 한다).
     */
    @Synchronized
    fun changeStatus(
        id: CoffeeChatRequestId,
        status: CoffeeChatRequestStatus,
        changedAt: Instant,
    ) {
        val current = requireNotNull(rows[id.value])
        rows[id.value] =
            current.restored(
                status = status,
                statusChangedAt = changedAt,
                confirmedStartAt =
                    (current.confirmedStartAt ?: current.currentRound.firstProposedAt)
                        .takeIf { status == CoffeeChatRequestStatus.CONFIRMED },
            )
    }

    /** 조건부 갱신의 공통 조건: 저장된 상태가 대기이고 응답 기한이 [now] 보다 뒤다. */
    private fun pendingAt(
        id: CoffeeChatRequestId,
        now: Instant,
    ): CoffeeChatRequest? =
        rows[id.value]?.takeIf {
            !rejectUpdates && it.status == CoffeeChatRequestStatus.PENDING && it.responseDueAt.isAfter(now)
        }

    private fun CoffeeChatRequest.restored(
        status: CoffeeChatRequestStatus = this.status,
        statusChangedAt: Instant = this.statusChangedAt,
        firstViewedAt: Instant? = this.firstViewedAt,
        confirmedStartAt: Instant? = this.confirmedStartAt,
    ): CoffeeChatRequest =
        CoffeeChatRequest.restore(
            id = requireId(),
            cohortId = cohortId,
            requesterId = requesterId,
            requesterIsTestAccount = requesterIsTestAccount,
            receiverId = receiverId,
            status = status,
            statusChangedAt = statusChangedAt,
            story = story,
            place = place,
            openChatUrl = openChatUrl,
            requestKey = requestKey,
            requestedAt = requestedAt,
            currentRoundNo = currentRoundNo,
            responseDueAt = responseDueAt,
            firstRound = firstRound,
            currentRound = currentRound,
            firstViewedAt = firstViewedAt,
            confirmedStartAt = confirmedStartAt,
        )
}
