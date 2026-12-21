package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.RollingPaperGiftPreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperGiftResponse
import core.application.rollingPaper.presentation.response.RollingPaperParticipantResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.rollingPaper.aggregate.RollingPaper
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.aggregate.RollingPaperMember
import core.domain.rollingPaper.enums.RollingPaperGiftPreviewStatus
import core.domain.rollingPaper.enums.RollingPaperGiftStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.event.RollingPaperWrittenEvent
import core.domain.rollingPaper.port.inbound.command.RollingPaperWriteCommand
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperMemberPersistencePort
import core.domain.rollingPaper.port.outbound.RollingPaperPersistencePort
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.service.RollingPaperRecipientName
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * "롤페와 함께 초대장 보내기"(#832) 보내는 쪽(#836).
 *
 * - [create](만들기)·[confirm](확정)·[claim](받기)은 실제로 저장·상태 전이한다(DRAFT → SENT → CLAIMED).
 * - [preview](미리보기)는 비로그인으로도 열리고 내용은 주지 않는다.
 * - 인증(401)은 컨트롤러의 `@CurrentRollingPaperPrincipal` 리졸버가 처리한다.
 * - 보낸 참여자 이름·도달 가능 판정은 받은·보낸 목록과 같은 [RollingPaperParticipantAssembler] 로 한다(판정 기준 일관).
 */
@Service
class RollingPaperGiftService(
    private val rollingPaperGiftPersistencePort: RollingPaperGiftPersistencePort,
    private val rollingPaperPersistencePort: RollingPaperPersistencePort,
    private val rollingPaperMemberPersistencePort: RollingPaperMemberPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val participantAssembler: RollingPaperParticipantAssembler,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val eventProperties: RollingPaperEventProperties,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * 만들기. 기간(400-03) → 내용(400-01/02) → 이름(400-07) 순으로 검증하고, 내 참여자를 확보한 뒤 DRAFT 로 저장한다.
     * 같은 (sender, requestKey) gift 가 이미 있으면 그 {giftId, token} 을 그대로 돌려준다(멱등, 201).
     * 동시 요청이 UNIQUE(sender_id, request_key) 로 겹치면 다시 조회해 돌려주고, 그래도 없으면(token 등 다른 UNIQUE 충돌) 409-02.
     *
     * 일부러 메서드 단위 트랜잭션을 두지 않는다. 바깥 트랜잭션 안에서 save 가 UNIQUE 위반으로 실패하면 그 트랜잭션이
     * rollback-only 로 오염돼, 위반을 잡고 재조회로 201 을 돌려줘도 커밋 시점에 UnexpectedRollbackException(500) 이 난다.
     * 각 저장·조회를 독립 트랜잭션(저장소 기본 트랜잭션)으로 두면 위반은 해당 save 만 롤백하고, 이어지는 재조회는
     * 새 스냅샷으로 먼저 커밋된 동시 요청의 행을 보게 된다. 참여자(getOrCreate)도 gift 와 물리 FK 가 없어 분리해도 안전하다.
     */
    fun create(
        principal: RollingPaperPrincipal,
        recipientName: String,
        content: String,
        stationery: RollingPaperStationery,
        visibility: RollingPaperVisibility,
        requestKey: String,
    ): RollingPaperGiftResponse {
        requireOpen()
        RollingPaperContentPolicy.validate(content)
        val normalizedName = normalizeRecipientName(recipientName)
        val sender = currentMemberResolver.getOrCreate(principal)
        val senderId = requireNotNull(sender.id).value

        rollingPaperGiftPersistencePort.findBySenderIdAndRequestKey(
            senderId,
            requestKey,
        )?.let { return it.toResponse() }

        val gift =
            RollingPaperGift.create(
                cohortId = cohortQueryUseCase.getActiveCohortId(),
                senderId = requireNotNull(sender.id),
                recipientName = normalizedName,
                stationery = stationery,
                visibility = visibility,
                content = content,
                token = InviteSlugGenerator.generate(),
                requestKey = requestKey,
                now = clock.instant(),
            )
        val saved =
            try {
                rollingPaperGiftPersistencePort.save(gift)
            } catch (_: DataIntegrityViolationException) {
                rollingPaperGiftPersistencePort.findBySenderIdAndRequestKey(senderId, requestKey)
                    ?: throw BusinessException(RollingPaperExceptionCode.PARTICIPANT_CONFLICT)
            }
        return saved.toResponse()
    }

    /**
     * 확정(공유 완료 확인). 보낸 본인만 호출할 수 있다. 토큰 형식 오류·없는 링크·남의 링크·참여자 없는 사용자는 모두 404-06.
     * DRAFT 면 SENT + sent_at=now, 이미 SENT·CLAIMED 면 변화 없이 204. 기간 검사는 하지 않는다.
     *
     * gift 를 비관적 쓰기 잠금으로 읽는다. 받기(DRAFT 를 건너뛰진 않지만 SENT→CLAIMED 로 rolling_paper_id 를 채움)와
     * 동시에 실행될 때, 잠금 없이 읽은 상태로 행 전체를 저장하면 서로의 변경을 덮어쓸 수 있어서다.
     */
    @Transactional
    fun confirm(
        principal: RollingPaperPrincipal,
        token: String,
    ) {
        requireValidTokenFormat(token)
        val myParticipant =
            currentMemberResolver.find(principal)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        val gift =
            rollingPaperGiftPersistencePort.findByTokenForUpdate(token)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        if (gift.senderId != myParticipant.id) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        if (gift.confirm(clock.instant())) rollingPaperGiftPersistencePort.save(gift)
    }

    /**
     * 미리보기(비로그인 허용, 읽기 전용). 내용은 응답에 넣지 않는다.
     * 토큰 형식 오류·없는 링크·다른 기수·보낸 사람 도달 불가(탈퇴·삭제)는 모두 404-06.
     * state 판정 순서: 내가 보낸 링크면 MINE → 이미 받힌 링크면 연결 롤페 받는 사람이 나면 CLAIMED_BY_ME, 아니면 CLAIMED_BY_OTHER →
     * 기간 밖이면 EVENT_CLOSED → 받을 수 있으면 CLAIMABLE.
     */
    @Transactional(readOnly = true)
    fun preview(
        principal: RollingPaperPrincipal?,
        token: String,
    ): RollingPaperGiftPreviewResponse {
        requireValidTokenFormat(token)
        val gift =
            rollingPaperGiftPersistencePort.findByToken(token)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        if (gift.cohortId != cohortQueryUseCase.getActiveCohortId()) {
            throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        }
        val sender = requireReachableSender(gift)
        val me = principal?.let { currentMemberResolver.find(it) }
        return RollingPaperGiftPreviewResponse(
            senderName = requireNotNull(sender.name),
            state = resolvePreviewState(gift, me),
        )
    }

    /**
     * 받기(메서드 전체 트랜잭션). gift 를 확정과 같은 비관적 쓰기 잠금으로 읽어 커밋까지 유지하므로,
     * 확정·받기가 겹쳐도 상태를 덮어쓰지 않는다. 이벤트는 커밋 후 리스너가 처리한다.
     * 토큰 형식·없는 링크·다른 기수·보낸 사람 도달 불가 → 404-06, 기간 밖 → 400-03, 본인 → 403-04,
     * 이미 다른 사람이 받음 → 409-04(내가 받은 링크면 같은 rollingPaperId 로 201), 참여자 생성 동시 충돌 → 409-02.
     */
    @Transactional
    fun claim(
        principal: RollingPaperPrincipal,
        token: String,
    ): Long {
        requireValidTokenFormat(token)
        requireOpen()
        val gift =
            rollingPaperGiftPersistencePort.findByTokenForUpdate(token)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        val cohortId = cohortQueryUseCase.getActiveCohortId()
        if (gift.cohortId != cohortId) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        val senderParticipant =
            rollingPaperMemberPersistencePort.findById(gift.senderId)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        val senderDisplay = requireReachableSender(gift)
        // 참여자 행을 만들기 전에 본인 여부를 가린다(보낸 사람 본인은 받을 수 없음).
        if (isSelf(principal, senderParticipant)) {
            throw BusinessException(RollingPaperExceptionCode.GIFT_CLAIM_SELF_NOT_ALLOWED)
        }
        // 이미 받힌 링크: 내가 받은 거면 같은 롤페 id, 아니면 409-04.
        if (gift.status == RollingPaperGiftStatus.CLAIMED) {
            val linkedId = requireNotNull(gift.rollingPaperId).value
            val linked = rollingPaperPersistencePort.findByIdOrNull(linkedId)
            val me = currentMemberResolver.find(principal)
            if (me != null && linked != null && linked.receiverId == me.id) return linkedId
            throw BusinessException(RollingPaperExceptionCode.GIFT_ALREADY_CLAIMED)
        }
        val receiver = currentMemberResolver.getOrCreate(principal)
        val saved =
            rollingPaperPersistencePort.save(
                RollingPaper.create(
                    RollingPaperWriteCommand(
                        senderId = gift.senderId,
                        receiverId = requireNotNull(receiver.id),
                        cohortId = cohortId,
                        stationery = gift.stationery,
                        visibility = gift.visibility,
                        content = gift.content,
                        requestKey = "$GIFT_REQUEST_KEY_PREFIX${gift.token}",
                        replyToId = null,
                    ),
                    createdAt = requireNotNull(gift.createdAt),
                ),
            )
        val savedId = requireNotNull(saved.id)
        gift.claim(savedId, clock.instant())
        rollingPaperGiftPersistencePort.save(gift)
        publishClaimed(saved, gift, senderParticipant, receiver, requireNotNull(senderDisplay.name))
        return savedId.value
    }

    /**
     * 보낸 목록에서 대기 중 롤페 지우기(숨기기, 메서드 전체 트랜잭션). 롤페·링크는 그대로 두고 목록에서만 뺀다.
     * 보낸 본인만 호출할 수 있다. 내 참여자 없음·없는 giftId·남의 giftId 는 모두 404-06, 이미 친구가 받음(CLAIMED)이면 409-04.
     * 기간 검사는 하지 않는다. 이미 숨긴 gift 는 그대로 204(멱등, 변화 없으면 저장도 하지 않음).
     *
     * gift 를 받기([claim])와 같은 비관적 쓰기 잠금으로 읽어 커밋까지 유지한다. 숨기기와 받기가 겹쳐도
     * 받기가 먼저면 숨기기가 CLAIMED 를 보고 409-04 로 막히고, 숨기기가 먼저면 받기는 hidden_at 과 무관하게 진행된다.
     */
    @Transactional
    fun hidePending(
        principal: RollingPaperPrincipal,
        giftId: Long,
    ) {
        val myParticipant =
            currentMemberResolver.find(principal)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        val gift =
            rollingPaperGiftPersistencePort.findByIdForUpdate(giftId)
                ?: throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        if (gift.senderId != myParticipant.id) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        if (gift.status == RollingPaperGiftStatus.CLAIMED) {
            throw BusinessException(RollingPaperExceptionCode.GIFT_ALREADY_CLAIMED)
        }
        if (gift.hide(clock.instant())) rollingPaperGiftPersistencePort.save(gift)
    }

    private fun resolvePreviewState(
        gift: RollingPaperGift,
        me: RollingPaperMember?,
    ): RollingPaperGiftPreviewStatus {
        if (me != null && me.id == gift.senderId) return RollingPaperGiftPreviewStatus.MINE
        if (gift.status == RollingPaperGiftStatus.CLAIMED) {
            val linked = gift.rollingPaperId?.let { rollingPaperPersistencePort.findByIdOrNull(it.value) }
            return if (me != null && linked != null && linked.receiverId == me.id) {
                RollingPaperGiftPreviewStatus.CLAIMED_BY_ME
            } else {
                RollingPaperGiftPreviewStatus.CLAIMED_BY_OTHER
            }
        }
        if (!eventProperties.period.isOpenAt(clock.instant())) return RollingPaperGiftPreviewStatus.EVENT_CLOSED
        return RollingPaperGiftPreviewStatus.CLAIMABLE
    }

    /** 보낸 참여자 표시 정보(이름·도달 여부)를 받은·보낸 목록과 같은 조립기로 구한다. 도달 불가(탈퇴·삭제)면 404-06. */
    private fun requireReachableSender(gift: RollingPaperGift): RollingPaperParticipantResponse {
        val cohortId = gift.cohortId
        val cohort = cohortQueryUseCase.getActiveCohortValue().toIntOrNull()
        val sender = participantAssembler.assemble(setOf(gift.senderId), cohortId, cohort)[gift.senderId]
        if (sender == null || sender.unknown) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
        return sender
    }

    private fun isSelf(
        principal: RollingPaperPrincipal,
        senderParticipant: RollingPaperMember,
    ): Boolean =
        when (principal) {
            is RollingPaperPrincipal.Member -> senderParticipant.memberId == principal.memberId
            is RollingPaperPrincipal.External -> senderParticipant.externalMemberId == principal.externalMemberId
        }

    private fun publishClaimed(
        saved: RollingPaper,
        gift: RollingPaperGift,
        senderParticipant: RollingPaperMember,
        receiver: RollingPaperMember,
        senderName: String,
    ) {
        eventPublisher.publishEvent(
            RollingPaperWrittenEvent(
                rollingPaperId = requireNotNull(saved.id).value,
                cohortId = saved.cohortId,
                senderParticipantId = gift.senderId.value,
                receiverParticipantId = requireNotNull(receiver.id).value,
                senderMemberId = senderParticipant.memberId?.value,
                receiverMemberId = receiver.memberId?.value,
                senderName = senderName,
                replyToId = null,
                fromGift = true,
            ),
        )
    }

    private fun normalizeRecipientName(recipientName: String): String =
        try {
            RollingPaperRecipientName.normalize(recipientName)
        } catch (_: IllegalArgumentException) {
            throw BusinessException(RollingPaperExceptionCode.RECIPIENT_NAME_INVALID)
        }

    private fun requireOpen() {
        if (!eventProperties.period.isOpenAt(clock.instant())) {
            throw BusinessException(RollingPaperExceptionCode.EVENT_NOT_OPEN)
        }
    }

    private fun requireValidTokenFormat(token: String) {
        if (!TOKEN_FORMAT.matches(token)) throw BusinessException(RollingPaperExceptionCode.GIFT_NOT_FOUND)
    }

    private fun RollingPaperGift.toResponse(): RollingPaperGiftResponse =
        RollingPaperGiftResponse(giftId = requireNotNull(id).value, token = token)

    private companion object {
        /** 받기로 만든 롤페의 request_key. token 이 유니크라 (보낸 참여자, request_key) 도 유니크하다. */
        private const val GIFT_REQUEST_KEY_PREFIX = "gift-"
        private val TOKEN_FORMAT = Regex("^[a-z0-9]{${InviteSlugGenerator.LENGTH}}$")
    }
}
