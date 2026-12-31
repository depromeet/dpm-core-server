package core.application.coffeeChat.review.application.service

import core.application.coffeeChat.request.application.exception.CoffeeChatRequestException
import core.application.coffeeChat.request.application.exception.CoffeeChatRequestExceptionCode
import core.application.coffeeChat.review.application.exception.CoffeeChatReviewException
import core.application.coffeeChat.review.application.exception.CoffeeChatReviewExceptionCode
import core.application.coffeeChat.review.presentation.request.CoffeeChatReviewWriteRequest
import core.application.coffeeChat.review.presentation.response.CoffeeChatReviewStatusResponse
import core.application.common.exception.BusinessException
import core.application.common.exception.GlobalExceptionCode
import core.application.member.application.exception.MemberExceptionCode
import core.domain.coffeeChat.request.aggregate.CoffeeChatRequest
import core.domain.coffeeChat.request.enums.CoffeeChatRequestStatus
import core.domain.coffeeChat.request.port.outbound.CoffeeChatRequestPersistencePort
import core.domain.coffeeChat.request.vo.CoffeeChatRequestId
import core.domain.coffeeChat.review.aggregate.CoffeeChatReview
import core.domain.coffeeChat.review.aggregate.CoffeeChatReviewBoard
import core.domain.coffeeChat.review.exception.InvalidCoffeeChatReviewException
import core.domain.coffeeChat.review.port.outbound.CoffeeChatReviewPersistencePort
import core.domain.coffeeChat.review.vo.CoffeeChatReviewContent
import core.domain.coffeeChat.review.vo.CoffeeChatReviewPeriod
import core.domain.member.enums.MemberStatus
import core.domain.member.port.outbound.MemberProfile
import core.domain.member.port.outbound.MemberProfilePersistencePort
import core.domain.member.vo.MemberId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * 확정된 약속의 참여자가 상대에 대한 후기를 쓰거나 노쇼를 접수한다. 약속과 작성자마다 한 번만 쓸 수 있고, 쓴 뒤에는
 * 고치거나 지울 수 없다.
 *
 * 처리 순서(신청 응답 [core.application.coffeeChat.request.application.service.CoffeeChatRequestResponseService] 와 같다)
 * 1. 본문만으로 판단되는 입력 규칙을 확인한다(종류, 키워드, 한 줄 후기).
 * 2. 신청을 잠금 없이 한 번 읽어 요청한 회원이 당사자인지 본다. 없는 신청과 당사자가 아닌 회원은 같은 404 로 끝낸다.
 * 3. 두 당사자의 회원 행(members)을 member_id 오름차순으로 잠근다(FOR UPDATE). 신청 생성·응답과 같은 순서다.
 *    잠근 행으로 요청한 회원이 아직 회원인지 본다. 탈퇴했거나 지워졌으면 MEMBER-404-04 로 끝낸다.
 * 4. 잠근 뒤에 신청을 다시 읽어 일정이 확정된 신청인지 본다. 확정이 아니면 COFFEE_CHAT_REVIEW-409-01 이다.
 * 5. 그 약속의 후기를 읽어 내가 이미 썼는지 본다. 썼으면 409-04 다(기한이 지난 뒤의 재전송도 409-04 로 답한다).
 * 6. 작성 기간([CoffeeChatReviewPeriod])을 본다. 기간 전이면 409-02, 기한이 지났으면 409-03 이다.
 *    알림이나 딥링크로 늦게 들어온 요청도 여기서 걸린다. 화면이 보여 준 상태를 믿지 않는다.
 * 7. 후기를 저장한다. 저장소가 유니크 키로 한 번 더 막고, 이미 있었다면 409-04 다. 저장 뒤의 내 작성 상태를 돌려준다.
 *
 * 만났는지는 따로 확인하지 않는다. 만남 완료 상태가 없으므로 확정 상태와 작성 기간만으로 판단한다.
 * 상대가 탈퇴했어도(회원 행이 남아 있으면) 남은 참여자의 후기는 받는다.
 * 노쇼 접수는 저장만 한다. 상대의 지표를 바꾸거나 제재하지 않고, 접수된 사실을 상대에게 알리지도 않는다.
 * 알림은 만들지 않는다. 후기를 썼다는 알림은 상대의 작성 여부를 드러내고, 만남 후기에만 보내면 노쇼 접수까지 짐작하게 한다.
 *
 * 동시성
 * - READ_COMMITTED 로 실행한다. 기본 격리 수준에서는 첫 조회(2번)에 스냅샷이 고정돼, 잠금을 기다리는 동안 커밋된
 *   변경(먼저 끝난 같은 작성자의 후기, 영구 삭제)을 4·5번에서 보지 못한다.
 * - 같은 약속의 후기 작성은 두 회원 행 잠금으로 한 줄이 된다. 같은 작성자의 요청이 동시에 오면 먼저 끝난 쪽만 저장하고
 *   뒤 요청은 5번에서 그 후기를 보고 409-04 로 끝난다. 두 참여자의 후기는 서로 다른 행이라 각자 한 건씩 남는다.
 * - 회원 영구 삭제는 회원 행을 먼저 잠그고 그 회원의 신청과 거기에 딸린 후기를 지운다. 작성이 먼저면 삭제가 기다렸다가
 *   그 후기까지 지우고, 삭제가 먼저면 요청한 회원이 지워진 경우 3번에서 MEMBER-404-04, 상대가 지워진 경우 4번에서
 *   신청이 보이지 않아 404 다. 그래서 지워진 신청을 가리키는 후기가 남지 않는다(외래키도 한 번 더 막는다).
 * - 교착이나 잠금 대기 시간 초과가 나면 다시 시도하지 않고 그대로 실패한다.
 */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class CoffeeChatReviewCommandService(
    private val coffeeChatRequestPersistencePort: CoffeeChatRequestPersistencePort,
    private val coffeeChatReviewPersistencePort: CoffeeChatReviewPersistencePort,
    private val memberProfilePersistencePort: MemberProfilePersistencePort,
    private val clock: Clock,
) {
    fun write(
        writerId: MemberId,
        requestId: CoffeeChatRequestId,
        body: CoffeeChatReviewWriteRequest,
    ): CoffeeChatReviewStatusResponse {
        val content = contentOf(body)

        val (request, writer) = lockPartiesAndReload(findAsParty(writerId, requestId), writerId)
        val confirmedStartAt =
            request.confirmedStartAt?.takeIf { request.status == CoffeeChatRequestStatus.CONFIRMED }
                ?: throw CoffeeChatReviewException(CoffeeChatReviewExceptionCode.REQUEST_NOT_CONFIRMED)
        val period = CoffeeChatReviewPeriod.of(confirmedStartAt)
        val existing = coffeeChatReviewPersistencePort.findAllByRequestId(requestId)
        if (existing.any { it.writerId == writerId }) throw alreadyWritten()

        // DB 정밀도(마이크로초)에 맞춘 현재 시각. 판정한 시각과 저장하는 작성 시각이 같다.
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        if (period.hasNotOpenedAt(now)) {
            throw CoffeeChatReviewException(CoffeeChatReviewExceptionCode.PERIOD_NOT_STARTED)
        }
        if (period.hasClosedAt(now)) throw CoffeeChatReviewException(CoffeeChatReviewExceptionCode.PERIOD_ENDED)

        val review =
            CoffeeChatReview.write(
                requestId = requestId,
                writerId = writerId,
                // 위에서 잠근 작성자 회원 행의 가입 이메일로 판정한 값이다.
                writerIsTestAccount = writer.isTestAccount,
                content = content,
                now = now,
            )
        val saved = coffeeChatReviewPersistencePort.save(review) ?: throw alreadyWritten()
        val board =
            CoffeeChatReviewBoard(
                viewerId = writerId,
                period = period,
                reviews = existing + saved,
            )
        return CoffeeChatReviewStatusResponse.of(requestId, board, now)
    }

    /** 요청 본문을 후기 내용으로 바꾼다. 종류가 없거나 키워드 배열에 null 이 있으면 입력 오류다. */
    private fun contentOf(body: CoffeeChatReviewWriteRequest): CoffeeChatReviewContent {
        val type = body.type ?: throw invalidInput()
        val keywords = body.keywords?.map { it ?: throw invalidInput() }
        return try {
            CoffeeChatReviewContent.of(type, keywords, body.comment)
        } catch (e: InvalidCoffeeChatReviewException) {
            throw CoffeeChatReviewException(CoffeeChatReviewExceptionCode.of(e.violation))
        }
    }

    /** 잠금 없이 읽는다. 없는 신청과 당사자가 아닌 회원은 구별하지 않는다. */
    private fun findAsParty(
        memberId: MemberId,
        requestId: CoffeeChatRequestId,
    ): CoffeeChatRequest =
        coffeeChatRequestPersistencePort.findById(requestId)?.takeIf { it.isParty(memberId) } ?: throw notFound()

    /**
     * 두 당사자의 회원 행을 ID 오름차순으로 잠근 뒤 신청을 다시 읽는다. 판정은 반드시 이 반환값으로 한다.
     * 다시 읽은 신청과 잠근 요청 회원의 행을 함께 돌려준다.
     * 요청한 회원([callerId])의 행이 없거나 삭제 시각이 있거나 탈퇴 상태이면 MEMBER-404-04 로 끝내고 아무것도 바꾸지 않는다.
     * 상대의 상태는 보지 않는다. 잠금을 기다리는 동안 상대가 영구 삭제됐으면 신청도 함께 지워져 보이지 않는다.
     * 이때는 없는 신청으로 답한다.
     */
    private fun lockPartiesAndReload(
        seen: CoffeeChatRequest,
        callerId: MemberId,
    ): Pair<CoffeeChatRequest, MemberProfile> {
        val profiles =
            listOf(seen.requesterId.value, seen.receiverId.value)
                .sorted()
                .associateWith { memberProfilePersistencePort.lockProfile(it) }
        val caller = profiles[callerId.value]
        if (caller == null || caller.deletedAt != null || caller.status == MemberStatus.WITHDRAWN) {
            throw BusinessException(MemberExceptionCode.MEMBER_PROFILE_NOT_FOUND)
        }
        val request = coffeeChatRequestPersistencePort.findById(seen.requireId()) ?: throw notFound()
        return request to caller
    }

    private fun invalidInput(): BusinessException = BusinessException(GlobalExceptionCode.INVALID_INPUT)

    private fun notFound(): CoffeeChatRequestException =
        CoffeeChatRequestException(CoffeeChatRequestExceptionCode.REQUEST_NOT_FOUND)

    private fun alreadyWritten(): CoffeeChatReviewException =
        CoffeeChatReviewException(CoffeeChatReviewExceptionCode.ALREADY_WRITTEN)
}
