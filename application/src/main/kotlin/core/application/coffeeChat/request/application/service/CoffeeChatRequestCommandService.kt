package core.application.coffeeChat.request.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.request.presentation.request.CoffeeChatRequestCreateRequest
import core.application.coffeeChat.request.presentation.response.CoffeeChatRequestCreateResponse
import core.application.cohort.application.exception.CohortNotFoundException
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.notification.CoffeeChatNotificationType
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestBlockReason
import core.domain.coffeeChat.request.exception.CoffeeChatRequestViolation
import core.domain.coffeeChat.request.exception.InvalidCoffeeChatRequestException
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.service.CoffeeChatProposedTimeRule
import core.domain.coffeeChat.request.vo.CoffeeChatOpenChatUrl
import core.domain.coffeeChat.request.vo.CoffeeChatPlace
import core.domain.coffeeChat.request.vo.CoffeeChatRequestContent
import core.domain.coffeeChat.request.vo.CoffeeChatRequestKey
import core.domain.coffeeChat.setting.port.inbound.CoffeeChatSettingQueryUseCase
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import core.domain.notification.inbox.aggregate.InboxNotificationDraft
import core.domain.notification.inbox.enums.InboxNotificationCategory
import core.domain.notification.inbox.port.inbound.InboxNotificationCommandUseCase
import core.domain.notification.inbox.vo.InboxNotificationTarget
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/**
 * 커피챗 신청 생성.
 *
 * 처리 순서
 * 1. 본문만으로 판단되는 입력 규칙을 확인한다(이야기, 두 일시의 형식·30분 단위·중복, 장소, 오픈채팅 링크, 요청 키).
 * 2. 신청자와 상대의 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE).
 * 3. 신청자 회원 행을 확인한 바로 다음에, 요청 키가 있으면 같은 신청자가 그 키로 만든 신청을 찾는다.
 *    내용이 같으면 그 신청을 그대로 돌려주고 끝낸다. 내용이 다르면 409. 이 판단은 상대가 지금 있는 회원인지보다 먼저 한다.
 *    같은 키로 다른 상대(없는 회원 포함)를 적어 보낸 요청은 "상대 없음"이 아니라 "키 재사용"으로 답해야 하기 때문이다.
 *    재전송은 처음 요청이 이미 통과한 검증을 다시 하지 않는다. 그 사이 일시가 지났거나 신청이 수락·거절됐더라도
 *    같은 신청을 돌려줘야 하기 때문이다.
 * 4. 새로 만드는 경우에만 상대 회원 행이 있는지 본다. 없으면 404.
 * 5. 잠금 뒤에 읽은 값으로 다시 판정한다: 두 일시가 현재보다 뒤인지, 활성 기수가 있는지, 신청 자격과 이력 제한
 *    ([CoffeeChatRequestEligibilityChecker]: 명함 화면과 같은 판정), 상대의 가능한 시간.
 *    이력 제한(대기 3건, 같은 상대 대기, 거절·만료 뒤 7일)은 기수로 나누지 않고 신청자가 보낸 신청 전체로 따진다.
 *    현재 기수는 신청 자격과 상대의 수신 설정을 볼 때, 그리고 신청에 기수를 남길 때만 쓴다.
 * 6. 신청과 1회차 제안을 저장하고, 같은 트랜잭션에서 두 사람의 알림함에 알림을 기록한다.
 *
 * 활성 기수
 * - 새 신청은 실제 활성 기수에서만 만든다. 활성 기수는 대체 없이 한 번만 읽고([CohortQueryUseCase.findActiveCohortId]),
 *   그 값을 자격 판정·상대의 가능한 시간 조회·신청에 남기는 기수에 그대로 쓴다. 활성 기수가 없으면 번호가 가장 큰
 *   이전 기수로 넘어가지 않고 COHORT-404-1 로 끝내며 아무것도 저장하지 않는다.
 * - 같은 요청 키의 재전송(3번)은 활성 기수를 읽기 전에 끝난다. 활성 기수가 없어졌거나 그 사이 명함·열림 조건이 달라졌어도
 *   처음 만든 신청을 그대로 돌려준다.
 *
 * 명함
 * - 신청자와 상대 모두 명함을 등록해야 한다. 판정은 [CoffeeChatRequestEligibilityChecker] 가 하고 명함 화면과 같은 사유다.
 *   신청자 명함 미등록은 COFFEE_CHAT_REQUEST-409-15, 상대 명함 미등록은 상대 자격 없음과 같은 COFFEE_CHAT_REQUEST-404-01 이다.
 *
 * 동시성
 * - READ_COMMITTED 로 실행한다. 기본 격리 수준에서는 잠그기 전 첫 조회에 스냅샷이 고정돼,
 *   잠금을 기다리는 동안 커밋된 닫힘·자격 상실·다른 대기 신청을 보지 못한다. 그래서 2번보다 먼저 DB 를 읽지 않는다.
 * - 같은 신청자의 동시 요청은 신청자 행 잠금으로 한 줄이 된다. 뒤 요청은 앞 요청이 커밋한 신청을 보고
 *   대기 한도·같은 상대 중복·요청 키 재전송을 판정한다. 같은 요청 키의 동시 재전송도 같은 이유로 한 건만 만든다.
 * - 두 회원을 항상 ID 오름차순으로 잠그므로 서로에게 동시에 신청해도 교착하지 않는다.
 * - 커피챗 설정 변경, 회원 영구 삭제, 가입 승인·역할·활동 상태 변경, 기수 전환도 해당 회원 행을 잠근다.
 *   그 변경과 이 신청의 순서가 정해져, 상대가 닫거나 자격을 잃은 뒤에 신청이 만들어지지 않는다.
 * - 기수 행(cohorts)은 잠그지 않는다. 기수 전환은 현재 기수 활동 회원의 회원 행을 모두 잠그는데,
 *   판정을 통과한 신청자와 상대는 반드시 그 대상이라 이 트랜잭션이 끝난 뒤에야 전환이 진행된다.
 * - 잠금 결과가 null 이면 영구 삭제된 회원이다. 신청 행을 넣으면 외래키 위반이 되므로 판정 전에 끝낸다.
 * - 교착이나 잠금 대기 시간 초과가 나면 다시 시도하지 않고 그대로 실패한다. 이 서비스는 여러 트랜잭션에 걸친
 *   재시도를 하지 않으며, 클라이언트가 같은 요청 키로 다시 보내면 한 건만 만들어진다.
 *
 * 응답을 받은 쪽(#859)이 신청 상태를 바꿀 때도 같은 순서(두 회원 행 오름차순 잠금 → 신청 행)를 지켜야 한다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatRequestCommandService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val coffeeChatRequestEligibilityChecker: CoffeeChatRequestEligibilityChecker,
    private val coffeeChatSettingQueryUseCase: CoffeeChatSettingQueryUseCase,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val inboxNotificationCommandUseCase: InboxNotificationCommandUseCase,
    private val clock: Clock,
) {
    fun create(
        requesterId: MemberId,
        request: CoffeeChatRequestCreateRequest,
    ): CoffeeChatRequestCreateResult {
        val content = toContent(request)
        val requestKey = request.requestKey?.let { translatingDomainErrors { CoffeeChatRequestKey.of(it) } }

        // 두 회원 행을 모두 잠근 뒤에 결과를 본다. 한쪽이 없다고 먼저 끝내면 잠금 순서가 요청마다 달라진다.
        val profiles =
            listOf(requesterId.value, content.receiverId.value)
                .distinct()
                .sorted()
                .associateWith { memberProfilePersistencePort.lockProfile(it) }
        val requester = profiles[requesterId.value]
        if (requester == null || requester.deletedAt != null || requester.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
        val receiverProfile = profiles[content.receiverId.value]
        val now = clock.instant()

        // 요청 키 판단이 상대 존재 확인보다 먼저다. 같은 키로 다른 상대를 적어 보내면 그 상대가 없는 회원이어도 409 다.
        if (requestKey != null) {
            val existing = coffeeChatRequestPersistencePort.findByRequesterIdAndRequestKey(requesterId, requestKey)
            if (existing != null) {
                if (!existing.wasSubmittedWith(content)) {
                    throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_KEY_REUSED)
                }
                // 내용이 같으면 상대도 같다. 신청이 남아 있는 동안에는 상대 회원 행이 지워질 수 없어(외래키) null 이 아니다.
                return CoffeeChatRequestCreateResult(
                    response =
                        CoffeeChatRequestCreateResponse.of(
                            existing,
                            receiverProfile ?: throw targetNotEligible(),
                            now,
                        ),
                    created = false,
                )
            }
        }
        val receiver = receiverProfile ?: throw targetNotEligible()

        if (content.proposedTimes.any { !it.isAfter(now) }) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.PROPOSED_TIME_NOT_FUTURE)
        }
        // 활성 기수는 대체 없이 한 번만 읽어 자격 판정·가능한 시간 조회·저장에 같은 값을 쓴다. 없으면 이전 기수로 넘어가지 않는다.
        val cohortId = cohortQueryUseCase.findActiveCohortId() ?: throw CohortNotFoundException()
        coffeeChatRequestEligibilityChecker
            .check(requesterId, content.receiverId, cohortId)
            .blockReason
            ?.let { throw CoffeeChatRequestException(it.toExceptionCode()) }
        // 상대 회원 행을 잠근 상태라 여기서 읽는 가능한 시간은 저장할 때까지 바뀌지 않는다.
        val availableTimes = coffeeChatSettingQueryUseCase.getSetting(content.receiverId, cohortId).availableTimes
        if (content.proposedTimes.any { !CoffeeChatProposedTimeRule.isWithinAvailableRange(it, availableTimes) }) {
            throw CoffeeChatRequestException(CoffeeChatRequestExceptionCode.OUT_OF_AVAILABLE_TIME)
        }

        val saved =
            coffeeChatRequestPersistencePort.save(
                CoffeeChatRequest.submit(
                    cohortId = cohortId,
                    requesterId = requesterId,
                    // 위에서 잠근 신청자 회원 행의 가입 이메일로 판정한 값이다. 재전송은 여기까지 오지 않아 처음 값이 남는다.
                    requesterIsTestAccount = requester.isTestAccount,
                    content = content,
                    requestKey = requestKey,
                    now = now,
                ),
            )
        recordNotifications(saved)
        return CoffeeChatRequestCreateResult(
            response = CoffeeChatRequestCreateResponse.of(saved, receiver, now),
            created = true,
        )
    }

    /**
     * 상대에게 "신청 도착", 신청자에게 "신청 완료" 알림을 알림함에 기록한다. 신청 저장이 롤백되면 함께 사라진다.
     *
     * - 제목·본문·부가 값에는 이야기 원문과 오픈채팅 링크를 넣지 않는다. 고정 문구와 상대 회원 ID 만 담는다.
     * - 중복 방지 키는 신청 ID 로 만든다. 같은 신청으로 다시 기록해도 수신자마다 한 건만 남는다.
     * - 두 수신자의 회원 행은 이미 이 트랜잭션이 배타 잠금으로 잡고 있다. 기록 순서는 수신자 ID 오름차순으로 고정한다.
     * - OS 푸시는 보내지 않는다(pushRequested = false). 푸시 채널 배정이 정해지면 #853 의 발송 처리와
     *   연결할 자리가 여기다. "신청 도착"의 pushRequested 를 켜는 것으로 시작한다.
     */
    private fun recordNotifications(request: CoffeeChatRequest) {
        val requestId = request.requireId().value
        val target = InboxNotificationTarget(type = CoffeeChatNotificationType.REQUEST_TARGET_TYPE, id = requestId)
        val dedupKey = "coffee-chat:request:$requestId:requested"
        val received =
            InboxNotificationDraft.of(
                type = CoffeeChatNotificationType.REQUEST_RECEIVED,
                category = InboxNotificationCategory.RECEIVED,
                target = target,
                title = RECEIVED_TITLE,
                body = RECEIVED_BODY,
                occurredAt = request.requestedAt,
                dedupKey = dedupKey,
                pushRequested = false,
                payload = mapOf(COUNTERPART_PAYLOAD_KEY to request.requesterId.toString()),
            )
        val sent =
            InboxNotificationDraft.of(
                type = CoffeeChatNotificationType.REQUEST_SENT,
                category = InboxNotificationCategory.SENT,
                target = target,
                title = SENT_TITLE,
                body = SENT_BODY,
                occurredAt = request.requestedAt,
                dedupKey = dedupKey,
                pushRequested = false,
                payload = mapOf(COUNTERPART_PAYLOAD_KEY to request.receiverId.toString()),
            )
        listOf(request.receiverId to received, request.requesterId to sent)
            .sortedBy { (recipientId, _) -> recipientId.value }
            .forEach { (recipientId, draft) -> inboxNotificationCommandUseCase.record(recipientId, draft) }
    }

    private fun toContent(request: CoffeeChatRequestCreateRequest): CoffeeChatRequestContent {
        val receiverMemberId = request.receiverMemberId ?: throw invalidInput()
        val story = request.story ?: throw invalidInput()
        val firstProposedAt = parseProposedAt(request.firstProposedAt ?: throw invalidInput())
        val secondProposedAt = parseProposedAt(request.secondProposedAt ?: throw invalidInput())
        val place = request.place ?: throw invalidInput()
        val placeName = place.name ?: throw invalidInput()
        val placeAddress = place.address ?: throw invalidInput()
        val placeMapUrl = place.naverMapUrl ?: throw invalidInput()
        val openChatUrl = request.openChatUrl ?: throw invalidInput()
        if (receiverMemberId <= 0) throw invalidInput()
        return translatingDomainErrors {
            CoffeeChatRequestContent.of(
                receiverId = MemberId(receiverMemberId),
                story = story,
                firstProposedAt = firstProposedAt,
                secondProposedAt = secondProposedAt,
                place = CoffeeChatPlace.of(name = placeName, address = placeAddress, mapUrl = placeMapUrl),
                openChatUrl = CoffeeChatOpenChatUrl.of(openChatUrl),
            )
        }
    }

    /**
     * UTC 오프셋이 붙은 ISO-8601 문자열만 받는다(예: 2027-01-04T19:00:00+09:00, 2027-01-04T10:00:00Z).
     * 오프셋이 없는 값은 어느 시간대인지 알 수 없어 거절한다. 오프셋이 있으므로 어떤 오프셋으로 보내도 같은 순간을 가리키고,
     * 요일과 30분 단위는 서버가 KST 로 바꿔 판단한다.
     */
    private fun parseProposedAt(text: String): Instant {
        if (text.length > MAX_PROPOSED_AT_TEXT_LENGTH) throw invalidProposedTimeFormat()
        val instant =
            try {
                OffsetDateTime.parse(text).toInstant()
            } catch (e: DateTimeException) {
                throw invalidProposedTimeFormat()
            }
        // DATETIME 컬럼에 담을 수 없는 먼 미래는 형식 오류로 본다. 과거 값은 뒤에서 "현재보다 뒤" 검사가 거른다.
        if (!instant.isBefore(MAX_PROPOSED_AT)) throw invalidProposedTimeFormat()
        return instant
    }

    private fun invalidInput(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)

    private fun targetNotEligible(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.TARGET_NOT_ELIGIBLE)

    private fun invalidProposedTimeFormat(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.INVALID_PROPOSED_TIME_FORMAT)

    private fun <T> translatingDomainErrors(block: () -> T): T =
        try {
            block()
        } catch (e: InvalidCoffeeChatRequestException) {
            throw CoffeeChatRequestException(e.violation.toExceptionCode())
        }

    private fun CoffeeChatRequestViolation.toExceptionCode(): CoffeeChatRequestExceptionCode =
        when (this) {
            CoffeeChatRequestViolation.STORY_BLANK,
            CoffeeChatRequestViolation.STORY_TOO_LONG,
            CoffeeChatRequestViolation.STORY_MALFORMED,
            -> CoffeeChatRequestExceptionCode.INVALID_STORY
            CoffeeChatRequestViolation.PROPOSED_TIME_NOT_HALF_HOUR_UNIT ->
                CoffeeChatRequestExceptionCode.PROPOSED_TIME_NOT_HALF_HOUR_UNIT
            CoffeeChatRequestViolation.PROPOSED_TIMES_DUPLICATED ->
                CoffeeChatRequestExceptionCode.DUPLICATED_PROPOSED_TIME
            CoffeeChatRequestViolation.PLACE_NAME_INVALID,
            CoffeeChatRequestViolation.PLACE_ADDRESS_INVALID,
            -> CoffeeChatRequestExceptionCode.INVALID_PLACE
            CoffeeChatRequestViolation.PLACE_MAP_URL_INVALID -> CoffeeChatRequestExceptionCode.INVALID_PLACE_MAP_URL
            CoffeeChatRequestViolation.OPEN_CHAT_URL_INVALID -> CoffeeChatRequestExceptionCode.INVALID_OPEN_CHAT_URL
            CoffeeChatRequestViolation.REQUEST_KEY_INVALID -> CoffeeChatRequestExceptionCode.INVALID_REQUEST_KEY
        }

    private fun CoffeeChatRequestBlockReason.toExceptionCode(): CoffeeChatRequestExceptionCode =
        when (this) {
            CoffeeChatRequestBlockReason.SELF -> CoffeeChatRequestExceptionCode.SELF_REQUEST
            CoffeeChatRequestBlockReason.REQUESTER_BUSINESS_CARD_NOT_REGISTERED ->
                CoffeeChatRequestExceptionCode.REQUESTER_BUSINESS_CARD_NOT_REGISTERED
            CoffeeChatRequestBlockReason.TARGET_NOT_ELIGIBLE -> CoffeeChatRequestExceptionCode.TARGET_NOT_ELIGIBLE
            CoffeeChatRequestBlockReason.TARGET_CLOSED -> CoffeeChatRequestExceptionCode.TARGET_CLOSED
            CoffeeChatRequestBlockReason.ALREADY_PENDING_TO_TARGET ->
                CoffeeChatRequestExceptionCode.ALREADY_PENDING_TO_TARGET
            CoffeeChatRequestBlockReason.REAPPLY_COOLDOWN -> CoffeeChatRequestExceptionCode.REAPPLY_COOLDOWN
            CoffeeChatRequestBlockReason.SENT_PENDING_LIMIT_REACHED ->
                CoffeeChatRequestExceptionCode.SENT_PENDING_LIMIT_REACHED
        }

    companion object {
        private const val RECEIVED_TITLE = "커피챗 신청이 도착했어요"
        private const val RECEIVED_BODY = "신청 내용을 확인하고 응답해 주세요."
        private const val SENT_TITLE = "커피챗 신청을 보냈어요"
        private const val SENT_BODY = "상대가 응답하면 알려드릴게요."

        /** 알림에서 상대 회원을 가리키는 부가 값의 이름. 값은 회원 ID 다. */
        private const val COUNTERPART_PAYLOAD_KEY = "counterpartMemberId"
        private const val MAX_PROPOSED_AT_TEXT_LENGTH = 40
        private val MAX_PROPOSED_AT: Instant = Instant.parse("9999-01-01T00:00:00Z")
    }
}

/**
 * 신청 생성 결과. [created] 가 false 면 같은 요청 키의 재전송이라 새로 만들지 않고 기존 신청을 돌려준 것이다.
 */
data class CoffeeChatRequestCreateResult(
    val response: CoffeeChatRequestCreateResponse,
    val created: Boolean,
)
