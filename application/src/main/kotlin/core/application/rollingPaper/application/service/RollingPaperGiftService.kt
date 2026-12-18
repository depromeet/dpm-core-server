package core.application.rollingPaper.application.service

import core.application.common.exception.BusinessException
import core.application.rollingPaper.application.exception.RollingPaperExceptionCode
import core.application.rollingPaper.application.properties.RollingPaperEventProperties
import core.application.rollingPaper.presentation.response.RollingPaperGiftPreviewResponse
import core.application.rollingPaper.presentation.response.RollingPaperGiftResponse
import core.domain.cohort.port.inbound.CohortQueryUseCase
import core.domain.rollingPaper.aggregate.RollingPaperGift
import core.domain.rollingPaper.enums.RollingPaperGiftPreviewStatus
import core.domain.rollingPaper.enums.RollingPaperStationery
import core.domain.rollingPaper.enums.RollingPaperVisibility
import core.domain.rollingPaper.port.outbound.RollingPaperGiftPersistencePort
import core.domain.rollingPaper.service.InviteSlugGenerator
import core.domain.rollingPaper.service.RollingPaperRecipientName
import core.domain.rollingPaper.vo.RollingPaperPrincipal
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * "롤페와 함께 초대장 보내기"(#832) 보내는 쪽(#836).
 *
 * - [create](만들기)·[confirm](확정)은 실제로 저장·상태 전이한다(DRAFT → SENT).
 * - [preview](미리보기)·[claim](받기)은 아직 **Mock** 이다(받는 쪽 PR 에서 실제 구현). 토큰 형식만 검사한다.
 * - 인증(401)은 컨트롤러의 `@CurrentRollingPaperPrincipal` 리졸버가 처리한다.
 */
@Service
class RollingPaperGiftService(
    private val rollingPaperGiftPersistencePort: RollingPaperGiftPersistencePort,
    private val currentMemberResolver: CurrentRollingPaperMemberResolver,
    private val cohortQueryUseCase: CohortQueryUseCase,
    private val eventProperties: RollingPaperEventProperties,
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

    /** 미리보기(비로그인 허용). **Mock**: 토큰 형식만 검사하고 고정 응답. 내용은 주지 않는다. */
    @Transactional(readOnly = true)
    fun preview(token: String): RollingPaperGiftPreviewResponse {
        requireValidTokenFormat(token)
        return RollingPaperGiftPreviewResponse(
            senderName = MOCK_SENDER_NAME,
            state = RollingPaperGiftPreviewStatus.CLAIMABLE,
        )
    }

    /** 받기. **Mock**: 토큰 형식·기간(400-03)만 실제로 검사하고 고정 rollingPaperId 를 돌려준다. */
    fun claim(token: String): Long {
        requireValidTokenFormat(token)
        requireOpen()
        return MOCK_ROLLING_PAPER_ID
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
        private const val MOCK_SENDER_NAME = "홍길동"
        private const val MOCK_ROLLING_PAPER_ID = 0L
        private val TOKEN_FORMAT = Regex("^[a-z0-9]{${InviteSlugGenerator.LENGTH}}$")
    }
}
